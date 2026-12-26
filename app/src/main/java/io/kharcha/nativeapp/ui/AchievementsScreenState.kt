package io.kharcha.nativeapp.ui

import io.kharcha.engine.StoredTransaction
import io.kharcha.logic.AchievementTxLike
import io.kharcha.logic.Achievements
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure helpers for the achievements screen: catalogue order, progress hints,
 * streak/day counting and the unlock rows themselves. Detection rules live in
 * the ported [Achievements] object; this file only maps live rows into its
 * input and formats what it returns. No Compose imports, so every rule here is
 * JVM-unit-testable.
 *
 * The JS route keeps no dismissal state, so there is no settings key to read
 * or write: achievements are always derived from history.
 */

private const val MAX_DATE_MS = 8_640_000_000_000_000L

/** One catalogue entry, in the detector's fixed id order. */
data class AchievementCatalogueEntry(
    val id: String,
    val title: String,
    val blurb: String,
    /** Shown only while locked; unlocked rows show the real unlock date instead. */
    val progressHint: (txs: List<AchievementTxLike>, nowMs: Long) -> String,
)

/** Mirrors isCounted in the JS detector: same guards, so hints count exactly its rows. */
fun isCountedAchievementTx(tx: AchievementTxLike, nowMs: Long): Boolean =
    tx.isDeleted != true &&
        tx.category != "Transfer" &&
        tx.paymentMethod != "TRANSFER" &&
        tx.amountPaise > 0L &&
        tx.timestampMs.coerceIn(-MAX_DATE_MS, MAX_DATE_MS) == tx.timestampMs &&
        tx.timestampMs <= nowMs

/** Row filters shared by every hint; an unusable nowMs counts nothing. */
fun countedTransactions(txs: List<AchievementTxLike>, nowMs: Long): List<AchievementTxLike> {
    if (nowMs.coerceIn(-MAX_DATE_MS, MAX_DATE_MS) != nowMs) return emptyList()
    return txs.filter { isCountedAchievementTx(it, nowMs) }
}

/** Local calendar days as epoch-day numbers (DST-free consecutiveness, as in JS). */
fun distinctDayNumbers(
    counted: List<AchievementTxLike>,
    zoneId: ZoneId = ZoneId.systemDefault(),
): Set<Long> {
    val days = LinkedHashSet<Long>()
    for (tx in counted) {
        val date = runCatching {
            Instant.ofEpochMilli(tx.timestampMs).atZone(zoneId).toLocalDate()
        }.getOrNull() ?: continue
        days += date.toEpochDay()
    }
    return days
}

/**
 * Consecutive-day streak ending today, or trailing from yesterday when today
 * has no counted row yet (an unlogged today does not break a live streak).
 */
fun currentStreakDayCount(
    txs: List<AchievementTxLike>,
    nowMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): Int {
    val days = distinctDayNumbers(countedTransactions(txs, nowMs), zoneId)
    val today = runCatching {
        Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate().toEpochDay()
    }.getOrNull() ?: return 0
    var cursor = when {
        today in days -> today
        (today - 1) in days -> today - 1
        else -> return 0
    }
    var streak = 0
    while (cursor in days) {
        streak += 1
        cursor -= 1
    }
    return streak
}

/** JS wording exactly, including the clamped "0 more days" once a week is done. */
fun weekOfLoggingHint(streak: Int): String {
    val remaining = (7 - streak).coerceAtLeast(0)
    val dayWord = if (remaining == 1) "day" else "days"
    return "$streak of 7 days · Log $remaining more $dayWord in a row"
}

private val UnlockDateFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** Same output as Intl 'en-IN' {day numeric, month short, year numeric}. */
fun formatUnlockDate(unlockedAtMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String =
    UnlockDateFormatter.format(Instant.ofEpochMilli(unlockedAtMs).atZone(zoneId))

/** Fixed order matches the detector's ids. Hints mimic the JS route's catalogue. */
val ACHIEVEMENT_CATALOGUE: List<AchievementCatalogueEntry> = listOf(
    AchievementCatalogueEntry(
        id = "first-transaction",
        title = "First steps",
        blurb = "Logged your first transaction",
        progressHint = { txs, nowMs ->
            if (countedTransactions(txs, nowMs).isEmpty()) "Log your first transaction"
            else "Logged your first transaction"
        },
    ),
    AchievementCatalogueEntry(
        id = "week-of-logging",
        title = "Week of logging",
        blurb = "Logged something 7 days in a row",
        progressHint = { txs, nowMs -> weekOfLoggingHint(currentStreakDayCount(txs, nowMs)) },
    ),
    AchievementCatalogueEntry(
        id = "month-of-logging",
        title = "Getting consistent",
        blurb = "Active on 20 different days",
        progressHint = { txs, nowMs ->
            "${distinctDayNumbers(countedTransactions(txs, nowMs)).size} of 20 days"
        },
    ),
    AchievementCatalogueEntry(
        id = "first-hundred-transactions",
        title = "Fully tracking",
        blurb = "Logged 100 transactions",
        progressHint = { txs, nowMs ->
            "${countedTransactions(txs, nowMs).size} of 100 transactions"
        },
    ),
    AchievementCatalogueEntry(
        id = "big-saver-month",
        title = "Strong month",
        blurb = "Saved 20%+ in a month",
        // No partial percentage: a made-up "% saved this month" would pretend
        // a complete month exists, so the hint stays the static condition.
        progressHint = { _, _ -> "Saved at least 20% of income in a full month" },
    ),
)

/** One rendered row: identity, copy, unlock flag and the status line. */
data class AchievementRow(
    val id: String,
    val title: String,
    val blurb: String,
    val unlocked: Boolean,
    val unlockedAtMs: Long?,
    val statusLine: String,
)

/** Detector output keyed by id (the JS route's Map). */
fun achievementUnlocks(txs: List<AchievementTxLike>, nowMs: Long): Map<String, Long> =
    Achievements.detectAchievements(txs, nowMs).associate { it.id to it.unlockedAtMs }

/** Catalogue rows with locked hints or the real unlock date, exactly as the JS route renders them. */
fun achievementRows(
    txs: List<AchievementTxLike>,
    nowMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): List<AchievementRow> {
    val unlocks = achievementUnlocks(txs, nowMs)
    return ACHIEVEMENT_CATALOGUE.map { entry ->
        val unlockedAtMs = unlocks[entry.id]
        AchievementRow(
            id = entry.id,
            title = entry.title,
            blurb = entry.blurb,
            unlocked = unlockedAtMs != null,
            unlockedAtMs = unlockedAtMs,
            statusLine = if (unlockedAtMs != null) {
                "Unlocked ${formatUnlockDate(unlockedAtMs, zoneId)}"
            } else {
                entry.progressHint(txs, nowMs)
            },
        )
    }
}

fun unlockedAchievementCount(rows: List<AchievementRow>): Int = rows.count { it.unlocked }

/** Seam mapping: keep only the fields the achievement detector reads. */
fun achievementTxOf(tx: StoredTransaction): AchievementTxLike =
    AchievementTxLike(
        amountPaise = tx.amountPaise,
        isIncome = tx.isIncome,
        category = tx.category,
        paymentMethod = tx.paymentMethod,
        isDeleted = tx.isDeleted,
        timestampMs = tx.timestampMs,
    )

/** Screen state: loading is first-load only; rows stay visible during a refresh. */
data class AchievementsUiState(
    val isLoading: Boolean = true,
    val rows: List<AchievementRow> = emptyList(),
    val error: String? = null,
)

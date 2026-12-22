package io.kharcha.nativeapp.ui

import io.kharcha.logic.Money
import io.kharcha.logic.NumberGrouping
import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure Kotlin port of kharcha's `src/utils/shareCard.ts` plus the route-level
 * copy from `app/share-card.tsx`. No Compose imports, so every rule here is
 * JVM-unit-testable.
 *
 * GAP (missing seam): there is no ShareCard port in `:logic` yet
 * (`rg 'shareCard' logic/src` finds nothing), so the JS rules live here once.
 * When `logic/ShareCard.kt` lands this file should delegate to it instead of
 * keeping its own copy. Nothing here reads merchant, note, UPI, account or
 * balance fields: only amount, income flag, category and timestamp.
 */

enum class ShareCardPeriod(val key: String, val label: String) {
    WEEK("week", "Week"),
    MONTH("month", "Month"),
    YEAR("year", "Year"),
    ;

    companion object {
        /** JS `parsePeriod`: week/year pass through, anything else is Month. */
        fun parse(raw: String?): ShareCardPeriod = entries.firstOrNull { it.key == raw } ?: MONTH
    }
}

const val SHARE_CARD_APP_NAME = "Kharcha"
const val SHARE_CARD_MIN_SPENT_TX = 3
const val SHARE_CARD_MAX_CATEGORIES = 4
const val SHARE_CARD_STEALTH_MASK = "••••"

const val SHARE_CARD_AMOUNTS_NOTE =
    "Amounts are visible because stealth mode is off. Enable stealth mode to hide shared amounts."
const val SHARE_CARD_HIDDEN_AMOUNTS_NOTE =
    "Amounts on shared cards are hidden. Stealth mode masks every figure in the shared card and text."
const val SHARE_CARD_PRIVACY_NOTE =
    "Only period totals and category totals are shared. No merchant names, notes, payment IDs, account details, or transaction history."

/** Route copy from `app/share-card.tsx`, verbatim. */
const val SHARE_CARD_HIDDEN_AMOUNTS_COPY = "Hidden amounts stay hidden in shared card."
const val SHARE_CARD_REAL_AMOUNTS_FOOTNOTE =
    "Shares a PNG image when possible, otherwise shares a plain-text summary. Amounts are visible because stealth mode is off; enable stealth mode to hide shared amounts. No merchant, note, payment, or account details are included."
const val SHARE_CARD_HIDDEN_AMOUNTS_FOOTNOTE =
    SHARE_CARD_HIDDEN_AMOUNTS_COPY + " Every money figure in the PNG and the plain-text summary is masked; only counts, category names, and percentages are shared. No merchant, note, payment, or account details are included."
const val SHARE_CARD_REAL_AMOUNTS_EMPTY_COPY =
    "Add a few real purchases in this period. Empty or thin periods stay hidden. Amounts will be visible because stealth mode is off; enable stealth mode to hide shared amounts. No personal transaction details are included."
const val SHARE_CARD_HIDDEN_AMOUNTS_EMPTY_COPY =
    "Add a few real purchases in this period. Empty or thin periods stay hidden. " + SHARE_CARD_HIDDEN_AMOUNTS_COPY + " No personal transaction details are included."

/** One source row; mirrors the JS `ShareCardTx` surface, nothing more. */
data class ShareCardTx(
    val amountPaise: Long,
    val isIncome: Boolean,
    val category: String,
    val timestampMs: Long,
    val isDeleted: Boolean = false,
    val paymentMethod: String? = null,
)

data class ShareCardCategoryRow(
    val category: String,
    val spentPaise: Long,
    val sharePctFloored: Long,
)

data class ShareCardModel(
    val period: ShareCardPeriod,
    val periodLabel: String,
    val rangeLabel: String,
    val spentPaise: Long,
    val incomePaise: Long,
    val spentTxCount: Int,
    val incomeTxCount: Int,
    val txCount: Int,
    val topCategories: List<ShareCardCategoryRow>,
    val amountsNote: String,
    val privacyNote: String,
    val shareText: String,
    val appName: String = SHARE_CARD_APP_NAME,
)

data class ShareCardWindow(val startMs: Long, val endMs: Long)

private val MONTH_LABEL: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
private val RANGE_LABEL: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

private fun isSafeInteger(value: Long): Boolean =
    value >= -9007199254740991L && value <= 9007199254740991L

/** JS whitespace set, so category cleanup and `Transfer` checks match `.trim()`. */
private fun isJsWhitespace(c: Char): Boolean = when (c) {
    ' ', '\t', '\n', '\u000B', '\u000C', '\r', '\u00A0', '\u1680',
    '\u2028', '\u2029', '\u202F', '\u205F', '\u3000', '\uFEFF',
    -> true
    else -> c in '\u2000'..'\u200A'
}

private fun jsTrim(value: String): String {
    var start = 0
    var end = value.length
    while (start < end && isJsWhitespace(value[start])) start++
    while (end > start && isJsWhitespace(value[end - 1])) end--
    return value.substring(start, end)
}

/** Single display boundary for every money figure on the share card. */
fun formatShareMoney(paise: Long, stealth: Boolean): String =
    if (stealth) SHARE_CARD_STEALTH_MASK else Money.formatPaiseWithGrouping(paise, NumberGrouping.IN)

/**
 * Local-calendar half-open window `[startMs, endMs)` for a period, anchored at
 * [anchorMs]. Weeks start Monday (JS `getDay()` Sunday=0 shifted by six).
 */
fun shareCardWindow(
    period: ShareCardPeriod,
    anchorMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): ShareCardWindow {
    val anchor = Instant.ofEpochMilli(anchorMs).atZone(zoneId).toLocalDate()
    val (start, end) = when (period) {
        ShareCardPeriod.YEAR ->
            LocalDate.of(anchor.year, 1, 1) to LocalDate.of(anchor.year + 1, 1, 1)
        ShareCardPeriod.MONTH -> {
            val first = anchor.withDayOfMonth(1)
            first to first.plusMonths(1)
        }
        ShareCardPeriod.WEEK -> {
            val mondayOffset = (anchor.dayOfWeek.value + 6) % 7
            val monday = anchor.minusDays(mondayOffset.toLong())
            monday to monday.plusWeeks(1)
        }
    }
    return ShareCardWindow(
        startMs = start.atStartOfDay(zoneId).toInstant().toEpochMilli(),
        endMs = end.atStartOfDay(zoneId).toInstant().toEpochMilli(),
    )
}

private fun periodLabel(period: ShareCardPeriod, startMs: Long, zoneId: ZoneId): String {
    val start = Instant.ofEpochMilli(startMs).atZone(zoneId)
    return when (period) {
        ShareCardPeriod.YEAR -> start.year.toString()
        ShareCardPeriod.MONTH -> MONTH_LABEL.format(start)
        ShareCardPeriod.WEEK -> "Week of ${RANGE_LABEL.format(start)}"
    }
}

private fun rangeLabel(startMs: Long, endMs: Long, zoneId: ZoneId): String {
    val first = Instant.ofEpochMilli(startMs).atZone(zoneId)
    val last = Instant.ofEpochMilli(endMs - 1).atZone(zoneId)
    return "${RANGE_LABEL.format(first)} – ${RANGE_LABEL.format(last)}"
}

/** JS `cleanCategory`: trim, collapse whitespace, blank -> Other, cap at 60 chars. */
fun cleanShareCategory(raw: String): String {
    val trimmed = jsTrim(raw)
    val collapsed = buildString {
        var inRun = false
        for (c in trimmed) {
            if (isJsWhitespace(c)) {
                if (!inRun) append(' ')
                inRun = true
            } else {
                append(c)
                inRun = false
            }
        }
    }
    if (collapsed.isEmpty()) return "Other"
    return collapsed.take(60)
}

/** Thin/empty gate: at least [SHARE_CARD_MIN_SPENT_TX] spend rows and a positive total. */
fun shareEligible(spentTxCount: Int, spentPaise: Long): Boolean =
    spentTxCount >= SHARE_CARD_MIN_SPENT_TX && spentPaise > 0L

/** Plain-text summary assembly, matching the JS `shareTextFor` lines. */
fun shareCardShareText(card: ShareCardModel, stealth: Boolean): String {
    val payments = if (card.spentTxCount == 1) "payment" else "payments"
    val lines = buildList {
        add("${card.appName} · ${card.periodLabel}")
        add(card.rangeLabel)
        add("Spent: ${formatShareMoney(card.spentPaise, stealth)} across ${card.spentTxCount} $payments")
        add("Income recorded: ${formatShareMoney(card.incomePaise, stealth)}")
        add("Transactions: ${card.txCount}")
        add("")
        add("Top categories:")
        card.topCategories.forEachIndexed { index, row ->
            add("${index + 1}. ${row.category} — ${formatShareMoney(row.spentPaise, stealth)} (${row.sharePctFloored}%)")
        }
        add("")
        add(card.amountsNote)
        add(card.privacyNote)
    }
    return lines.joinToString("\n")
}

/**
 * Builds the share-card model for one period. Returns null when the period is
 * empty or too thin to share. Deleted, Transfer, invalid, income-only and
 * out-of-period rows follow the JS counting rules; the window is half-open.
 * When [stealth] is true every rendered money figure and the text fallback are
 * masked; counts and period metadata still share.
 */
fun buildShareCard(
    txs: List<ShareCardTx>,
    period: ShareCardPeriod,
    anchorMs: Long,
    stealth: Boolean = false,
    zoneId: ZoneId = ZoneId.systemDefault(),
): ShareCardModel? {
    val window = shareCardWindow(period, anchorMs, zoneId)

    var spentPaise = 0L
    var incomePaise = 0L
    var spentTxCount = 0
    var incomeTxCount = 0
    val spentByCategory = LinkedHashMap<String, Long>()

    for (tx in txs) {
        if (tx.isDeleted) continue
        if (tx.paymentMethod == "TRANSFER") continue
        if (!isSafeInteger(tx.amountPaise) || tx.amountPaise <= 0L) continue
        if (tx.timestampMs < window.startMs || tx.timestampMs >= window.endMs) continue

        val trimmedCategory = jsTrim(tx.category)
        if (trimmedCategory == "Transfer") continue

        if (tx.isIncome) {
            incomePaise += tx.amountPaise
            if (!isSafeInteger(incomePaise)) return null
            incomeTxCount += 1
            continue
        }

        val category = cleanShareCategory(trimmedCategory)
        spentPaise += tx.amountPaise
        if (!isSafeInteger(spentPaise)) return null
        spentTxCount += 1
        val categorySpent = (spentByCategory[category] ?: 0L) + tx.amountPaise
        spentByCategory[category] = categorySpent
        if (!isSafeInteger(categorySpent)) return null
    }

    if (!shareEligible(spentTxCount, spentPaise)) return null

    val topCategories = spentByCategory.map { (category, categorySpent) ->
        ShareCardCategoryRow(
            category = category,
            spentPaise = categorySpent,
            sharePctFloored = BigInteger.valueOf(categorySpent)
                .multiply(BigInteger.valueOf(100L))
                .divide(BigInteger.valueOf(spentPaise))
                .toLong(),
        )
    }
        .sortedWith(
            compareByDescending<ShareCardCategoryRow> { it.spentPaise }
                .thenBy { it.category },
        )
        .take(SHARE_CARD_MAX_CATEGORIES)

    val withoutText = ShareCardModel(
        period = period,
        periodLabel = periodLabel(period, window.startMs, zoneId),
        rangeLabel = rangeLabel(window.startMs, window.endMs, zoneId),
        spentPaise = spentPaise,
        incomePaise = incomePaise,
        spentTxCount = spentTxCount,
        incomeTxCount = incomeTxCount,
        txCount = spentTxCount + incomeTxCount,
        topCategories = topCategories,
        amountsNote = if (stealth) SHARE_CARD_HIDDEN_AMOUNTS_NOTE else SHARE_CARD_AMOUNTS_NOTE,
        privacyNote = SHARE_CARD_PRIVACY_NOTE,
        shareText = "",
    )
    return withoutText.copy(shareText = shareCardShareText(withoutText, stealth))
}

/** Route footnote: the PNG promise is only honest once image sharing exists. */
fun shareCardFootnote(stealth: Boolean): String =
    if (stealth) SHARE_CARD_HIDDEN_AMOUNTS_FOOTNOTE else SHARE_CARD_REAL_AMOUNTS_FOOTNOTE

fun shareCardEmptyCopy(stealth: Boolean): String =
    if (stealth) SHARE_CARD_HIDDEN_AMOUNTS_EMPTY_COPY else SHARE_CARD_REAL_AMOUNTS_EMPTY_COPY

// ---- Captured PNG share (cache file naming, mime, cleanup) ----

const val SHARE_CARD_PNG_MIME = "image/png"
const val SHARE_CARD_PNG_PREFIX = "share-card-"
const val SHARE_CARD_PNG_KEEP = 3

/** One file in the share-card cache dir: its name plus the lastModified stamp used for ordering. */
data class ShareCardPngFile(val name: String, val lastModifiedMs: Long)

/**
 * Cache file name for one capture. The millisecond timestamp keeps every share
 * distinct and lets [shareCardStalePngs] order them without reading content.
 */
fun shareCardPngFileName(timestampMs: Long): String = "$SHARE_CARD_PNG_PREFIX$timestampMs.png"

/** Only our own captures match: prefix + non-negative numeric timestamp + `.png`. */
fun isShareCardPngName(name: String): Boolean {
    if (!name.startsWith(SHARE_CARD_PNG_PREFIX) || !name.endsWith(".png")) return false
    val stamp = name.removePrefix(SHARE_CARD_PNG_PREFIX).removeSuffix(".png")
    return stamp.toLongOrNull()?.let { it >= 0L } == true
}

/**
 * Mime for the share intent: a captured PNG shares as an image, anything else
 * falls back to the plain-text summary type.
 */
fun shareCardMimeType(fileName: String?): String =
    if (fileName != null && isShareCardPngName(fileName)) SHARE_CARD_PNG_MIME else "text/plain"

/**
 * Names to delete before writing a new capture so at most [keep] newest files
 * remain. Foreign files in the cache dir are never listed for deletion.
 */
fun shareCardStalePngs(
    files: List<ShareCardPngFile>,
    keep: Int = SHARE_CARD_PNG_KEEP,
): List<String> =
    files
        .filter { isShareCardPngName(it.name) }
        .sortedWith(
            compareByDescending<ShareCardPngFile> { it.lastModifiedMs }
                .thenByDescending { it.name },
        )
        .drop(keep.coerceAtLeast(0))
        .map { it.name }

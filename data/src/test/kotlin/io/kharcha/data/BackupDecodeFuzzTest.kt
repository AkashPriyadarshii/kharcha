package io.kharcha.data

import io.kharcha.logic.BackupPreview
import io.kharcha.logic.BackupPreviewResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Deterministic fuzz-hardening of the backup restore decoders: a hostile or
 * corrupt backup payload must never throw and must never yield out-of-range
 * rows. All generators are seeded ([Random]) so a failure is reproducible
 * from the reported iteration; iteration counts are bounded so a runaway
 * loop fails fast instead of hanging the suite.
 *
 * Covered here: [storedTransactionFromBackup] (one transaction row),
 * [extractBackupSettingsPatch] (settings decode) and the
 * [buildBackupPayload] -> [BackupExportJson] -> [BackupPreview] round trip.
 */
class BackupDecodeFuzzTest {

    private companion object {
        const val MAX_SAFE = 9_007_199_254_740_991L // JS Number.MAX_SAFE_INTEGER
    }

    // ------------------------------------------------------------ generators

    private class Gen(seed: Int) {
        val rnd = Random(seed)

        fun int(lo: Int, hi: Int): Int = if (hi <= lo) lo else rnd.nextInt(lo, hi + 1)
        fun long(): Long = when (int(0, 5)) {
            0 -> rnd.nextLong()
            1 -> pick(listOf(0L, 1L, -1L, Long.MAX_VALUE, Long.MIN_VALUE, MAX_SAFE, MAX_SAFE + 1, -MAX_SAFE))
            2 -> rnd.nextLong(0, 1_700_000_000_000L)
            3 -> rnd.nextLong(-1_000_000L, 1_000_000L)
            4 -> pick(listOf(10_000L, 500_000L, 86_400_000L, 1_800_000L))
            else -> rnd.nextInt().toLong()
        }
        fun bool(p: Double = 0.5): Boolean = rnd.nextDouble() < p
        fun <T> pick(items: List<T>): T = items[rnd.nextInt(items.size)]

        private val alphabet = listOf(
            '"', '\'', ',', ';', '|', ':', '\n', '\r', '\t', ' ', '\\', '/', '-', '+', '.', '_',
            '0', '1', '5', '9', 'a', 'z', 'A', 'Z', '₹', 'ü', '中', '\u00A0', '\u0000', '\u2028',
            '\uFEFF', '\uFFFF', '\uD800', '\uDC00', '[', ']', '{', '}',
        )

        fun unicode(maxLen: Int): String {
            val sb = StringBuilder()
            repeat(int(0, maxLen)) {
                if (bool(0.2)) sb.append(rnd.nextInt(0x10000).toChar()) else sb.append(pick(alphabet))
            }
            return sb.toString()
        }

        /** Random JSON-shaped value, depth-bounded so the test itself cannot overflow. */
        fun jsonValue(depth: Int = 0): Any? = when (int(0, if (depth >= 4) 6 else 9)) {
            0 -> null
            1 -> bool()
            2 -> long()
            3 -> pick(listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -0.0, 1e308, -1e308, 0.5))
            4 -> pick(listOf("", " ", "NaN", "Infinity", "-0", "1e999", "9007199254740993", "\u0000", "\uD800", "😀", "9".repeat(int(1, 30))))
            5 -> unicode(int(0, 24))
            6 -> "tx${int(0, 5)}"
            7 -> List(int(0, 5)) { jsonValue(depth + 1) }
            8 -> HashMap<String, Any?>().apply { repeat(int(0, 4)) { put(unicode(int(0, 6)), jsonValue(depth + 1)) } }
            else -> linkedMapOf<String, Any?>().apply { repeat(int(0, 4)) { put(fuzzKey(), jsonValue(depth + 1)) } }
        }

        fun fuzzKey(): String = pick(backupKeys + unicode(int(0, 6)))

        fun backupShapedMap(): Map<String, Any?> = LinkedHashMap<String, Any?>().apply {
            repeat(int(0, 8)) { put(fuzzKey(), jsonValue()) }
        }

        fun stringList(maxSize: Int): List<String> = List(int(0, maxSize)) {
            pick(listOf(unicode(int(0, 10)), "id${int(0, 3)}", "X|1234", "Food", "", " ", "😀"))
        }
    }

    // -------------------------------------------------------------- helpers

    private fun escape(s: String): String {
        val sb = StringBuilder()
        for (c in s.take(240)) {
            when {
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c.code in 0x20..0x7e -> sb.append(c)
                else -> sb.append("\\u").append(c.code.toString(16).padStart(4, '0'))
            }
        }
        if (s.length > 240) sb.append("…(").append(s.length).append(" chars)")
        return sb.toString()
    }

    private fun report(i: Int, input: Any?, e: Throwable): Nothing =
        throw AssertionError("fuzz failure at iteration=$i input=<<${escape(input.toString())}>>", e)

    private fun currentSettings() = BackupSettingsInput(
        monthlyLimitPaise = 500_000L,
        categoryLimitsPaise = linkedMapOf("Food" to 1L),
        themeMode = ThemeMode.SYSTEM,
        stealth = false,
        hapticsEnabled = true,
    )

    /** A row the decoder accepts, so fuzzing exercises the success path too. */
    private val validTxRow = linkedMapOf<String, Any?>(
        "id" to 1L, "amountPaise" to 24_950L, "merchant" to "Swiggy", "category" to "Food",
        "isIncome" to false, "upiRef" to "123456", "balancePaise" to 1_000L, "accountMask" to "1234",
        "bankName" to "HDFC", "needsReview" to true, "paymentMethod" to "UPI", "note" to "lunch",
        "sender" to "HDFC", "timestampMs" to 1_700_000_000_000L, "contentHash" to "abc123",
        "isDeleted" to false, "evidenceSnippet" to "snip", "outcomeKind" to "debit",
        "confidence" to 0.9, "reviewReason" to "r", "groupId" to "g",
    )

    private fun Gen.mutatedTxRow(): Any? {
        if (bool(0.1)) return jsonValue()
        val m = LinkedHashMap<String, Any?>(validTxRow)
        repeat(int(1, 4)) { m[fuzzKey()] = jsonValue() }
        if (bool(0.2) && m.isNotEmpty()) m.remove(m.keys.toList()[rnd.nextInt(m.size)])
        return m
    }

    // ------------------------------------------- transaction row decoder fuzz

    @Test(timeout = 120_000)
    fun storedTransactionBackupDecoderNeverThrowsOnSeededGarbage() {
        val g = Gen(0xDEC0DE)
        repeat(4000) { i ->
            val raw = if (i % 2 == 0) g.jsonValue() else g.mutatedTxRow()
            try {
                val tx = storedTransactionFromBackup(raw)
                assertEquals("decoder must be deterministic", tx, storedTransactionFromBackup(raw))
                if (tx != null) {
                    assertTrue("amount positive and bounded: ${tx.amountPaise}", tx.amountPaise in 1..MAX_SAFE)
                    assertTrue("timestamp non-negative: ${tx.timestampMs}", tx.timestampMs >= 0L)
                    assertTrue("id non-negative: ${tx.id}", tx.id >= 0L)
                    assertTrue("merchant non-empty", tx.merchant.isNotEmpty())
                    assertTrue("category non-empty", tx.category.isNotEmpty())
                    assertTrue("contentHash non-empty", tx.contentHash.isNotEmpty())
                    tx.balancePaise?.let { assertTrue("balance bounded: $it", it in -MAX_SAFE..MAX_SAFE) }
                    tx.confidence?.let { assertTrue("confidence finite: $it", it.isFinite()) }
                    for (optional in listOf(tx.upiRef, tx.accountMask, tx.bankName, tx.paymentMethod, tx.note,
                        tx.evidenceSnippet, tx.outcomeKind, tx.reviewReason, tx.groupId)) {
                        assertTrue("optional strings are non-empty when present: $optional", optional == null || optional.isNotEmpty())
                    }
                }
            } catch (e: Throwable) {
                if (e is OutOfMemoryError) throw e
                report(i, raw, e)
            }
        }
    }

    // --------------------------------------------- settings decode fuzz

    @Test(timeout = 120_000)
    fun backupSettingsExtractNeverThrowsOnSeededGarbage() {
        val g = Gen(0xE87)
        val current = currentSettings()
        repeat(3000) { i ->
            val parsed = g.backupShapedMap()
            try {
                val patch = extractBackupSettingsPatch(parsed, current)
                assertEquals("extract must be deterministic", patch, extractBackupSettingsPatch(parsed, current))
                assertTrue("monthly limit floor: ${patch.monthlyLimitPaise}", patch.monthlyLimitPaise >= 10_000L)
                assertTrue("category limits non-negative", patch.categoryLimitsPaise.values.all { it >= 0L })
                patch.lockTimeoutMs?.let { assertTrue("lock timeout range: $it", it in 0.0..1_800_000.0) }
                patch.profileName?.let { assertTrue("profile name length: ${it.length}", it.length <= 40) }
                patch.homeBannerDismissedForPeriod?.let { assertTrue("banner length", it.length <= 40) }
                patch.goals?.let { rows ->
                    assertTrue("goals bounded: ${rows.size}", rows.size <= 50)
                    for (row in rows) {
                        assertTrue("goal target positive", row.targetPaise > 0L)
                        assertTrue("goal id non-empty", row.id.isNotEmpty())
                        assertTrue("goal linked tx bounded", row.linkedTxIds.size <= 500)
                    }
                }
                patch.challenges?.let { rows ->
                    assertTrue("challenges bounded: ${rows.size}", rows.size <= 20)
                    for (row in rows) {
                        assertTrue("challenge limit positive", row.dailyLimitPaise > 0L)
                        assertTrue("grace bounded: ${row.graceDaysAllowed}", row.graceDaysAllowed in 0L..30L)
                        assertTrue("end after start", row.endMs >= row.startMs)
                    }
                }
                patch.budgets?.let { rows ->
                    assertTrue("budgets bounded: ${rows.size}", rows.size <= 60)
                    for (row in rows) {
                        assertTrue("budget base positive", row.basePaise > 0L)
                        assertTrue("cycle day: ${row.cycleStartDay}", row.cycleStartDay in 1L..28L)
                    }
                }
                patch.accounts?.let { rows ->
                    assertTrue("accounts bounded: ${rows.size}", rows.size <= 100)
                    for (row in rows) {
                        assertTrue("account key has separator: ${row.key}", row.key.contains('|'))
                        assertTrue("credit limit positive", row.creditLimitPaise == null || row.creditLimitPaise!! > 0L)
                        assertTrue("statement day", row.statementDay == null || row.statementDay!! in 1L..28L)
                    }
                }
                patch.trackedBills?.let { rows ->
                    assertTrue("bills bounded: ${rows.size}", rows.size <= 200)
                    for (row in rows) {
                        assertTrue("bill amount positive", row.amountPaise > 0L)
                        assertTrue("bill due non-negative", row.nextDueMs >= 0L)
                        assertTrue("bill id", row.id.isNotEmpty())
                        assertTrue("bill merchant", row.merchant.isNotEmpty())
                    }
                }
                patch.rules?.let { assertTrue("rules bounded: ${it.size}", it.size <= 100) }
                patch.insightDismissals?.let { m ->
                    assertTrue("dismissals bounded: ${m.size}", m.size <= 200)
                    assertTrue("dismissal values non-negative", m.values.all { it >= 0L })
                    assertTrue("dismissal key length", m.keys.all { it.length in 1..120 })
                }
                patch.customCategories?.let { assertTrue("custom categories bounded: ${it.size}", it.size <= 200) }
                patch.hiddenCategoryIds?.let { assertTrue("hidden ids bounded: ${it.size}", it.size <= 500) }
                patch.homeSectionOrder?.let { order ->
                    assertEquals("home order is the full section list", 8, order.size)
                    assertEquals("home order deduped", order.size, order.toSet().size)
                    assertEquals("hero stays first", "hero", order.first())
                }
                patch.homeHiddenSections?.let { hidden ->
                    assertEquals("hidden sections deduped", hidden.size, hidden.toSet().size)
                    assertTrue("locked sections stay visible", hidden.none { it == "hero" || it == "recent" })
                }
            } catch (e: Throwable) {
                if (e is OutOfMemoryError) throw e
                report(i, parsed, e)
            }
        }
    }

    // --------------------------------------------- export/import round trip

    @Test(timeout = 120_000)
    fun backupPayloadEncodeParseRoundTripNeverThrowsOnSeededGarbage() {
        val g = Gen(0xE0E)
        val current = currentSettings()
        repeat(500) { i ->
            val txs = List(g.int(0, 4)) { g.jsonValue() }
            val snapshot = BackupSettingsInput(
                monthlyLimitPaise = g.long(),
                categoryLimitsPaise = linkedMapOf(),
                themeMode = g.pick(ThemeMode.entries.toList()),
                stealth = g.bool(),
                hapticsEnabled = g.bool(),
                numberFormat = g.jsonValue(),
                dateFormat = g.jsonValue(),
                merchantCategories = if (g.bool()) mapOf(g.unicode(8) to g.unicode(8)) else null,
                hiddenCategoryIds = if (g.bool()) g.stringList(6) else null,
                profileName = g.jsonValue(),
                lockTimeoutMs = g.jsonValue(),
                homeBannerDismissedForPeriod = g.jsonValue(),
                trackedBills = g.jsonValue(),
                goals = g.jsonValue(),
                challenges = g.jsonValue(),
                budgets = g.jsonValue(),
                accounts = g.jsonValue(),
                consciencePrefs = g.jsonValue(),
                insightDismissals = g.jsonValue(),
                rules = g.jsonValue(),
                homeSectionOrder = if (g.bool()) g.stringList(10) else null,
                homeHiddenSections = if (g.bool()) g.stringList(10) else null,
            )
            try {
                val payload = buildBackupPayload(snapshot, txs, nowMs = g.long())
                val json = BackupExportJson.encode(payload)
                assertEquals(
                    "encoded backup must parse back to the same transaction count",
                    BackupPreviewResult.Count(txs.size),
                    BackupPreview.summarizeBackupJson(json),
                )
                // Decoding the freshly built payload must behave like any other restore.
                extractBackupSettingsPatch(payload, current)
            } catch (e: Throwable) {
                if (e is OutOfMemoryError) throw e
                report(i, snapshot, e)
            }
        }
    }
}

/** Real backup payload keys, so the fuzz hits decode branches, not just junk. */
private val backupKeys = listOf(
    "version", "exportedAt", "monthlyLimitPaise", "categoryLimitsPaise", "themeMode", "stealth",
    "hapticsEnabled", "merchantCategories", "customCategories", "hiddenCategoryIds", "profileName",
    "lockTimeoutMs", "homeBannerDismissedForPeriod", "trackedBills", "goals", "challenges", "budgets",
    "accounts", "consciencePrefs", "insightDismissals", "rules", "homeSectionOrder",
    "homeHiddenSections", "transactions", "amountPaise", "timestampMs", "merchant", "id", "category",
    "isIncome", "upiRef", "balancePaise", "accountMask", "bankName", "needsReview", "paymentMethod",
    "note", "sender", "contentHash", "isDeleted", "evidenceSnippet", "outcomeKind", "confidence",
    "reviewReason", "groupId", "targetPaise", "linkedTxIds", "dailyLimitPaise", "graceDaysAllowed",
    "startMs", "endMs", "basePaise", "cycleStartDay", "creditLimitPaise", "statementDay", "cadence",
    "nextDueMs", "anchorMs", "lastPaidMs", "paymentsMade", "totalPayments", "fundingAccountKey",
    "conditions", "actions", "field", "op", "value", "connector", "type", "usageCount", "enabled",
    "priority", "system", "createdAtMs", "name", "parentId", "sortOrder", "burst", "lateNight",
    "weeklySpike",
)

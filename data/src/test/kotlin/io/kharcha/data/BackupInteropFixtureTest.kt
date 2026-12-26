package io.kharcha.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import io.kharcha.logic.BackupCrypto
import io.kharcha.logic.NumberGrouping

/**
 * M5 backup interop: `backup-fixture.json` was produced by the JS oracle
 * (buildBackupPayload + encryptBackup). This test restores the plaintext backup
 * in Kotlin and proves the settings and transaction count survive
 * extract -> rebuild. Envelope decryption is covered by BackupCryptoTest.
 *
 * `data` has no JSON dependency, so the fixture is decoded by [JsonParser]
 * below (objects, arrays, strings, numbers, booleans, null).
 */
class BackupInteropFixtureTest {

    private fun fixtureText(): String =
        javaClass.getResourceAsStream("/backup-fixture.json")!!.use { it.readBytes().decodeToString() }

    @Suppress("UNCHECKED_CAST")
    private fun fixture(): Map<String, Any?> = JsonParser(fixtureText()).parse() as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun backup(): Map<String, Any?> =
        JsonParser(fixture()["plaintext"] as String).parse() as Map<String, Any?>

    private fun richFixtureText(): String =
        javaClass.getResourceAsStream("/backup-fixture-rich.json")!!.use { it.readBytes().decodeToString() }

    @Suppress("UNCHECKED_CAST")
    private fun richFixture(): Map<String, Any?> = JsonParser(richFixtureText()).parse() as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun richBackup(): Map<String, Any?> =
        JsonParser(richFixture()["plaintext"] as String).parse() as Map<String, Any?>

    @Test
    fun settingsRoundTripThroughExtractAndRebuild() {
        val source = backup()
        // `current` deliberately disagrees with the fixture, so any fallback to
        // the current settings instead of the restored ones fails the asserts.
        val current = BackupSettingsInput(
            monthlyLimitPaise = 9_999_999L,
            categoryLimitsPaise = linkedMapOf("Sentinel" to 1L),
            themeMode = ThemeMode.LIGHT,
            stealth = true,
            hapticsEnabled = false,
        )
        val patch = extractBackupSettingsPatch(source, current)

        val originalMonthly = (source["monthlyLimitPaise"] as Number).toLong()
        val originalCategoryLimits = sanitizeCategoryLimits(source["categoryLimitsPaise"])!!
        val originalTheme = source["themeMode"] as String
        val originalStealth = source["stealth"] as Boolean
        val originalHaptics = source["hapticsEnabled"] as Boolean

        // extract: every asserted setting comes from the fixture, not `current`.
        assertEquals(originalMonthly, patch.monthlyLimitPaise)
        assertEquals(originalCategoryLimits, patch.categoryLimitsPaise)
        assertEquals(originalTheme, patch.themeMode.wire)
        assertEquals(originalStealth, patch.stealth)
        assertEquals(originalHaptics, patch.hapticsEnabled)

        // rebuild from the extracted patch only (no access to the source map).
        val sourceTransactions = source["transactions"] as List<Any?>
        val rebuilt = buildBackupPayload(
            BackupSettingsInput(
                monthlyLimitPaise = patch.monthlyLimitPaise,
                categoryLimitsPaise = patch.categoryLimitsPaise,
                themeMode = patch.themeMode,
                stealth = patch.stealth,
                hapticsEnabled = patch.hapticsEnabled,
            ),
            transactions = sourceTransactions,
            nowMs = 0L,
        )

        assertEquals(originalMonthly, rebuilt["monthlyLimitPaise"])
        assertEquals(originalCategoryLimits, rebuilt["categoryLimitsPaise"])
        assertEquals(originalTheme, rebuilt["themeMode"])
        assertEquals(originalStealth, rebuilt["stealth"])
        assertEquals(originalHaptics, rebuilt["hapticsEnabled"])
        // Transaction count (and rows) preserved through the rebuild.
        assertEquals(sourceTransactions.size, (rebuilt["transactions"] as List<*>).size)
        assertEquals(sourceTransactions, rebuilt["transactions"])
    }

    @Test
    fun envelopeSectionParsesAsJsShape() {
        @Suppress("UNCHECKED_CAST")
        val envelope = JsonParser(fixture()["envelope"] as String).parse() as Map<String, Any?>
        // Shape only: decryption/iteration bounds are BackupCryptoTest's job.
        assertEquals("kharcha-backup", envelope["app"])
        assertEquals(1L, envelope["version"])
        assertEquals("aes-256-gcm", envelope["cipher"])
        assertEquals("pbkdf2-sha256", envelope["kdf"])
        assertTrue((envelope["iterations"] as Number).toLong() > 0L)
    }

    @Test
    fun legacyEnvelopeDecryptsToTheSamePlaintext() {
        // Old installs wrote 1000 PBKDF2 iterations; decryptBackup reads the
        // iteration count from the envelope, so both envelopes must yield the
        // exact fixture plaintext (not just the modern one).
        val f = fixture()
        val plaintext = f["plaintext"] as String
        val modern = BackupCrypto.decryptBackup(f["envelope"] as String, f["passphrase"] as String)
        val legacy = BackupCrypto.decryptBackup(f["envelopeLegacy1000"] as String, f["passphrase"] as String)
        assertTrue(modern is BackupCrypto.DecryptResult.Ok)
        assertTrue(legacy is BackupCrypto.DecryptResult.Ok)
        assertEquals(plaintext, (modern as BackupCrypto.DecryptResult.Ok).plaintext)
        assertEquals(plaintext, (legacy as BackupCrypto.DecryptResult.Ok).plaintext)
    }

    @Test
    fun richFixtureRestoresEverySettingsSection() {
        val source = richBackup()
        // Sentinel `current` disagrees everywhere, so a fallback instead of a
        // restored value fails the asserts.
        val current = BackupSettingsInput(
            monthlyLimitPaise = 9_999_999L,
            categoryLimitsPaise = linkedMapOf("Sentinel" to 1L),
            themeMode = ThemeMode.LIGHT,
            stealth = false,
            hapticsEnabled = true,
        )
        val patch = extractBackupSettingsPatch(source, current)

        assertEquals((source["monthlyLimitPaise"] as Number).toLong(), patch.monthlyLimitPaise)
        assertEquals(mapOf("Food" to 500_000L, "Transport" to 250_000L), patch.categoryLimitsPaise)
        assertEquals(ThemeMode.DARK, patch.themeMode)
        assertEquals(true, patch.stealth)
        assertEquals(false, patch.hapticsEnabled)
        assertEquals(NumberGrouping.INTL, patch.numberFormat)
        assertEquals(DateFormatPref.ISO, patch.dateFormat)
        assertEquals(mapOf("cafe chai" to "Food"), patch.merchantCategories)
        assertEquals(listOf("pets"), patch.customCategories!!.map { it.id })
        assertEquals(listOf("shopping"), patch.hiddenCategoryIds)
        assertEquals("Interop Tester", patch.profileName)
        val lockTimeoutMs = patch.lockTimeoutMs!!
        assertEquals(60_000.0, lockTimeoutMs, 0.0)
        assertEquals("2027-01", patch.homeBannerDismissedForPeriod)

        val bills = patch.trackedBills!!
        assertEquals(2, bills.size)
        assertEquals("bill-1", bills[0].id)
        assertEquals(99_900L, bills[0].amountPaise)
        assertEquals(3L, bills[0].paymentsMade)
        assertEquals(12L, bills[0].totalPayments)
        assertEquals("hdfc|1234", bills[0].fundingAccountKey)
        assertTrue(bills[0].active)
        assertEquals(false, bills[1].active)

        val goal = patch.goals!!.single()
        assertEquals("Phone fund", goal.name)
        assertEquals(5_000_000L, goal.targetPaise)
        assertEquals(listOf("11"), goal.linkedTxIds)
        assertTrue(goal.targetDateMs != null)

        val challenge = patch.challenges!!.single()
        assertEquals(50_000L, challenge.dailyLimitPaise)
        assertEquals(1L, challenge.graceDaysAllowed)

        val budgets = patch.budgets!!
        assertEquals(2, budgets.size)
        assertEquals(BudgetKind.LIMIT, budgets[0].kind)
        assertTrue(budgets[0].rolloverEnabled)
        assertEquals(5L, budgets[0].cycleStartDay)
        assertEquals(BudgetKind.TARGET, budgets[1].kind)

        val accounts = patch.accounts!!
        assertEquals(2, accounts.size)
        assertEquals("hdfc|1234", accounts[0].key)
        assertEquals(AccountType.BANK, accounts[0].type)
        assertEquals(AccountType.CARD, accounts[1].type)
        assertEquals(10_000_000L, accounts[1].creditLimitPaise)
        assertEquals(12L, accounts[1].statementDay)
        assertEquals(false, accounts[1].active)

        assertEquals(ConsciencePrefs(burst = false, lateNight = true, weeklySpike = true), patch.consciencePrefs)
        assertTrue(patch.insightDismissals!!.containsKey("spike:Food:2.5"))
        val rules = patch.rules!!
        assertEquals(2, rules.size)
        assertEquals("rule-interop-1", rules[0].rule.id)
        assertEquals(true, rules[0].rule.enabled)
        assertEquals(5L, rules[0].rule.priority)
        assertEquals(0L, rules[0].usageCount)
        assertEquals("rule-interop-2", rules[1].rule.id)
        assertEquals(false, rules[1].rule.enabled)
        assertEquals(8, patch.homeSectionOrder!!.size)
        assertEquals("hero", patch.homeSectionOrder!!.first())
        assertEquals(listOf("budgets"), patch.homeHiddenSections)
    }

    @Test
    fun richFixtureRebuildsEverySection() {
        val source = richBackup()
        val current = BackupSettingsInput(
            monthlyLimitPaise = 9_999_999L,
            categoryLimitsPaise = linkedMapOf("Sentinel" to 1L),
            themeMode = ThemeMode.LIGHT,
            stealth = false,
            hapticsEnabled = true,
        )
        val patch = extractBackupSettingsPatch(source, current)
        val rebuilt = buildBackupPayload(
            BackupSettingsInput(
                monthlyLimitPaise = patch.monthlyLimitPaise,
                categoryLimitsPaise = patch.categoryLimitsPaise,
                themeMode = patch.themeMode,
                stealth = patch.stealth,
                hapticsEnabled = patch.hapticsEnabled,
                numberFormat = patch.numberFormat?.let { if (it == NumberGrouping.INTL) "intl" else "in" },
                dateFormat = patch.dateFormat?.wire,
                merchantCategories = patch.merchantCategories,
                customCategories = patch.customCategories,
                hiddenCategoryIds = patch.hiddenCategoryIds,
                profileName = patch.profileName,
                lockTimeoutMs = patch.lockTimeoutMs,
                homeBannerDismissedForPeriod = patch.homeBannerDismissedForPeriod,
                trackedBills = patch.trackedBills,
                goals = patch.goals,
                challenges = patch.challenges,
                budgets = patch.budgets,
                accounts = patch.accounts,
                consciencePrefs = patch.consciencePrefs,
                insightDismissals = patch.insightDismissals,
                rules = patch.rules,
                homeSectionOrder = patch.homeSectionOrder,
                homeHiddenSections = patch.homeHiddenSections,
            ),
            transactions = source["transactions"] as List<Any?>,
            nowMs = 0L,
        )

        assertEquals(patch.trackedBills, rebuilt["trackedBills"])
        assertEquals(patch.goals, rebuilt["goals"])
        assertEquals(patch.challenges, rebuilt["challenges"])
        assertEquals(patch.budgets, rebuilt["budgets"])
        assertEquals(patch.accounts, rebuilt["accounts"])
        assertEquals(patch.customCategories, rebuilt["customCategories"])
        assertEquals(patch.merchantCategories, rebuilt["merchantCategories"])
        assertEquals(patch.insightDismissals, rebuilt["insightDismissals"])
        assertEquals(patch.consciencePrefs, rebuilt["consciencePrefs"])
        assertEquals(patch.rules, rebuilt["rules"])
        assertEquals(patch.homeSectionOrder, rebuilt["homeSectionOrder"])
        assertEquals(patch.homeHiddenSections, rebuilt["homeHiddenSections"])
        assertEquals(patch.homeBannerDismissedForPeriod, rebuilt["homeBannerDismissedForPeriod"])
        assertEquals(patch.profileName, rebuilt["profileName"])
        assertEquals("ISO", rebuilt["dateFormat"])
        assertEquals("intl", rebuilt["numberFormat"])
        assertEquals(patch.lockTimeoutMs!!, (rebuilt["lockTimeoutMs"] as Number).toDouble(), 0.0)
        assertEquals(patch.categoryLimitsPaise, rebuilt["categoryLimitsPaise"])
        assertEquals(patch.monthlyLimitPaise, rebuilt["monthlyLimitPaise"])
    }

    @Test
    fun richFixtureEnvelopeDecryptsToPlaintext() {
        val f = richFixture()
        val result = BackupCrypto.decryptBackup(f["envelope"] as String, f["passphrase"] as String)
        assertTrue(result is BackupCrypto.DecryptResult.Ok)
        assertEquals(f["plaintext"], (result as BackupCrypto.DecryptResult.Ok).plaintext)
    }

    @Test
    fun backupTransactionDecodesWithKeptIdAndOutcomeFields() {
        val source = backup()
        val rows = (source["transactions"] as List<*>).mapNotNull { storedTransactionFromBackup(it) }
        assertEquals(1, rows.size)
        val tx = rows[0]
        // Positive ids are kept so goal linkedTxIds survive a restore.
        assertEquals(1L, tx.id)
        assertEquals(34_050L, tx.amountPaise)
        assertEquals("Café ₹ — “chai”", tx.merchant)
        assertEquals("Food", tx.category)
        assertEquals(1_700_000_000_000L, tx.timestampMs)
        assertEquals("abc123", tx.contentHash)
        assertEquals("HDFC", tx.bankName)
        assertEquals("XX1234", tx.accountMask)
        assertEquals(100_000L, tx.balancePaise)
        assertEquals("UPI", tx.paymentMethod)
        assertEquals("emoji 🔐 ünïcode", tx.note)
    }

    @Test
    fun invalidBackupTransactionsAreDropped() {
        val bad = listOf<Any?>(
            emptyMap<String, Any?>(),
            linkedMapOf("amountPaise" to 0L, "merchant" to "X", "timestampMs" to 1L),
            linkedMapOf("amountPaise" to 100L, "merchant" to "", "timestampMs" to 1L),
            linkedMapOf("amountPaise" to 100L, "merchant" to "X"),
            linkedMapOf("amountPaise" to 100L, "merchant" to "X", "timestampMs" to -1L),
            "not a map",
        )
        assertTrue(bad.mapNotNull { storedTransactionFromBackup(it) }.isEmpty())
    }

    @Test
    fun malformedFixtureSectionFailsWithClearMessage() {
        val brokenSections = listOf(
            "{\"monthlyLimitPaise\":500000,\"transactions\":[}",
            "{\"themeMode\":\"dark\"",
            "{\"envelope\":{\"iterations\":}}",
            "{\"categoryLimitsPaise\":{\"Food\":1,}}",
        )
        for (broken in brokenSections) {
            val e = assertThrows(IllegalArgumentException::class.java) { JsonParser(broken).parse() }
            assertTrue(
                "message for $broken was: ${e.message}",
                e.message!!.startsWith("Malformed JSON at offset "),
            )
        }
    }
}

/**
 * Minimal strict JSON reader for the test fixture: returns
 * `LinkedHashMap<String, Any?>`, `List<Any?>`, `String`, `Long` (integral
 * numbers), `Double` (fractional/exponent), `Boolean` or `null`. Invalid input
 * throws [IllegalArgumentException] prefixed with the byte offset.
 */
private class JsonParser(private val text: String) {
    private var pos = 0

    fun parse(): Any? {
        val value = parseValue()
        skipWhitespace()
        if (pos != text.length) fail("trailing content")
        return value
    }

    private fun parseValue(): Any? {
        skipWhitespace()
        if (pos >= text.length) fail("unexpected end of input")
        return when (val c = text[pos]) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> parseString()
            't' -> parseLiteral("true", true)
            'f' -> parseLiteral("false", false)
            'n' -> parseLiteral("null", null)
            else -> if (c == '-' || isDigit(c)) parseNumber() else fail("unexpected character '$c'")
        }
    }

    private fun parseObject(): Map<String, Any?> {
        expect('{')
        val out = LinkedHashMap<String, Any?>()
        skipWhitespace()
        if (peek() == '}') {
            pos++
            return out
        }
        while (true) {
            skipWhitespace()
            if (peek() != '"') fail("expected string key")
            val key = parseString()
            skipWhitespace()
            expect(':')
            out[key] = parseValue()
            skipWhitespace()
            when (peek()) {
                ',' -> pos++
                '}' -> {
                    pos++
                    return out
                }
                else -> fail("expected ',' or '}'")
            }
        }
    }

    private fun parseArray(): List<Any?> {
        expect('[')
        val out = mutableListOf<Any?>()
        skipWhitespace()
        if (peek() == ']') {
            pos++
            return out
        }
        while (true) {
            out.add(parseValue())
            skipWhitespace()
            when (peek()) {
                ',' -> pos++
                ']' -> {
                    pos++
                    return out
                }
                else -> fail("expected ',' or ']'")
            }
        }
    }

    private fun parseString(): String {
        expect('"')
        val sb = StringBuilder()
        while (true) {
            if (pos >= text.length) fail("unterminated string")
            when (val c = text[pos++]) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (pos >= text.length) fail("unterminated escape")
                    when (val e = text[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > text.length) fail("truncated \\u escape")
                            val hex = text.substring(pos, pos + 4)
                            val code = hex.toIntOrNull(16) ?: fail("invalid \\u escape '$hex'")
                            sb.append(code.toChar())
                            pos += 4
                        }
                        else -> fail("invalid escape '\\$e'")
                    }
                }
                else -> sb.append(c)
            }
        }
    }

    private fun parseNumber(): Any {
        val start = pos
        if (peek() == '-') pos++
        if (pos >= text.length || !isDigit(text[pos])) fail("invalid number")
        while (pos < text.length && isDigit(text[pos])) pos++
        var fractional = false
        if (pos < text.length && text[pos] == '.') {
            fractional = true
            pos++
            if (pos >= text.length || !isDigit(text[pos])) fail("invalid number")
            while (pos < text.length && isDigit(text[pos])) pos++
        }
        if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
            fractional = true
            pos++
            if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
            if (pos >= text.length || !isDigit(text[pos])) fail("invalid number")
            while (pos < text.length && isDigit(text[pos])) pos++
        }
        val raw = text.substring(start, pos)
        return if (fractional) raw.toDouble() else raw.toLongOrNull() ?: raw.toDouble()
    }

    private fun parseLiteral(word: String, value: Any?): Any? {
        if (!text.startsWith(word, pos)) fail("invalid literal")
        pos += word.length
        return value
    }

    private fun skipWhitespace() {
        while (pos < text.length && text[pos] in WHITESPACE) pos++
    }

    private fun expect(c: Char) {
        if (peek() != c) fail("expected '$c'")
        pos++
    }

    private fun peek(): Char = if (pos < text.length) text[pos] else fail("unexpected end of input")

    private fun fail(message: String): Nothing =
        throw IllegalArgumentException("Malformed JSON at offset $pos: $message")

    private fun isDigit(c: Char): Boolean = c in '0'..'9'

    private companion object {
        val WHITESPACE = charArrayOf(' ', '\t', '\n', '\r')
    }
}

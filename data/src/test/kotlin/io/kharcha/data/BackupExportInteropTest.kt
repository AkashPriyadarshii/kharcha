package io.kharcha.data

import io.kharcha.logic.NumberGrouping
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Reverse half of M5 backup interop: [buildBackupPayload] output feeds
 * [BackupExportJson] and the JS oracle restores the written JSON
 * (`/tmp/opencode/crosscheck-export.js`). The payload is rebuilt from the same
 * rich JS fixture the restore test uses, so both directions share one oracle.
 *
 * `data` has no JSON dependency; [FixtureJson] below decodes the fixture with
 * the JS number model (Long for integral tokens, Double otherwise).
 */
class BackupExportInteropTest {

    private fun resourceText(name: String): String =
        javaClass.getResourceAsStream(name)!!.use { it.readBytes().decodeToString() }

    @Suppress("UNCHECKED_CAST")
    private fun richFixture(): Map<String, Any?> = FixtureJson(resourceText("/backup-fixture-rich.json")).parse() as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun richBackup(): Map<String, Any?> = FixtureJson(richFixture()["plaintext"] as String).parse() as Map<String, Any?>

    private fun sentinelCurrent() = BackupSettingsInput(
        monthlyLimitPaise = 9_999_999L,
        categoryLimitsPaise = linkedMapOf("Sentinel" to 1L),
        themeMode = ThemeMode.LIGHT,
        stealth = false,
        hapticsEnabled = true,
    )

    private fun rebuiltPayload(nowMs: Long): Map<String, Any?> {
        val source = richBackup()
        val patch = extractBackupSettingsPatch(source, sentinelCurrent())
        return buildBackupPayload(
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
            nowMs = nowMs,
        )
    }

    @Test
    fun richFixtureExportsToJsWireJson() {
        val json = BackupExportJson.encode(rebuiltPayload(NOW_MS))
        assertTrue("export must not be empty", json.isNotEmpty())
        assertTrue(json.startsWith("{") && json.endsWith("}"))
        // Deterministic prefix: version then exportedAt, JS key order.
        assertTrue(json.startsWith("{\"version\":1,\"exportedAt\":\"2027-01-15T08:00:00.000Z\","))
        // Non-ASCII survives raw (JS JSON.stringify does not \\u-escape it).
        assertTrue(json.contains("Café ₹ — “chai”"))
        assertTrue(json.contains("emoji 🔐 ünïcode"))
        // Accounts carry the parsed bank/mask, exactly like the JS row.
        assertTrue(json.contains("\"key\":\"hdfc|1234\",\"bankName\":\"hdfc\",\"accountMask\":\"1234\""))

        val out = File("build/interop/kotlin-export.json")
        out.parentFile?.mkdirs()
        out.writeText(json)
        assertTrue(out.length() > 0L)
    }

    @Test
    fun jsStringEscapingMatchesJsonStringify() {
        assertEquals("\"plain\"", BackupExportJson.encode("plain"))
        assertEquals("\"a\\\"b\\\\c\"", BackupExportJson.encode("a\"b\\c"))
        assertEquals("\"\\b\\f\\n\\r\\t\"", BackupExportJson.encode("\b\u000C\n\r\t"))
        assertEquals("\"\\u0000\\u0001\\u001f\"", BackupExportJson.encode("\u0000\u0001\u001f"))
        // Raw non-ASCII, including astral pairs.
        assertEquals("\"₹ ü 🔐\"", BackupExportJson.encode("₹ ü 🔐"))
        // Unpaired surrogates are escaped (ES2019 well-formed stringify).
        assertEquals("\"\\ud800x\"", BackupExportJson.encode("\ud800x"))
        assertEquals("\"\\udc00\"", BackupExportJson.encode("\udc00"))
    }

    @Test
    fun jsNumberFormattingMatchesEcmaToString() {
        assertEquals("60000", BackupExportJson.jsNumber(60_000.0))
        assertEquals("0", BackupExportJson.jsNumber(0.0))
        assertEquals("0", BackupExportJson.jsNumber(-0.0))
        assertEquals("1.5", BackupExportJson.jsNumber(1.5))
        assertEquals("0.1", BackupExportJson.jsNumber(0.1))
        assertEquals("0.30000000000000004", BackupExportJson.jsNumber(0.1 + 0.2))
        assertEquals("0.000001", BackupExportJson.jsNumber(1e-6))
        assertEquals("1e-7", BackupExportJson.jsNumber(1e-7))
        assertEquals("100000000000000000000", BackupExportJson.jsNumber(1e20))
        assertEquals("1e+21", BackupExportJson.jsNumber(1e21))
        assertEquals("-123.25", BackupExportJson.jsNumber(-123.25))
        assertEquals("null", BackupExportJson.jsNumber(Double.NaN))
        assertEquals("null", BackupExportJson.jsNumber(Double.POSITIVE_INFINITY))
        assertEquals("42", BackupExportJson.encode(42L))
    }

    @Test
    fun mapOrderIsInsertionOrderAndUnsupportedTypesFail() {
        val payload = linkedMapOf<String, Any?>(
            "z" to 1L,
            "a" to listOf(true, null, "x"),
            "m" to linkedMapOf<String, Any?>("second" to 2L, "first" to 1L),
        )
        assertEquals("{\"z\":1,\"a\":[true,null,\"x\"],\"m\":{\"second\":2,\"first\":1}}", BackupExportJson.encode(payload))
        assertThrows(IllegalArgumentException::class.java) { BackupExportJson.encode(Any()) }
    }

    private companion object {
        const val NOW_MS: Long = 1_800_000_000_000L // 2027-01-15T08:00:00.000Z
    }
}

/**
 * Minimal strict JSON reader for the fixture: objects keep insertion order,
 * integral numbers become [Long] and fractional/exponent ones [Double], so the
 * rebuilt payload sees the same shapes as the JS oracle.
 */
private class FixtureJson(private val text: String) {
    private var pos = 0

    fun parse(): Any? {
        val value = parseValue()
        skipWhitespace()
        require(pos == text.length) { "trailing content at $pos" }
        return value
    }

    private fun parseValue(): Any? {
        skipWhitespace()
        require(pos < text.length) { "unexpected end" }
        return when (val c = text[pos]) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> parseString()
            't' -> parseLiteral("true", true)
            'f' -> parseLiteral("false", false)
            'n' -> parseLiteral("null", null)
            else -> if (c == '-' || c in '0'..'9') parseNumber() else throw IllegalArgumentException("unexpected '$c' at $pos")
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
            require(peek() == '"') { "expected key at $pos" }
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
                else -> throw IllegalArgumentException("expected ',' or '}' at $pos")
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
                else -> throw IllegalArgumentException("expected ',' or ']' at $pos")
            }
        }
    }

    private fun parseString(): String {
        expect('"')
        val sb = StringBuilder()
        while (true) {
            require(pos < text.length) { "unterminated string" }
            when (val c = text[pos++]) {
                '"' -> return sb.toString()
                '\\' -> {
                    require(pos < text.length) { "unterminated escape" }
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
                            require(pos + 4 <= text.length) { "truncated \\u" }
                            val hex = text.substring(pos, pos + 4)
                            sb.append(hex.toInt(16).toChar())
                            pos += 4
                        }
                        else -> throw IllegalArgumentException("bad escape '\\$e'")
                    }
                }
                else -> sb.append(c)
            }
        }
    }

    private fun parseNumber(): Any {
        val start = pos
        if (peek() == '-') pos++
        while (pos < text.length && text[pos] in '0'..'9') pos++
        var fractional = false
        if (pos < text.length && text[pos] == '.') {
            fractional = true
            pos++
            while (pos < text.length && text[pos] in '0'..'9') pos++
        }
        if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
            fractional = true
            pos++
            if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
            while (pos < text.length && text[pos] in '0'..'9') pos++
        }
        val raw = text.substring(start, pos)
        return if (fractional) raw.toDouble() else raw.toLongOrNull() ?: raw.toDouble()
    }

    private fun parseLiteral(word: String, value: Any?): Any? {
        require(text.startsWith(word, pos)) { "bad literal at $pos" }
        pos += word.length
        return value
    }

    private fun skipWhitespace() {
        while (pos < text.length && text[pos] in charArrayOf(' ', '\t', '\n', '\r')) pos++
    }

    private fun expect(c: Char) {
        require(peek() == c) { "expected '$c' at $pos" }
        pos++
    }

    private fun peek(): Char {
        require(pos < text.length) { "unexpected end" }
        return text[pos]
    }
}

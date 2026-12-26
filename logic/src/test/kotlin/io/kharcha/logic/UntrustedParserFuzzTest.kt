package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/**
 * Deterministic fuzz-hardening of the untrusted-input parsers: malformed
 * input must never throw, hang or emit out-of-range values. Every generator
 * is seeded ([Random]) so a failure is reproducible from the reported seed
 * and iteration; iteration counts are bounded so a runaway loop fails fast
 * instead of hanging the suite.
 *
 * Covered here: statement CSV ([StatementTable]), transaction CSV import
 * ([CsvImport]), SMS redaction ([SmsTeach]), backup JSON preview
 * ([BackupPreview]) and XLSX ([StatementXlsx]).
 */
class UntrustedParserFuzzTest {

    // ------------------------------------------------------------ generators

    private class Gen(seed: Int) {
        val rnd = Random(seed)

        fun int(lo: Int, hi: Int): Int = if (hi <= lo) lo else rnd.nextInt(lo, hi + 1)
        fun bool(p: Double = 0.5): Boolean = rnd.nextDouble() < p
        fun <T> pick(items: List<T>): T = items[rnd.nextInt(items.size)]

        private val alphabet = listOf(
            '"', '\'', ',', ';', '|', ':', '\n', '\r', '\t', ' ', '\\', '/', '-', '+', '.', '_',
            '0', '1', '5', '9', 'a', 'z', 'A', 'Z', '₹', '€', 'ü', 'ß', '中', '\u00A0', '\u000B',
            '\u000C', '\u2028', '\u2029', '\uFEFF', '\uFFFF', '\uD800', '\uDC00', '\uD83D', '(', ')',
            '@', '#', '%', 'e', 'E', 'x', 'X', '*', '=', '[', ']', '{', '}',
        )

        /** Random text mixing ASCII, exotic whitespace, controls and lone surrogates. */
        fun unicode(maxLen: Int): String {
            val sb = StringBuilder()
            repeat(int(0, maxLen)) {
                if (bool(0.2)) sb.append(rnd.nextInt(0x10000).toChar()) else sb.append(pick(alphabet))
            }
            return sb.toString()
        }

        /** Random edits (insert/delete/replace/truncate) against a valid fixture. */
        fun mutate(base: String, maxEdits: Int): String {
            val sb = StringBuilder(base)
            repeat(int(1, maxEdits)) {
                when (int(0, 3)) {
                    0 -> if (sb.isNotEmpty()) sb.deleteCharAt(rnd.nextInt(sb.length))
                    1 -> sb.insert(rnd.nextInt(sb.length + 1), pick(alphabet))
                    2 -> if (sb.isNotEmpty()) sb.setCharAt(rnd.nextInt(sb.length), pick(alphabet))
                    else -> if (sb.isNotEmpty()) sb.setLength(rnd.nextInt(sb.length + 1))
                }
            }
            return sb.toString()
        }

        fun truncate(base: String): String = base.substring(0, int(0, base.length))

        private fun csvField(): String = when (int(0, 5)) {
            0 -> ""
            1 -> unicode(int(0, 10))
            2 -> "\"" + unicode(int(0, 8)).replace("\"", "\"\"") + "\""
            3 -> "\"" + List(int(1, 4)) { pick(listOf("a,b", "x\ny", "\"\"", "12.34", "", "₹1,00,000.50")) }
                .joinToString(if (bool(0.5)) "," else "\n") + "\""
            4 -> pick(
                listOf(
                    "1,234.50", "-500", "₹1,000", "12.345", "9".repeat(int(1, 40)),
                    "9223372036854775808", "NaN", "Infinity", "1e309", "-0.00",
                    "(1,234.50) Dr", "100 Cr.", "Rs. 5,00,000", "+", "-", "--", "1.2.3",
                ),
            )
            else -> "field${int(0, 9)}"
        }

        /** Random CSV-ish text with nested quotes, commas, embedded newlines. */
        fun csvish(maxRows: Int): String {
            val sb = StringBuilder()
            repeat(int(0, maxRows)) {
                repeat(int(0, 6)) { f ->
                    if (f > 0) sb.append(if (bool(0.05)) '\n' else ',')
                    sb.append(csvField())
                }
                sb.append(pick(listOf("\n", "\r\n", "\r", "")))
            }
            return sb.toString()
        }

        /** Random JSON-shaped value, depth-bounded so the test itself cannot overflow. */
        fun jsonValue(depth: Int = 0): Any? = when (int(0, if (depth >= 4) 6 else 9)) {
            0 -> null
            1 -> bool()
            2 -> pick(listOf(0L, -1L, 1L, Long.MAX_VALUE, Long.MIN_VALUE, 9_007_199_254_740_991L))
            3 -> pick(listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -0.0, 1e308, -1e308, 0.5))
            4 -> pick(listOf("", " ", "NaN", "Infinity", "-0", "1e999", "9007199254740993", "\u0000", "\uD800", "😀", "9".repeat(int(1, 30))))
            5 -> unicode(int(0, 24))
            6 -> "tx${int(0, 5)}"
            7 -> List(int(0, 5)) { jsonValue(depth + 1) }
            8 -> HashMap<String, Any?>().apply { repeat(int(0, 4)) { put(unicode(int(0, 6)), jsonValue(depth + 1)) } }
            else -> linkedMapOf<String, Any?>().apply { repeat(int(0, 4)) { put(fuzzKey(), jsonValue(depth + 1)) } }
        }

        fun fuzzKey(): String = pick(backupKeys + unicode(int(0, 6)))

        fun jsonText(maxDepth: Int): String = when (int(0, 5)) {
            0 -> jsonValue(int(0, maxDepth - 1)).toString()
            1 -> "[".repeat(int(0, maxDepth)) + "]".repeat(int(0, maxDepth))
            2 -> "{\"transactions\":" + jsonValue(int(0, maxDepth - 1)) + "}"
            3 -> pick(listOf("{\"transactions\":[", "{\"transactions\":[{", "{\"transactions\":[}", "{\"transactions\":[]}x"))
            4 -> "{\"transactions\":[" + List(int(0, 4)) { jsonValue(int(0, maxDepth - 1)) }.joinToString(",") + "]}"
            else -> unicode(int(0, 200))
        }
    }

    // ------------------------------------------------------------- fixtures

    private val validStatementCsv = listOf(
        "Date,Description,Debit,Credit,Balance",
        "01/02/2026,\"Tea, coffee\",\"1,234.50\",,\"9,876.50\"",
        "02/02/2026,\"Say \"\"hi\"\"\",,\"2,50,000.00\",\"2,59,876.50\"",
        "03/02/2026,Numeric,250.5,,\"2,59,626.00\"",
    ).joinToString("\r\n")

    private val validImportCsv = listOf(
        "id,date,merchant,category,type,amount_inr,payment_method,upi_ref,note",
        "tx1,2026-12-01T10:00:00.000Z,\"Swiggy, Inc.\",Food,debit,249.50,UPI,123,\"Lunch \"\"special\"\"\"",
        "tx2,2026-12-02,Employer,Income,income,50000.00,Bank,,Salary",
    ).joinToString("\n")

    private val validSms =
        "Your A/c XX1234 debited by Rs.1,234.50 on 01/02/2026. UPI Ref 123456789012. " +
            "Avl Bal Rs 9,876.50. OTP 123456 for verification. Card ending 9876."

    private val validBackupJson =
        "{\"version\":1,\"exportedAt\":\"2027-01-15T08:00:00.000Z\",\"themeMode\":\"dark\"," +
            "\"transactions\":[{\"id\":1,\"amountPaise\":100,\"merchant\":\"Tea\"}],\"goals\":[]}"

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

    private fun escape(bytes: ByteArray): String =
        bytes.take(96).joinToString(" ") { (it.toInt() and 0xff).toString(16).padStart(2, '0') } +
            if (bytes.size > 96) " …(${bytes.size} bytes)" else ""

    private fun report(i: Int, input: String, e: Throwable): Nothing =
        throw AssertionError("fuzz failure at iteration=$i input=<<${escape(input)}>>", e)

    private fun report(i: Int, input: ByteArray, e: Throwable): Nothing =
        throw AssertionError("fuzz failure at iteration=$i input=<<${escape(input)}>>", e)

    private fun resourceBytes(name: String): ByteArray =
        javaClass.getResourceAsStream("/$name")!!.use { it.readBytes() }

    // ------------------------------------------------- statement CSV fuzz

    @Test(timeout = 120_000)
    fun statementCsvNeverThrowsOnSeededGarbage() {
        val g = Gen(0x57A7E)
        repeat(3000) { i ->
            val text = when (i % 5) {
                0 -> g.unicode(g.int(0, 300))
                1 -> g.mutate(validStatementCsv, g.int(1, 10))
                2 -> g.truncate(validStatementCsv)
                3 -> g.csvish(g.int(0, 25))
                else -> g.mutate(g.csvish(6), 5)
            }
            try {
                val r = StatementTable.parseStatementCsv(text)
                assertEquals("rows+rejected must equal totalDataRows", r.totalDataRows, r.rows.size + r.rejected.size)
                assertEquals("rowIndex must be unique", r.rows.size, r.rows.map { it.rowIndex }.toSet().size)
                for (row in r.rows) {
                    assertTrue("accepted row must keep its date", row.dateRaw.isNotEmpty())
                    assertTrue("accepted row must keep its description", row.description.isNotEmpty())
                    row.debitPaise?.let { assertTrue("debit magnitude", it in 0..JsCompat.MAX_SAFE_LONG) }
                    row.creditPaise?.let { assertTrue("credit magnitude", it in 0..JsCompat.MAX_SAFE_LONG) }
                    row.signedPaise?.let { assertTrue("signed range", it in -JsCompat.MAX_SAFE_LONG..JsCompat.MAX_SAFE_LONG) }
                    row.balancePaise?.let { assertTrue("balance range", it in -JsCompat.MAX_SAFE_LONG..JsCompat.MAX_SAFE_LONG) }
                    val debit = row.debitPaise
                    val credit = row.creditPaise
                    if (debit != null && credit != null) {
                        assertEquals("signed = credit - debit", credit - debit, row.signedPaise)
                    } else if (credit != null) {
                        assertEquals("signed = credit", credit, row.signedPaise)
                    } else if (debit != null) {
                        assertEquals("signed = -debit", if (debit == 0L) 0L else -debit, row.signedPaise)
                    }
                }
                if (r.truncated) {
                    assertEquals(StatementTable.MAX_CSV_ROWS, StatementTable.parseCsvText(text).size)
                }
            } catch (e: Throwable) {
                if (e is OutOfMemoryError) throw e
                report(i, text, e)
            }
        }
    }

    // ------------------------------------------------ transaction CSV import

    @Test(timeout = 120_000)
    fun transactionCsvImportNeverThrowsOnSeededGarbage() {
        val g = Gen(0x1A9)
        repeat(2000) { i ->
            val text = when (i % 5) {
                0 -> g.unicode(g.int(0, 300))
                1 -> g.mutate(validImportCsv, g.int(1, 10))
                2 -> g.truncate(validImportCsv)
                3 -> g.csvish(g.int(0, 20))
                else -> g.mutate(g.csvish(8), 5)
            }
            try {
                val r = CsvImport.parseTransactionsCsv(text)
                val lines = text.count { it == '\n' } + text.count { it == '\r' } + 1
                for (row in r.rows) {
                    assertTrue("amount non-negative and bounded: ${row.amountPaise}", row.amountPaise in 1..JsCompat.MAX_SAFE_LONG)
                    assertTrue("merchant non-empty", row.merchant.isNotEmpty())
                }
                for (e in r.errors) {
                    assertTrue("error line in range: ${e.line}", e.line in 1..lines)
                    assertTrue("error message non-empty", e.message.isNotEmpty())
                }
                assertTrue("rows+errors bounded by physical lines", r.rows.size + r.errors.size <= lines)
            } catch (e: Throwable) {
                if (e is OutOfMemoryError) throw e
                report(i, text, e)
            }
        }
    }

    // ------------------------------------------------------------- SMS fuzz

    @Test(timeout = 120_000)
    fun smsRedactionNeverThrowsOnSeededGarbage() {
        val g = Gen(0x5A15)
        repeat(2000) { i ->
            val text = when (i % 4) {
                0 -> g.unicode(g.int(0, 300))
                1 -> g.mutate(validSms, g.int(1, 10))
                2 -> g.truncate(validSms)
                else -> g.mutate(g.unicode(g.int(0, 40)), 3)
            }
            try {
                val out = SmsTeach.redactSensitiveSms(text)
                assertEquals("redaction must be idempotent", out, SmsTeach.redactSensitiveSms(out))
                if (JsCompat.trimJs(text).isNotEmpty()) assertTrue("non-blank input cannot vanish", out.isNotEmpty())
                assertTrue("redaction output must stay bounded", out.length <= text.length * 8 + 32)
            } catch (e: Throwable) {
                if (e is OutOfMemoryError) throw e
                report(i, text, e)
            }
        }
    }

    // --------------------------------------------------- backup JSON preview

    @Test(timeout = 120_000)
    fun backupJsonPreviewNeverThrowsOnSeededGarbage() {
        val g = Gen(0xBAC)
        repeat(3000) { i ->
            val text = when (i % 5) {
                0 -> g.unicode(g.int(0, 300))
                1 -> g.mutate(validBackupJson, g.int(1, 10))
                2 -> g.truncate(validBackupJson)
                3 -> g.jsonText(maxDepth = 64)
                else -> g.mutate(g.jsonText(maxDepth = 16), 5)
            }
            try {
                val result = BackupPreview.summarizeBackupJson(text)
                when (result) {
                    is BackupPreviewResult.Count -> assertTrue("count non-negative", result.count >= 0)
                    is BackupPreviewResult.Error -> assertTrue("error message non-empty", result.error.isNotEmpty())
                }
                assertEquals("preview must be deterministic", result, BackupPreview.summarizeBackupJson(text))
            } catch (e: Throwable) {
                if (e is OutOfMemoryError) throw e
                report(i, text, e)
            }
        }
    }

    // ------------------------------------------------------------- XLSX fuzz

    @Test(timeout = 120_000)
    fun statementXlsxNeverThrowsOnSeededGarbage() {
        val g = Gen(0x7157)
        val fixture = resourceBytes("statement-xlsx/roundtrip.xlsx")
        repeat(400) { i ->
            val buf = when (i % 3) {
                0 -> ByteArray(g.int(0, 256)) { g.rnd.nextInt(256).toByte() }
                1 -> fixture.copyOf(g.int(0, fixture.size))
                else -> fixture.copyOf().also { b ->
                    repeat(g.int(1, 8)) { if (b.isNotEmpty()) b[g.rnd.nextInt(b.size)] = g.rnd.nextInt(256).toByte() }
                }
            }
            try {
                when (val result = StatementXlsx.xlsxArrayBufferToCsvText(buf)) {
                    is XlsxToCsvResult.Success -> {
                        assertTrue("sheet name non-empty", result.sheetName.isNotEmpty())
                        assertNotEquals("successful CSV must map headers", null, StatementTable.parseStatementCsv(result.csvText).header)
                    }
                    is XlsxToCsvResult.Failure ->
                        assertTrue("known error: ${result.error}", result.error == XlsxError.NO_SHEET || result.error == XlsxError.UNREADABLE)
                }
            } catch (e: Throwable) {
                if (e is OutOfMemoryError) throw e
                report(i, buf, e)
            }
        }
    }

    // --------------------------------------------------------- regressions

    /**
     * Regression: a 500k-digit amount cell must not spend seconds (or worse
     * per cell) inside `BigInteger(String)`. 17+ significant digits already
     * exceeds MAX_SAFE, so the parsers reject before parsing; every path
     * returns "invalid" in milliseconds. Without the guards this test times
     * out (measured ~7.6 s per path before).
     */
    @Test(timeout = 10_000)
    fun hugeNumericAmountCellsAreRejectedWithoutBigIntegerBlowup() {
        val digits = "9".repeat(500_000)
        val imported = CsvImport.parseTransactionsCsv("merchant,amount_inr\nx,$digits")
        assertTrue("huge amount cannot import", imported.rows.isEmpty())
        assertEquals(1, imported.errors.size)
        val statement = StatementTable.parseStatementCsv("Date,Description,Debit\n01/02/2026,x,$digits.123")
        assertTrue("huge amount cannot parse", statement.rows.isEmpty())
        assertEquals(1, statement.rejected.size)
        assertNull("huge rupees cannot parse", Money.parseRupeesToPaise(digits))

        // A huge run of leading zeros has a small value: still accepted, fast.
        val zeros = "0".repeat(500_000)
        assertEquals(500L, Money.parseRupeesToPaise(zeros + "5"))
        val zeroPadded = CsvImport.parseTransactionsCsv("merchant,amount_inr\nx,${zeros}5")
        assertEquals(1, zeroPadded.rows.size)
        assertEquals(500L, zeroPadded.rows[0].amountPaise)
        val zeroPaddedPaise = CsvImport.parseTransactionsCsv("merchant,amount_paise\nx,${zeros}7")
        assertEquals(1, zeroPaddedPaise.rows.size)
        assertEquals(7L, zeroPaddedPaise.rows[0].amountPaise)
        val zeroPaddedStatement = StatementTable.parseStatementCsv("Date,Description,Debit\n01/02/2026,x,${zeros}5.123")
        assertEquals(1, zeroPaddedStatement.rows.size)
        assertEquals(512L, zeroPaddedStatement.rows[0].debitPaise)
    }

    /**
     * Regression: stripping repeated currency prefixes used to copy the whole
     * remaining string per prefix, quadratic on untrusted cells. The scan is
     * now index-based, so a 1M-char prefix run parses in milliseconds.
     */
    @Test(timeout = 10_000)
    fun longCurrencyPrefixRunParsesInLinearTime() {
        val prefixes = "rs".repeat(500_000)
        val r = StatementTable.parseStatementCsv("Date,Description,Debit\n01/02/2026,x,${prefixes}100")
        assertEquals(1, r.rows.size)
        assertEquals(10_000L, r.rows[0].debitPaise)
    }

    /** The row cap truncates instead of growing without bound. */
    @Test(timeout = 60_000)
    fun rowCapTruncatesInsteadOfGrowing() {
        val text = "Date,Description,Debit\n" + "01/02/2026,x,1\n".repeat(StatementTable.MAX_CSV_ROWS + 50)
        val r = StatementTable.parseStatementCsv(text)
        assertTrue("row cap must report truncation", r.truncated)
        assertEquals(StatementTable.MAX_CSV_ROWS - 1, r.totalDataRows)
    }

    /** Rewrites the worksheet `<dimension ref>` inside a real XLSX fixture. */
    private fun withDimension(xlsx: ByteArray, dimension: String): ByteArray {
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(xlsx)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes()
            }
        }
        val sheet = entries.keys.first { it.startsWith("xl/worksheets/") && it.endsWith(".xml") }
        val xml = entries.getValue(sheet).toString(Charsets.UTF_8)
        val rewritten = xml.replace(Regex("<dimension ref=\"[^\"]*\"/>"), "<dimension ref=\"$dimension\"/>")
        assertNotEquals("fixture must contain a dimension element", xml, rewritten)
        entries[sheet] = rewritten.toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /**
     * Regression: a worksheet dimension lying about the used range must not
     * materialize millions of padded rows. `A1:ZZ100000` is 2.6M cells, above
     * the 2M guard; before the guard this produced a multi-megabyte CSV (and
     * `A1:XFD1048576` an OOM). The lying dimension is ignored, so the CSV
     * equals the one from the untouched fixture.
     */
    @Test(timeout = 60_000)
    fun lyingHugeWorksheetDimensionIsIgnored() {
        val fixture = resourceBytes("statement-xlsx/roundtrip.xlsx")
        val expected = StatementXlsx.xlsxArrayBufferToCsvText(fixture) as XlsxToCsvResult.Success
        val lying = withDimension(fixture, "A1:ZZ100000")
        assertEquals(expected, StatementXlsx.xlsxArrayBufferToCsvText(lying))
        assertEquals(expected.csvText, StatementXlsx.workbookSheetCsvTexts(lying).single().second)
    }

    /**
     * Regression: a dimension row/column beyond the Excel grid (or beyond Int)
     * must not throw out of [StatementXlsx.workbookSheetCsvTexts]; it is ignored.
     */
    @Test(timeout = 60_000)
    fun outOfGridWorksheetDimensionIsIgnoredWithoutThrowing() {
        val fixture = resourceBytes("statement-xlsx/roundtrip.xlsx")
        val expected = StatementXlsx.xlsxArrayBufferToCsvText(fixture) as XlsxToCsvResult.Success
        for (dimension in listOf("A99999999999:B1", "A1:XFD1048577", "A1:ZZZZZZZZZZ1")) {
            val buf = withDimension(fixture, dimension)
            assertEquals("dimension $dimension", expected.csvText, StatementXlsx.workbookSheetCsvTexts(buf).single().second)
            assertEquals("dimension $dimension", expected, StatementXlsx.xlsxArrayBufferToCsvText(buf))
        }
    }
}

/** Real backup payload keys, so the JSON fuzz hits decode branches, not just junk. */
private val backupKeys = listOf(
    "version", "exportedAt", "monthlyLimitPaise", "categoryLimitsPaise", "themeMode", "stealth",
    "hapticsEnabled", "merchantCategories", "customCategories", "hiddenCategoryIds", "profileName",
    "lockTimeoutMs", "homeBannerDismissedForPeriod", "trackedBills", "goals", "challenges", "budgets",
    "accounts", "consciencePrefs", "insightDismissals", "rules", "homeSectionOrder",
    "homeHiddenSections", "transactions", "amountPaise", "timestampMs", "merchant", "id", "category",
    "isIncome", "upiRef", "balancePaise", "accountMask", "bankName", "needsReview", "paymentMethod",
    "note", "sender", "contentHash", "isDeleted", "evidenceSnippet", "outcomeKind", "confidence",
    "reviewReason", "groupId",
)

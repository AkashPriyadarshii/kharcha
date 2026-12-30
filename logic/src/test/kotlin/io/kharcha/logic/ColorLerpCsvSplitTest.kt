package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Ported verbatim from kharcha oracle tests: money.test.mjs (lerpHex,
// budgetBarColor, escapeCsvCell, buildTransactionsCsv) + split.test.mjs.
class ColorLerpCsvSplitTest {

    @Test
    fun lerpHex_clampingAndMidpoint() {
        assertEquals("#000000", ColorLerp.lerpHex("#000000", "#FFFFFF", -0.5))
        assertEquals("#ffffff", ColorLerp.lerpHex("#000000", "#FFFFFF", 1.5))
        assertEquals("#808080", ColorLerp.lerpHex("#000000", "#FFFFFF", 0.5))
        assertEquals("#000000", ColorLerp.lerpHex("#000000", "#FFFFFF", Double.NaN))
    }

    @Test
    fun budgetBarColor_nanInfinitySafe() {
        assertEquals("#22C58B", ColorLerp.budgetBarColor(Double.NaN, false, "#22C58B", "#F59E0B", "#EF4444"))
        assertEquals("#EF4444", ColorLerp.budgetBarColor(Double.POSITIVE_INFINITY, false, "#22C58B", "#F59E0B", "#EF4444"))
    }

    @Test
    fun budgetBarColor_thresholds() {
        val accent = "#22c58b"; val warn = "#fbbf24"; val spendOver = "#fb7185"
        assertEquals(accent, ColorLerp.budgetBarColor(0.0, false, accent, warn, spendOver))
        assertEquals(accent, ColorLerp.budgetBarColor(70.0, false, accent, warn, spendOver))
        assertEquals(ColorLerp.lerpHex(accent, warn, 0.5), ColorLerp.budgetBarColor(80.0, false, accent, warn, spendOver))
        assertEquals(warn, ColorLerp.budgetBarColor(90.0, false, accent, warn, spendOver))
        assertEquals(ColorLerp.lerpHex(warn, spendOver, 0.5), ColorLerp.budgetBarColor(95.0, false, accent, warn, spendOver))
        assertEquals(spendOver, ColorLerp.budgetBarColor(100.0, false, accent, warn, spendOver))
        assertEquals(spendOver, ColorLerp.budgetBarColor(50.0, true, accent, warn, spendOver))
    }

    @Test
    fun escapeCsvCell_formulaInjection() {
        assertEquals("'=SUM(A1:A2)", CsvBuild.escapeCsvCell("=SUM(A1:A2)"))
        assertEquals("'  =SUM(A1:A2)", CsvBuild.escapeCsvCell("  =SUM(A1:A2)"))
        assertEquals("\"'\n+cmd\"", CsvBuild.escapeCsvCell("\n+cmd"))
        assertEquals("\"'+cmd|\"\"/C calc\"\"!A0\"", CsvBuild.escapeCsvCell("+cmd|\"/C calc\"!A0"))
        assertEquals("'-100", CsvBuild.escapeCsvCell("-100"))
        assertEquals("'@evil", CsvBuild.escapeCsvCell("@evil"))
        assertEquals("'\t123", CsvBuild.escapeCsvCell("\t123"))
        assertEquals("\"Coffee, Tea\"", CsvBuild.escapeCsvCell("Coffee, Tea"))
    }

    @Test
    fun buildTransactionsCsv_headerAndEscapedRows() {
        val csv = CsvBuild.buildTransactionsCsv(
            listOf(
                CsvExportRow(
                    id = 1, amountPaise = 34050, merchant = "=Zomato", category = "Food",
                    isIncome = false, upiRef = "123456", paymentMethod = "UPI",
                    note = "lunch, team", timestampMs = 1700000000000L,
                )
            )
        )
        val lines = csv.split("\n")
        assertEquals(2, lines.size)
        assertEquals("id,date,merchant,category,type,amount_inr,payment_method,upi_ref,note", lines[0])
        assertTrue(lines[1].contains("\"'=Zomato\""))
        assertTrue(lines[1].contains("340.50"))
        assertTrue(lines[1].contains("\"lunch, team\""))
        // JS toISOString always carries millis.
        assertTrue(lines[1].contains("2023-11-14T22:13:20.000Z"))
    }

    @Test
    fun buildTransactionsCsv_longMinValueDoesNotWrap() {
        val csv = CsvBuild.buildTransactionsCsv(
            listOf(
                CsvExportRow(
                    id = 1, amountPaise = Long.MIN_VALUE, merchant = "Edge", category = "Other",
                    isIncome = false, timestampMs = 1700000000000L,
                )
            )
        )
        val amountField = csv.split("\n")[1].split(",")[5]
        assertEquals("-92233720368547758.07", amountField)
    }

    private fun parse(raw: String) = Money.parseSignedRupeesToPaise(raw)

    @Test
    fun prepareBalances_personNFallbackAndIds() {
        val res = SplitLogic.prepareBalancesForSettlement(
            listOf(
                SplitLogic.BalanceDraft(name = "  ", netRupees = "100"),
                SplitLogic.BalanceDraft(name = "Bob", netRupees = "-100"),
            ), ::parse
        )
        assertEquals(
            listOf(
                SplitLogic.PreparedBalance("row-1", "Person 1", 10000),
                SplitLogic.PreparedBalance("row-2", "Bob", -10000),
            ), res.parsed
        )
        assertEquals(0L, res.sumPaise)
        assertTrue(res.hasNonZero)

        val ids = SplitLogic.prepareBalancesForSettlement(
            listOf(
                SplitLogic.BalanceDraft(id = "p-7", name = "Bob", netRupees = "10"),
                SplitLogic.BalanceDraft(id = "p-9", name = "Bob", netRupees = "-10"),
            ), ::parse
        )
        assertEquals(listOf("p-7", "p-9"), ids.parsed.map { it.id })
    }

    @Test
    fun prepareBalances_invalidBlocksEmptyDoesNot() {
        val invalid = SplitLogic.prepareBalancesForSettlement(
            listOf(
                SplitLogic.BalanceDraft(name = "Alice", netRupees = "not-a-number"),
                SplitLogic.BalanceDraft(name = "Bob", netRupees = "-100"),
            ), ::parse
        )
        assertTrue(invalid.hasInvalid)
        assertEquals(listOf("Alice"), invalid.invalidLabels)
        assertEquals(0L, invalid.parsed[0].netBalancePaise)

        val empty = SplitLogic.prepareBalancesForSettlement(
            listOf(
                SplitLogic.BalanceDraft(name = "", netRupees = ""),
                SplitLogic.BalanceDraft(name = "", netRupees = "0"),
            ), ::parse
        )
        assertEquals(0L, empty.sumPaise)
        assertFalse(empty.hasNonZero)
        assertFalse(empty.hasInvalid)
    }

    @Test
    fun parseSplitPrefillParams_cases() {
        assertEquals(
            SplitLogic.SplitPrefillParams("250.50", "Swiggy", "split"),
            SplitLogic.parseSplitPrefillParams(" 250.50 ", " Swiggy ")
        )
        assertEquals("1250.50", SplitLogic.parseSplitPrefillParams("1,250.50", "Zomato")!!.billRupees)
        assertNull(SplitLogic.parseSplitPrefillParams(null, null))
        assertNull(SplitLogic.parseSplitPrefillParams("0", null))
        assertNull(SplitLogic.parseSplitPrefillParams("-50", null))
        assertNull(SplitLogic.parseSplitPrefillParams("abc", null))
        assertNull(SplitLogic.parseSplitPrefillParams("1e5", null))
        assertNull(SplitLogic.parseSplitPrefillParams("10.999", null))
        assertNull(SplitLogic.parseSplitPrefillParams("Infinity", null))
        assertEquals(null, SplitLogic.parseSplitPrefillParams("100", "   ")!!.merchant)
    }

    @Test
    fun settlementPayloadAndVpa() {
        assertEquals(
            SplitLogic.SettlementTxPayload(15000, "Alice → Bob", "Transfer", "Split settlement"),
            SplitLogic.buildSettlementTxPayload("Alice", "Bob", 15000)
        )
        for (ok in listOf("alice@okhdfcbank", "a.b-c_d@okaxis", "name@okbank", "ab@ok")) {
            assertTrue("expected valid: $ok", SplitLogic.isValidVpa(ok))
        }
        for (bad in listOf("", "alice", "alice@", "@okbank", "alice@@okbank", "alice @okbank", "alice@okbank!", "a@okbank", "alice@ok_bank")) {
            assertFalse("expected invalid: $bad", SplitLogic.isValidVpa(bad))
        }
    }

    // Doubt-review widening: JS Date.parse accepts these bank formats.
    @Test
    fun csvDates_bankFormatsParse() {
        fun tsOf(date: String): Long? {
            val csv = "merchant,amount_inr,date\nSwiggy,100,\"$date\""
            val res = CsvImport.parseTransactionsCsv(csv)
            return res.rows.firstOrNull()?.timestampMs
        }
        for (d in listOf("2026-12-25 10:00:00", "Dec 25, 2026", "2026/12/25", "2026-12-25")) {
            val ts = tsOf(d)
            assertNotNull("expected parse for: $d", ts)
            val local = java.time.LocalDateTime.ofInstant(
                java.time.Instant.ofEpochMilli(ts!!), java.time.ZoneId.systemDefault()
            )
            assertEquals(2026, local.year)
            assertEquals(12, local.monthValue)
            assertEquals(25, local.dayOfMonth)
        }
        assertEquals(10, java.time.LocalDateTime.ofInstant(
            java.time.Instant.ofEpochMilli(tsOf("2026-12-25 10:00:00")!!), java.time.ZoneId.systemDefault()
        ).hour)
    }
}

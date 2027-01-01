package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class ExportDataTest {
    private fun at(y: Int, m0: Int, d: Int, h: Int = 0, mi: Int = 0, s: Int = 0): Long =
        LocalDateTime.of(y, m0 + 1, d, h, mi, s).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private val now = at(2026, 11, 15, 12)
    private val dec1 = at(2026, 11, 1)
    private val nov30End = at(2026, 10, 30, 23, 59, 59)
    private val oct1 = at(2026, 9, 1)
    private val sep30End = at(2026, 8, 30, 23, 59, 59)
    private val dec31End = at(2026, 11, 31, 23, 59, 59)
    private val jan1_2027 = at(2027, 0, 1)

    private var nextId = 1L
    private fun tx(
        id: Long = nextId++, amountPaise: Long = 105L, merchant: String? = "Corner Shop", category: String? = "Food",
        isIncome: Boolean = false, timestampMs: Long = dec1, bankName: String? = "HDFC", accountMask: String? = "1234",
        note: String? = "lunch", paymentMethod: String? = null, upiRef: String? = null, isDeleted: Boolean? = false,
    ) = ExportTxLike(id, amountPaise, merchant, category, isIncome, timestampMs, bankName, accountMask, note, paymentMethod, upiRef, isDeleted)

    @Test fun txToExportRowLocalDateIsoFieldsExpenseSign() {
        val row = ExportData.txToExportRow(tx(timestampMs = at(2026, 11, 9, 13, 5, 7)))
        assertEquals("2026-12-09T13:05:07", row.dateIso)
        assertEquals("Corner Shop", row.merchant)
        assertEquals("Food", row.category)
        assertEquals(ExportTxType.EXPENSE, row.type)
        assertEquals("-1.05", row.amountRupees)
        assertEquals("HDFC", row.bankName)
        assertEquals("1234", row.accountMask)
        assertEquals("lunch", row.note)
        assertEquals("no", row.deleted)
    }

    @Test fun txToExportRowNullFieldsBecomeEmpty() {
        val row = ExportData.txToExportRow(tx(bankName = null, accountMask = null, note = null))
        assertEquals("", row.bankName)
        assertEquals("", row.accountMask)
        assertEquals("", row.note)
    }

    @Test fun txToExportRowPreservesPaymentMethodAndUpiRef() {
        val row = ExportData.txToExportRow(tx(paymentMethod = "UPI", upiRef = "123456789012"))
        assertEquals("UPI", row.paymentMethod)
        assertEquals("123456789012", row.upiRef)
        val bare = ExportData.txToExportRow(tx(paymentMethod = null, upiRef = null))
        assertEquals("", bare.paymentMethod)
        assertEquals("", bare.upiRef)
    }

    @Test fun txToExportRowDeletedFlag() {
        assertEquals("yes", ExportData.txToExportRow(tx(isDeleted = true)).deleted)
        assertEquals("no", ExportData.txToExportRow(tx(isDeleted = false)).deleted)
    }

    @Test fun amountRupeesExact2dp() {
        assertEquals("0.00", ExportData.txToExportRow(tx(amountPaise = 0L)).amountRupees)
        assertEquals("-0.05", ExportData.txToExportRow(tx(amountPaise = 5L)).amountRupees)
        assertEquals("-1.05", ExportData.txToExportRow(tx(amountPaise = 105L)).amountRupees)
        assertEquals("-1000.00", ExportData.txToExportRow(tx(amountPaise = 100000L)).amountRupees)
    }

    @Test fun amountRupeesIncomePlusNegativeTakesMagnitude() {
        assertEquals("+1.05", ExportData.txToExportRow(tx(amountPaise = 105L, isIncome = true)).amountRupees)
        assertEquals("+0.05", ExportData.txToExportRow(tx(amountPaise = 5L, isIncome = true)).amountRupees)
        assertEquals("-1.05", ExportData.txToExportRow(tx(amountPaise = -105L)).amountRupees)
        assertEquals("0.00", ExportData.txToExportRow(tx(amountPaise = 0L, isIncome = true)).amountRupees)
        assertEquals("-92233720368547758.07", ExportData.txToExportRow(tx(amountPaise = Long.MIN_VALUE)).amountRupees)
        assertEquals("+92233720368547758.07", ExportData.txToExportRow(tx(amountPaise = Long.MIN_VALUE, isIncome = true)).amountRupees)
    }

    @Test fun typeTransferViaCategorySignedByIsIncome() {
        assertEquals(ExportTxType.TRANSFER, ExportData.txToExportRow(tx(category = "Transfer", isIncome = false)).type)
        assertEquals("-1.05", ExportData.txToExportRow(tx(category = "Transfer", isIncome = false)).amountRupees)
        assertEquals(ExportTxType.TRANSFER, ExportData.txToExportRow(tx(category = "Transfer", isIncome = true)).type)
        assertEquals("+1.05", ExportData.txToExportRow(tx(category = "Transfer", isIncome = true)).amountRupees)
        assertEquals(ExportTxType.TRANSFER, ExportData.txToExportRow(tx(category = " Transfer ", isIncome = true)).type)
        assertEquals(ExportTxType.INCOME, ExportData.txToExportRow(tx(category = "Food", isIncome = true)).type)
    }

    @Test fun typeTransferViaPaymentMethod() {
        val outRow = ExportData.txToExportRow(tx(category = "Other", paymentMethod = "TRANSFER", isIncome = false))
        assertEquals(ExportTxType.TRANSFER, outRow.type)
        assertEquals("-1.05", outRow.amountRupees)
        val inRow = ExportData.txToExportRow(tx(category = "Other", paymentMethod = "TRANSFER", isIncome = true))
        assertEquals(ExportTxType.TRANSFER, inRow.type)
        assertEquals("+1.05", inRow.amountRupees)
        assertEquals(ExportTxType.EXPENSE, ExportData.txToExportRow(tx(category = "Food", paymentMethod = "UPI")).type)
    }

    @Test fun filterThisMonthBoundaries() {
        val txs = listOf(
            tx(timestampMs = nov30End), tx(timestampMs = dec1), tx(timestampMs = now),
            tx(timestampMs = dec31End), tx(timestampMs = jan1_2027),
        )
        assertEquals(listOf(dec1, now, dec31End), ExportData.filterExportRange(txs, ExportRange.THIS_MONTH, now).map { it.timestampMs })
    }

    @Test fun filterLast3MonthsBoundaries() {
        val txs = listOf(
            tx(timestampMs = sep30End), tx(timestampMs = oct1), tx(timestampMs = nov30End),
            tx(timestampMs = now), tx(timestampMs = jan1_2027),
        )
        assertEquals(listOf(oct1, nov30End, now), ExportData.filterExportRange(txs, ExportRange.LAST_3_MONTHS, now).map { it.timestampMs })
    }

    @Test fun filterAllNoBoundsDeletedExcludedSortedAsc() {
        val a = tx(timestampMs = now)
        val b = tx(timestampMs = at(2020, 0, 1))
        val gone = tx(timestampMs = dec1, isDeleted = true)
        val kept = ExportData.filterExportRange(listOf(a, gone, b), ExportRange.ALL, now)
        assertEquals(listOf(b.id, a.id), kept.map { it.id })
    }

    @Test fun filterDeletedExcludedEveryRange() {
        val txs = listOf(tx(isDeleted = true), tx())
        for (range in ExportRange.values()) {
            assertEquals(1, ExportData.filterExportRange(txs, range, now).size)
        }
    }

    @Test fun buildExportCsvHeaderPlusRowsRowCount() {
        val (csv, rowCount) = ExportData.buildExportCsv(listOf(tx(), tx(merchant = "Cafe")), ExportRange.ALL, now)
        val lines = csv.split("\n")
        assertEquals(
            "id,date,merchant,category,type,amount_inr,bank_name,account_mask,note,deleted,payment_method,upi_ref,needs_review,balance_paise,sender,currency",
            lines[0],
        )
        assertEquals(3, lines.size)
        assertEquals(2, rowCount)
    }

    @Test fun buildExportCsvRoundTripsThroughCsvImporter() {
        val (csv, _) = ExportData.buildExportCsv(
            listOf(tx(merchant = "Corner Shop", amountPaise = 105L, paymentMethod = "UPI", upiRef = "123456789012")),
            ExportRange.ALL, now,
        )
        val result = CsvImport.parseTransactionsCsv(csv)
        assertEquals(emptyList<CsvParseError>(), result.errors)
        assertEquals(1, result.rows.size)
        assertEquals("Corner Shop", result.rows[0].merchant)
        assertEquals(105L, result.rows[0].amountPaise)
        assertEquals(false, result.rows[0].isIncome)
        assertEquals("UPI", result.rows[0].paymentMethod)
        assertEquals("123456789012", result.rows[0].upiRef)
    }

    @Test fun buildExportCsvTransferDirectionRoundTrips() {
        val incoming = tx(category = "Other", paymentMethod = "TRANSFER", isIncome = true, merchant = "Incoming Transfer")
        val outgoing = tx(category = "Other", paymentMethod = "TRANSFER", isIncome = false, merchant = "Outgoing Transfer")
        val (csv, _) = ExportData.buildExportCsv(listOf(incoming, outgoing), ExportRange.ALL, now)
        assertTrue(csv.contains("transfer,+1.05"))
        assertTrue(csv.contains("transfer,-1.05"))
        val result = CsvImport.parseTransactionsCsv(csv)
        assertEquals(emptyList<CsvParseError>(), result.errors)
        assertEquals(2, result.rows.size)
        assertEquals(true, result.rows[0].isIncome)
        assertEquals(false, result.rows[1].isIncome)
        val reCsv = ExportData.buildExportCsv(
            result.rows.mapIndexed { i, r ->
                ExportTxLike((i + 1).toLong(), r.amountPaise, r.merchant, r.category, r.isIncome ?: false, dec1, paymentMethod = r.paymentMethod, upiRef = r.upiRef)
            },
            ExportRange.ALL, now,
        ).csv
        assertTrue(reCsv.contains("transfer,+1.05"))
        assertTrue(reCsv.contains("transfer,-1.05"))
    }

    @Test fun buildExportCsvRfc4180Quoting() {
        val tricky = tx(merchant = "ACME, Inc. \"Best\"\nSecond line", note = "a,b")
        val (csv, rowCount) = ExportData.buildExportCsv(listOf(tricky, tx(merchant = "Plain")), ExportRange.ALL, now)
        assertEquals(2, rowCount)
        assertTrue(csv.contains("\"ACME, Inc. \"\"Best\"\"\nSecond line\""))
        assertTrue(csv.contains("\"a,b\""))
        assertTrue(csv.contains(",Plain,"))
    }

    @Test fun buildExportCsvFormulaGuardTextCells() {
        val evil = tx(
            merchant = "=2+5", category = "+Food", bankName = "@Bank", accountMask = "=1+1",
            note = "-note", paymentMethod = "=UPI", upiRef = "@ref", amountPaise = 105L, isIncome = false,
        )
        val (csv, _) = ExportData.buildExportCsv(listOf(evil), ExportRange.ALL, now)
        val cells = csv.split("\n")[1].split(",")
        assertEquals("'=2+5", cells[2])
        assertEquals("'+Food", cells[3])
        assertEquals("'@Bank", cells[6])
        assertEquals("'=1+1", cells[7])
        assertEquals("'-note", cells[8])
        assertEquals("'=UPI", cells[10])
        assertEquals("'@ref", cells[11])
        assertEquals("-1.05", cells[5])
    }

    @Test fun buildExportCsvFormulaGuardLeadingSpaceAndTab() {
        val spaced = tx(merchant = "  =2+5")
        val tabbed = tx(merchant = "\t=2+5")
        val (csv, _) = ExportData.buildExportCsv(listOf(spaced, tabbed), ExportRange.ALL, now)
        val lines = csv.split("\n")
        assertEquals("'  =2+5", lines[1].split(",")[2])
        assertEquals("'\t=2+5", lines[2].split(",")[2])
    }

    @Test fun buildExportCsvFormulaGuardBeforeQuoting() {
        val (csv, _) = ExportData.buildExportCsv(listOf(tx(merchant = "=a,b")), ExportRange.ALL, now)
        assertTrue(csv.contains("\"'=a,b\""))
    }

    @Test fun buildExportCsvIncomeAmountKeepsLeadingPlus() {
        val (csv, _) = ExportData.buildExportCsv(
            listOf(tx(isIncome = true, amountPaise = 105L, merchant = "Salary")), ExportRange.ALL, now,
        )
        val cells = csv.split("\n")[1].split(",")
        assertEquals("+1.05", cells[5])
        assertEquals("Salary", cells[2])
    }

    @Test fun buildExportJsonFormulaTextNotPrefixed() {
        val (json, _) = ExportData.buildExportJson(listOf(tx(merchant = "=2+5", note = "@x")), ExportRange.ALL, now)
        assertTrue(json.contains("\"merchant\": \"=2+5\""))
        assertTrue(json.contains("\"note\": \"@x\""))
    }

    @Test fun buildExportCsvDeletedNeverExported() {
        val (csv, rowCount) = ExportData.buildExportCsv(
            listOf(tx(merchant = "Kept"), tx(merchant = "Gone", isDeleted = true)), ExportRange.ALL, now,
        )
        assertEquals(1, rowCount)
        assertTrue(csv.contains("Kept"))
        assertFalse(csv.contains("Gone"))
    }

    @Test fun buildExportCsvEmptyHeaderOnly() {
        val (csv, rowCount) = ExportData.buildExportCsv(emptyList(), ExportRange.ALL, now)
        assertEquals(
            "id,date,merchant,category,type,amount_inr,bank_name,account_mask,note,deleted,payment_method,upi_ref,needs_review,balance_paise,sender,currency",
            csv,
        )
        assertEquals(0, rowCount)
    }

    @Test fun buildExportCsvRangeFilterApplied() {
        val (csv, rowCount) = ExportData.buildExportCsv(
            listOf(tx(timestampMs = nov30End), tx(timestampMs = dec1)), ExportRange.THIS_MONTH, now,
        )
        assertEquals(1, rowCount)
        assertTrue(csv.isNotEmpty())
    }

    @Test fun buildExportJsonParsesBackRangeExportedAtRowCount() {
        val txs = listOf(tx(amountPaise = 250L, isIncome = true), tx(merchant = "Later", timestampMs = now))
        val (json, rowCount) = ExportData.buildExportJson(txs, ExportRange.LAST_3_MONTHS, now)
        assertTrue(json.contains("\"range\": \"last-3-months\""))
        assertTrue(json.contains("\"exportedAtMs\": $now"))
        assertEquals(2, rowCount)
        assertTrue(json.contains("\"amountRupees\": \"+2.50\""))
        assertTrue(json.contains("\"type\": \"income\""))
        // Stable key order: exportedAtMs, range, transactions.
        assertTrue(json.indexOf("\"exportedAtMs\"") < json.indexOf("\"range\""))
        assertTrue(json.indexOf("\"range\"") < json.indexOf("\"transactions\""))
        assertTrue(json.startsWith("{\n  \"exportedAtMs\": "))
    }

    @Test fun buildExportJsonPreservesPaymentMethodAndUpiRef() {
        val (json, _) = ExportData.buildExportJson(
            listOf(tx(paymentMethod = "UPI", upiRef = "123456789012"), tx()), ExportRange.ALL, now,
        )
        assertTrue(json.contains("\"paymentMethod\": \"UPI\""))
        assertTrue(json.contains("\"upiRef\": \"123456789012\""))
        assertTrue(json.contains("\"paymentMethod\": \"\""))
        assertTrue(json.contains("\"upiRef\": \"\""))
    }

    @Test fun buildExportJsonDeletedExcludedEmptyTransactions() {
        val (json, rowCount) = ExportData.buildExportJson(listOf(tx(isDeleted = true)), ExportRange.ALL, now)
        assertEquals(0, rowCount)
        assertTrue(json.contains("\"transactions\": []"))
    }

    @Test fun buildExportCsvAndJsonIncludeAuditFieldsAndCurrency() {
        val enriched = tx(merchant = "Chai").copy(
            needsReview = true,
            balancePaise = 425000L,
            sender = "AX-HDFCBK-S",
            currency = "USD",
        )
        val (csv, rowCount) = ExportData.buildExportCsv(listOf(enriched), ExportRange.ALL, now)
        assertEquals(1, rowCount)
        val cells = csv.split("\n")[1].split(",")
        assertEquals("yes", cells[12])
        assertEquals("425000", cells[13])
        assertEquals("AX-HDFCBK-S", cells[14])
        assertEquals("USD", cells[15])

        val (json, jsonCount) = ExportData.buildExportJson(listOf(enriched), ExportRange.ALL, now)
        assertEquals(1, jsonCount)
        assertTrue(json.contains("\"needsReview\": true"))
        assertTrue(json.contains("\"balancePaise\": 425000"))
        assertTrue(json.contains("\"sender\": \"AX-HDFCBK-S\""))
        assertTrue(json.contains("\"currency\": \"USD\""))
    }
}

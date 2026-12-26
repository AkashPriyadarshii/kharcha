package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StatementTableTest {

    @Test fun parseCsvTextEmptyAndTrailingNewline() {
        assertEquals(emptyList<List<String>>(), StatementTable.parseCsvText(""))
        assertEquals(listOf(listOf("a", "b")), StatementTable.parseCsvText("a,b\n"))
        assertEquals(listOf(listOf("a", "b")), StatementTable.parseCsvText("a,b"))
    }

    @Test fun parseCsvTextRowBreaks() {
        assertEquals(
            listOf(listOf("a", "b"), listOf("c", "d"), listOf("e", "f"), listOf("g", "h")),
            StatementTable.parseCsvText("a,b\r\nc,d\ne,f\rg,h"),
        )
    }

    @Test fun parseCsvTextQuotedCommasAndNewlines() {
        assertEquals(
            listOf(listOf("d", "Tea, coffee\nand cake", "x")),
            StatementTable.parseCsvText("d,\"Tea, coffee\nand cake\",x"),
        )
    }

    @Test fun parseCsvTextDoubledQuotes() {
        assertEquals(listOf(listOf("say \"hi\"", "2")), StatementTable.parseCsvText("\"say \"\"hi\"\"\",2"))
    }

    @Test fun parseCsvTextBareQuotesLiteralQuotedEmptyTrailingComma() {
        assertEquals(listOf(listOf("a\"b", "c")), StatementTable.parseCsvText("a\"b,c"))
        assertEquals(listOf(listOf("", "x", "")), StatementTable.parseCsvText("\"\",x,"))
    }

    @Test fun parseCsvTextUnterminatedQuoteAbsorbsRest() {
        assertEquals(listOf(listOf("open\nended")), StatementTable.parseCsvText("\"open\nended"))
    }

    @Test fun parseCsvTextTruncatesAt20000Rows() {
        val text = (0 until 20001).joinToString("\n") { "r$it" }
        val rows = StatementTable.parseCsvText(text)
        assertEquals(20000, rows.size)
        assertEquals(listOf("r19999"), rows[19999])
    }

    @Test fun mapStatementHeadersStandard() {
        assertEquals(
            StatementHeaderMapping(0, 1, 2, 3, 4, null),
            StatementTable.mapStatementHeaders(listOf("Date", "Description", "Debit", "Credit", "Balance")),
        )
    }

    @Test fun mapStatementHeadersSynonyms() {
        assertEquals(
            StatementHeaderMapping(0, 1, 2, 3, 4, null),
            StatementTable.mapStatementHeaders(listOf("Value Date", "Narration", "Withdrawal", "Deposit", "Closing Balance")),
        )
    }

    @Test fun mapStatementHeadersNormalizationAndDebitCreditAmount() {
        assertEquals(
            StatementHeaderMapping(0, 1, 2, 3, 4, null),
            StatementTable.mapStatementHeaders(listOf(" Txn. Date ", "PARTICULARS", "Debit Amount", "Credit Amount", "Available Balance")),
        )
    }

    @Test fun mapStatementHeadersAmountOnlyAndSuppressedWhenDebitExists() {
        assertEquals(
            StatementHeaderMapping(0, 1, null, null, null, 2),
            StatementTable.mapStatementHeaders(listOf("Date", "Details", "Amount")),
        )
        val withDebit = StatementTable.mapStatementHeaders(listOf("Date", "Description", "Amount", "Dr"))
        assertNull(withDebit?.signedAmountCol)
        assertEquals(3, withDebit?.debitCol)
    }

    @Test fun mapStatementHeadersFirstMatchWins() {
        val m = StatementTable.mapStatementHeaders(listOf("Date", "Value Date", "Description", "Narration", "Credit"))
        assertEquals(0, m?.dateCol)
        assertEquals(2, m?.descriptionCol)
    }

    @Test fun mapStatementHeadersMissingRolesReturnsNull() {
        assertNull(StatementTable.mapStatementHeaders(listOf("Description", "Debit")))
        assertNull(StatementTable.mapStatementHeaders(listOf("Date", "Debit")))
        assertNull(StatementTable.mapStatementHeaders(listOf("Date", "Description", "Balance")))
        assertNull(StatementTable.mapStatementHeaders(listOf("01/02/2026", "Shop", "500.00")))
        assertNull(StatementTable.mapStatementHeaders(emptyList()))
    }

    @Test fun parseStatementCsvDebitCreditSigned() {
        val text = listOf(
            "Date,Description,Debit,Credit,Balance",
            "01/02/2026,Salary,,\"2,50,000.00\",\"2,50,000.00\"",
            "02/02/2026,Groceries,\"1,234.50\",,249765.50",
            "03/02/2026,Adjustment,100.00,40.00,249705.50",
        ).joinToString("\r\n")
        val r = StatementTable.parseStatementCsv(text)
        assertEquals(3, r.totalDataRows)
        assertEquals(emptyList<StatementRejectedRow>(), r.rejected)
        assertEquals(
            StatementRow(0, "01/02/2026", "Salary", null, 25000000L, 25000000L, 25000000L),
            r.rows[0],
        )
        assertEquals(123450L, r.rows[1].debitPaise)
        assertNull(r.rows[1].creditPaise)
        assertEquals(-123450L, r.rows[1].signedPaise)
        assertEquals(4000L - 10000L, r.rows[2].signedPaise)
    }

    @Test fun parseStatementCsvRupeeSignRsPrefixIndianGrouping() {
        val text = "Date,Description,Debit,Credit\n01/02/2026,A,\"₹1,23,456.00\",\n02/02/2026,B,,\"Rs. 500.00\""
        val r = StatementTable.parseStatementCsv(text)
        assertEquals(12345600L, r.rows[0].debitPaise)
        assertEquals(-12345600L, r.rows[0].signedPaise)
        assertEquals(50000L, r.rows[1].creditPaise)
    }

    @Test fun parseStatementCsvCrDrSuffixesSignedColumn() {
        val text = listOf(
            "Date,Narration,Amount,Balance",
            "01/02/2026,In,500.00 Cr,\"10,000.00 Cr\"",
            "02/02/2026,Out,250.00 Dr,\"9,750.00\"",
            "03/02/2026,Plain,-750.50,8999.50",
            "04/02/2026,Paren,\"(1,000.00)\",7999.50",
        ).joinToString("\n")
        val r = StatementTable.parseStatementCsv(text)
        assertEquals(emptyList<StatementRejectedRow>(), r.rejected)
        assertEquals(50000L, r.rows[0].signedPaise)
        assertNull(r.rows[0].creditPaise)
        assertNull(r.rows[0].debitPaise)
        assertEquals(1000000L, r.rows[0].balancePaise)
        assertEquals(-25000L, r.rows[1].signedPaise)
        assertEquals(-75050L, r.rows[2].signedPaise)
        assertEquals(-100000L, r.rows[3].signedPaise)
    }

    @Test fun parseStatementCsvParenInDebitIsMagnitudeDrSuffixAgrees() {
        val text = "Date,Description,Debit\n01/02/2026,A,\"(1,000.00)\"\n02/02/2026,B,250.00 Dr"
        val r = StatementTable.parseStatementCsv(text)
        assertEquals(100000L, r.rows[0].debitPaise)
        assertEquals(25000L, r.rows[1].debitPaise)
    }

    @Test fun parseStatementCsvMoreThan2DecimalsRoundHalfUpThird() {
        val text = "Date,Description,Amount\n01/02/2026,A,1.005\n02/02/2026,B,1.004\n03/02/2026,C,2.345"
        val r = StatementTable.parseStatementCsv(text)
        assertEquals(listOf(101L, 100L, 235L), r.rows.map { it.signedPaise })
    }

    @Test fun parseStatementCsvQuotedDescriptionSurvives() {
        val text = "Date,Description,Debit\n01/02/2026,\"Tea, coffee\nsecond line\",10.00"
        val r = StatementTable.parseStatementCsv(text)
        assertEquals("Tea, coffee\nsecond line", r.rows[0].description)
        assertEquals(1000L, r.rows[0].debitPaise)
    }

    @Test fun parseStatementCsvBadRowsRejectedWithReasons() {
        val text = listOf(
            "Date,Description,Debit,Credit",
            "01/02/2026,Ok,10.00,",
            ",No date,10.00,",
            "03/02/2026,,10.00,",
            "04/02/2026,Bad amount,abc,",
            "05/02/2026,No amount,,",
            "06/02/2026,Huge,99999999999999999,",
            "07/02/2026,Still counted,20.00,",
        ).joinToString("\n")
        val r = StatementTable.parseStatementCsv(text)
        assertEquals(7, r.totalDataRows)
        assertEquals(listOf(0, 6), r.rows.map { it.rowIndex })
        assertEquals(
            listOf(
                StatementRejectedRow(1, "bad-date"), StatementRejectedRow(2, "no-description"),
                StatementRejectedRow(3, "bad-amount"), StatementRejectedRow(4, "bad-amount"),
                StatementRejectedRow(5, "bad-amount"),
            ),
            r.rejected,
        )
    }

    @Test fun parseStatementCsvEmptyLinesSkippedSilently() {
        val text = "Date,Description,Debit\n01/02/2026,A,10.00\n\n,,,\n02/02/2026,B,20.00\n"
        val r = StatementTable.parseStatementCsv(text)
        assertEquals(2, r.totalDataRows)
        assertEquals(listOf(0, 1), r.rows.map { it.rowIndex })
        assertEquals(emptyList<StatementRejectedRow>(), r.rejected)
    }

    @Test fun parseStatementCsvShortRowsMissingCellsEmpty() {
        val text = "Date,Description,Debit,Credit\n01/02/2026,Only two cells\n02/02/2026"
        val r = StatementTable.parseStatementCsv(text)
        assertEquals(2, r.totalDataRows)
        assertEquals(
            listOf(StatementRejectedRow(0, "bad-amount"), StatementRejectedRow(1, "no-description")),
            r.rejected,
        )
    }

    @Test fun parseStatementCsvUnparseableBalanceAndContradictorySuffixReject() {
        val text = "Date,Description,Debit,Balance\n01/02/2026,A,10.00,oops\n02/02/2026,B,10.00 Cr,100.00"
        val r = StatementTable.parseStatementCsv(text)
        assertEquals(emptyList<StatementRow>(), r.rows)
        assertEquals(
            listOf(StatementRejectedRow(0, "bad-amount"), StatementRejectedRow(1, "bad-amount")),
            r.rejected,
        )
    }

    @Test fun parseStatementCsvTruncatedOnlyWhenCapDropsRows() {
        fun row(i: Int) = "01/02/2026,Shop $i,10.00"
        val exact = (listOf("Date,Description,Debit") + (0 until 19999).map { row(it) }).joinToString("\n") + "\n"
        val exactResult = StatementTable.parseStatementCsv(exact)
        assertEquals(19999, exactResult.totalDataRows)
        assertEquals(false, exactResult.truncated)
        val over = (listOf("Date,Description,Debit") + (0 until 20000).map { row(it) }).joinToString("\n")
        val overResult = StatementTable.parseStatementCsv(over)
        assertEquals(19999, overResult.totalDataRows)
        assertTrue(overResult.truncated)
    }

    @Test fun parseStatementCsvNoHeaderAndEmptyHeaderOnly() {
        assertEquals(
            ParseStatementResult(emptyList(), emptyList(), null, 0, false),
            StatementTable.parseStatementCsv("01/02/2026,Shop,500.00"),
        )
        assertEquals(
            ParseStatementResult(emptyList(), emptyList(), null, 0, false),
            StatementTable.parseStatementCsv(""),
        )
        val headerOnly = StatementTable.parseStatementCsv("Date,Description,Amount\n")
        assertEquals(0, headerOnly.totalDataRows)
        assertEquals(emptyList<StatementRow>(), headerOnly.rows)
        assertEquals(emptyList<StatementRejectedRow>(), headerOnly.rejected)
        assertEquals(2, headerOnly.header?.signedAmountCol)
    }
}

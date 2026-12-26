package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class CsvImportTest {
    @Test fun exportedFormat() {
        val csv = listOf(
            "id,date,merchant,category,type,amount_inr,payment_method,upi_ref,note",
            "tx1,2026-12-01T10:00:00.000Z,\"Swiggy, Inc.\",Food,debit,249.50,UPI,123,\"Lunch \"\"special\"\"\"",
            "tx2,2026-12-02T12:30:00.000Z,Employer,Income,income,50000.00,Bank,,Salary",
        ).joinToString("\n")
        val (rows, errors) = CsvImport.parseTransactionsCsv(csv)
        assertEquals(0, errors.size); assertEquals(2, rows.size)
        assertEquals("Swiggy, Inc.", rows[0].merchant); assertEquals("Food", rows[0].category)
        assertEquals(24950L, rows[0].amountPaise); assertEquals(false, rows[0].isIncome)
        assertEquals("Lunch \"special\"", rows[0].note)
        assertEquals(Instant.parse("2026-12-01T10:00:00.000Z").toEpochMilli(), rows[0].timestampMs)
        assertEquals("UPI", rows[0].paymentMethod); assertEquals("123", rows[0].upiRef)
        assertEquals("Employer", rows[1].merchant); assertEquals(5000000L, rows[1].amountPaise); assertEquals(true, rows[1].isIncome)
    }

    @Test fun paiseHeaderCrlf() {
        val (rows, errors) = CsvImport.parseTransactionsCsv("merchant,category,amount_paise\r\nChai Point,Food,3500\r\nUber,,18900\r\n")
        assertEquals(0, errors.size); assertEquals(2, rows.size)
        assertEquals(3500L, rows[0].amountPaise); assertEquals("Other", rows[1].category); assertEquals(18900L, rows[1].amountPaise)
    }

    @Test fun rowErrors() {
        val csv = listOf("merchant,category,amount_inr", ",Food,100", "Zomato,Food,0", "Zepto,Groceries,abc", "Valid Shop,Shopping,120.00").joinToString("\n")
        val (rows, errors) = CsvImport.parseTransactionsCsv(csv)
        assertEquals(1, rows.size); assertEquals("Valid Shop", rows[0].merchant); assertEquals(12000L, rows[0].amountPaise)
        assertEquals(3, errors.size); assertEquals(2, errors[0].line); assertEquals(3, errors[1].line); assertEquals(4, errors[2].line)
    }

    @Test fun blank() {
        val (rows, errors) = CsvImport.parseTransactionsCsv("   \n  ")
        assertEquals(emptyList<Any>(), rows); assertEquals(emptyList<Any>(), errors)
    }

    @Test fun datesNegativeFormula() {
        val csv = listOf(
            "date,merchant,category,type,amount_inr,payment_method,upi_ref,note",
            "25/12/2026,'=Swiggy,Food,credit,-249.50,UPI,998877665544,'+cmd",
            "2026-12-05,Bookstore,Shopping,,-150,CARD,,",
            "31/02/2026,InvalidDate,Other,,100,,,",
        ).joinToString("\n")
        val (rows, errors) = CsvImport.parseTransactionsCsv(csv)
        assertEquals(0, errors.size); assertEquals(3, rows.size)
        assertEquals(localMs(2026, 12, 25), rows[0].timestampMs)
        assertEquals("=Swiggy", rows[0].merchant); assertEquals("+cmd", rows[0].note)
        assertEquals(24950L, rows[0].amountPaise); assertEquals(false, rows[0].isIncome)
        assertEquals("UPI", rows[0].paymentMethod); assertEquals("998877665544", rows[0].upiRef)
        assertEquals(localMs(2026, 12, 5), rows[1].timestampMs); assertEquals(15000L, rows[1].amountPaise); assertEquals(false, rows[1].isIncome)
        assertNull(rows[2].timestampMs)
    }

    @Test fun unclosedAndCap() {
        val (rows, errors) = CsvImport.parseTransactionsCsv("merchant,amount_inr\n\"Swiggy,100\n")
        assertEquals(0, rows.size); assertTrue(errors.isNotEmpty()); assertTrue(errors[0].message.contains("nclosed", ignoreCase = true))
        val oversized = "merchant,amount_inr\n" + "a".repeat(CsvImport.MAX_CSV_CHARS + 10)
        val cap = CsvImport.parseTransactionsCsv(oversized)
        assertEquals(0, cap.rows.size); assertEquals(1, cap.errors.size)
        assertTrue(cap.errors[0].message.contains("size", true) || cap.errors[0].message.contains("limit", true) || cap.errors[0].message.contains("exceed", true))
    }

    @Test fun multilineLineNumbers() {
        val csv = listOf("merchant,category,amount_inr", "\"Multi", "Line Merchant\",Food,100", "BadRow,Food,notanumber", ",Food,100").joinToString("\n")
        val (rows, errors) = CsvImport.parseTransactionsCsv(csv)
        assertEquals(1, rows.size); assertEquals("Multi\nLine Merchant", rows[0].merchant)
        assertEquals(listOf(4, 5), errors.map { it.line })
        val report = CsvImport.formatCsvErrorReport(errors, csv)
        assertTrue(report.contains("Line 4: Invalid amount \"notanumber\"."))
        assertTrue(report.contains("Source: BadRow,Food,notanumber"))
        assertTrue(report.contains("Line 5: Missing merchant.")); assertTrue(report.contains("Source: ,Food,100"))
        // invalid multiline reports starting line
        val csv2 = listOf("merchant,category,amount_inr", "\"Good", "One\",Food,100", "\"Bad", "Two\",Food,xyz").joinToString("\n")
        val r2 = CsvImport.parseTransactionsCsv(csv2)
        assertEquals(1, r2.rows.size); assertEquals(1, r2.errors.size); assertEquals(4, r2.errors[0].line)
        assertTrue(CsvImport.formatCsvErrorReport(r2.errors, csv2).contains("Source: \"Bad"))
        // CRLF / CR inside quotes
        val crlf = "merchant,category,amount_inr\r\n\"Multi\r\nLine Merchant\",Food,100\r\nBadRow,Food,notanumber\r\n"
        assertEquals(listOf(4), CsvImport.parseTransactionsCsv(crlf).errors.map { it.line })
        val cr = "merchant,category,amount_inr\n\"Multi\rLine Merchant\",Food,100\nBadRow,Food,notanumber\n"
        assertEquals(listOf(4), CsvImport.parseTransactionsCsv(cr).errors.map { it.line })
    }

    @Test fun errorReport() {
        assertEquals("0 errors", CsvImport.formatCsvErrorReport(emptyList(), "merchant,amount_inr\nShop,100"))
        val errors = listOf(CsvParseError(2, "Missing merchant."), CsvParseError(4, "Invalid amount \"abc\"."))
        val source = listOf("merchant,amount_inr", ",100", "Valid,50", "X,abc").joinToString("\n")
        val report = CsvImport.formatCsvErrorReport(errors, source)
        assertTrue(report.contains("2 errors")); assertTrue(report.contains("Line 2: Missing merchant."))
        assertTrue(report.contains("Line 4: Invalid amount \"abc\".")); assertTrue(report.contains("Source: ,100")); assertTrue(report.contains("Source: X,abc"))
    }

    private fun localMs(y: Int, m: Int, d: Int): Long =
        java.time.LocalDate.of(y, m, d).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
}

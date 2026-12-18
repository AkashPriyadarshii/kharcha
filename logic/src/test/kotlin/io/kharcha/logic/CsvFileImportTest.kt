package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CsvFileImportTest {
    @Test fun fileNameLabel() {
        assertEquals("statement.csv", CsvFileImport.csvFileNameLabel("statement.csv"))
        assertEquals("statement.csv", CsvFileImport.csvFileNameLabel("  statement.csv  "))
        assertEquals("no-extension", CsvFileImport.csvFileNameLabel("no-extension"))
        assertEquals("statement.csv", CsvFileImport.csvFileNameLabel("/storage/emulated/0/Download/statement.csv"))
        assertEquals("march.csv", CsvFileImport.csvFileNameLabel("C:\\Users\\PC\\Downloads\\march.csv"))
        assertEquals("file.csv", CsvFileImport.csvFileNameLabel("folder\\sub/file.csv"))
        assertEquals("Selected CSV", CsvFileImport.csvFileNameLabel(null))
        assertEquals("Selected CSV", CsvFileImport.csvFileNameLabel(""))
        assertEquals("Selected CSV", CsvFileImport.csvFileNameLabel("   "))
        assertEquals("Selected CSV", CsvFileImport.csvFileNameLabel("/"))
        assertEquals("Selected CSV", CsvFileImport.csvFileNameLabel("folder/"))
    }

    @Test fun splitLines() {
        assertEquals(listOf("a", "b", "c"), CsvFileImport.splitCsvPhysicalLines("a\nb\nc"))
        assertEquals(listOf("a", "b", ""), CsvFileImport.splitCsvPhysicalLines("a\r\nb\r\n"))
        assertEquals(listOf("a", "b", "c"), CsvFileImport.splitCsvPhysicalLines("a\rb\rc"))
        assertEquals(listOf("a", "b", "c", "d"), CsvFileImport.splitCsvPhysicalLines("a\r\nb\nc\rd"))
        assertEquals(listOf(""), CsvFileImport.splitCsvPhysicalLines(""))
    }

    @Test fun rejectedRowFix() {
        assertEquals("merchant,category,amount_inr\nFixed Shop,Food,100\nValid,Food,50",
            CsvFileImport.rejectedRowFixText("merchant,category,amount_inr\n,Food,100\nValid,Food,50", 2, "Fixed Shop,Food,100"))
        val crlf = CsvFileImport.rejectedRowFixText("merchant,category,amount_inr\r\nBad,Food,xyz\r\nValid,Food,50\r\n", 2, "Fixed,Food,10")
        assertEquals("merchant,category,amount_inr\r\nFixed,Food,10\r\nValid,Food,50\r\n", crlf)
        assertFalse(crlf.replace("\r\n", "").contains("\n"))
        assertEquals("merchant,amount_inr\rFixed,10\rValid,50",
            CsvFileImport.rejectedRowFixText("merchant,amount_inr\rBad,xyz\rValid,50", 2, "Fixed,10"))
        assertEquals("merchant,category,amount_inr\nValid,Food,50",
            CsvFileImport.rejectedRowFixText("bad,header,row\nValid,Food,50", 1, "merchant,category,amount_inr"))
        assertEquals("bad,header,row\nOther,Food,60",
            CsvFileImport.rejectedRowFixText("bad,header,row\nValid,Food,50", 2, "Other,Food,60"))
        assertEquals("merchant,amount_inr\nFixed,10\n", CsvFileImport.rejectedRowFixText("merchant,amount_inr\nBad,xyz\n", 2, "Fixed,10"))
        val src = "merchant,amount_inr\nValid,50"
        assertEquals(src, CsvFileImport.rejectedRowFixText(src, 99, "Nope,1"))
        assertEquals(src, CsvFileImport.rejectedRowFixText(src, 0, "Nope,1"))
        assertEquals(src, CsvFileImport.rejectedRowFixText(src, -1, "Nope,1"))
        assertEquals("merchant,amount_inr", CsvFileImport.rejectedRowFixText("", 1, "merchant,amount_inr"))
        assertEquals("", CsvFileImport.rejectedRowFixText("", 2, "merchant,amount_inr"))
        assertEquals("merchant,category,amount_inr\n\"Shop, Inc.\",Food,\"10\"",
            CsvFileImport.rejectedRowFixText("merchant,category,amount_inr\nBad,Food,xyz", 2, "\"Shop, Inc.\",Food,\"10\""))
        assertEquals("merchant,amount_inr\n\nValid,50",
            CsvFileImport.rejectedRowFixText("merchant,amount_inr\nBad,xyz\nValid,50", 2, ""))
    }

    @Test fun applyRowFix() {
        val source = "merchant,category,amount_inr\nBad Shop,Food,xyz\nValid,Food,50"
        val (fixed, result) = CsvFileImport.applyRowFixAndReparse(source, 2, "Bad Shop,Food,100")
        assertEquals("merchant,category,amount_inr\nBad Shop,Food,100\nValid,Food,50", fixed)
        assertEquals(emptyList<CsvParseError>(), result.errors); assertEquals(2, result.rows.size)
        assertEquals("Bad Shop", result.rows[0].merchant); assertEquals(10000L, result.rows[0].amountPaise)
        assertEquals("Valid", result.rows[1].merchant); assertEquals(5000L, result.rows[1].amountPaise)
        val stillBad = CsvFileImport.applyRowFixAndReparse(source, 2, "Bad Shop,Food,abc").result
        assertEquals(listOf(CsvParseError(2, "Invalid amount \"abc\".")), stillBad.errors); assertEquals(1, stillBad.rows.size)
        val multi = "merchant,category,amount_inr,note\n\"Bad\nShop\",Food,xyz,hello\nValid,Food,50,ok"
        val m = CsvFileImport.applyRowFixAndReparse(multi, 2, "Fixed Shop,Food,100,ok")
        assertEquals("Fixed Shop,Food,100,ok", CsvFileImport.splitCsvPhysicalLines(m.fixed)[1])
        assertEquals("Shop\",Food,xyz,hello", CsvFileImport.splitCsvPhysicalLines(m.fixed)[2])
        assertEquals(emptyList<Any>(), m.result.rows)
        assertEquals(listOf(CsvParseError(3, "Unclosed quoted field in CSV.")), m.result.errors)
        val oor = CsvFileImport.applyRowFixAndReparse(source, 99, "Nope,Food,1")
        assertEquals(source, oor.fixed)
        assertEquals(listOf(CsvParseError(2, "Invalid amount \"xyz\".")), oor.result.errors); assertEquals(1, oor.result.rows.size)
    }

    @Test fun newlyValid() {
        val source = "merchant,category,amount_inr\nBad Shop,Food,xyz\nValid,Food,50"
        val before = CsvImport.parseTransactionsCsv(source)
        val newly1 = CsvFileImport.newlyValidRowsAfterFix(before, CsvFileImport.applyRowFixAndReparse(source, 2, "Bad Shop,Food,100").result)
        assertEquals(1, newly1.size); assertEquals("Bad Shop", newly1[0].merchant); assertEquals(10000L, newly1[0].amountPaise)
        assertEquals(emptyList<Any>(), CsvFileImport.newlyValidRowsAfterFix(before, CsvFileImport.applyRowFixAndReparse(source, 2, "Bad Shop,Food,abc").result))
        val dup = CsvFileImport.newlyValidRowsAfterFix(before, CsvFileImport.applyRowFixAndReparse(source, 2, "Valid,Food,50").result)
        assertEquals(1, dup.size); assertEquals("Valid", dup[0].merchant); assertEquals(5000L, dup[0].amountPaise)
        val src2 = "merchant,category,amount_inr\nValid,Food,50"
        assertEquals(emptyList<Any>(), CsvFileImport.newlyValidRowsAfterFix(CsvImport.parseTransactionsCsv(src2), CsvImport.parseTransactionsCsv(src2)))
    }
}

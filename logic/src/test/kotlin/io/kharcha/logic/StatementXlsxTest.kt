package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Port of `statementXlsx.test.mjs` (8 tests), plus characterization tests for
 * formats/dimension/escaping whose goldens were recorded from the same JS
 * oracle (SheetJS 0.20.2), and one classpath check for the Android StAX gap.
 * The .xlsx fixtures under `src/test/resources/statement-xlsx/` are the
 * workbooks the JS test builds at run time with SheetJS, written out with the
 * same code (fixtures are test data, not AGPL code).
 */
class StatementXlsxTest {

    private fun resourceBytes(name: String): ByteArray =
        javaClass.getResourceAsStream("/$name")!!.use { it.readBytes() }

    private fun success(result: XlsxToCsvResult): XlsxToCsvResult.Success {
        assertTrue("expected Success, got $result", result is XlsxToCsvResult.Success)
        return result as XlsxToCsvResult.Success
    }

    @Test fun xlsxRoundTripsThroughParseStatementCsvIdenticalToItsCsvTwin() {
        val csvTwin = listOf(
            "Date,Description,Debit,Credit,Balance",
            "01/02/2026,\"Tea, coffee, cake\",\"1,234.50\",,\"9,876.50\"",
            "02/02/2026,\"Say \"\"hi\"\" shop\",,\"2,50,000.00\",\"2,59,876.50\"",
            "03/02/2026,Numeric cell,250.5,,\"2,59,626.00\"",
        ).joinToString("\n")

        val buf = resourceBytes("statement-xlsx/roundtrip.xlsx")
        // JS accepts ArrayBuffer | Uint8Array; Kotlin has one byte type, so
        // both loop entries carry the same bytes.
        for (input in listOf(buf, buf.copyOf())) {
            val result = success(StatementXlsx.xlsxArrayBufferToCsvText(input))
            assertEquals("Statement", result.sheetName)
            // sheet_to_csv quoting surfaces here: comma fields arrive quoted.
            assertTrue(Regex("\"Tea, coffee, cake\"").containsMatchIn(result.csvText))
            assertTrue(Regex("\"1,234\\.50\"").containsMatchIn(result.csvText))
            assertEquals(
                StatementTable.parseStatementCsv(result.csvText),
                StatementTable.parseStatementCsv(csvTwin),
            )
        }

        val parsed = StatementTable.parseStatementCsv(success(StatementXlsx.xlsxArrayBufferToCsvText(buf)).csvText)
        assertEquals("Tea, coffee, cake", parsed.rows[0].description)
        assertEquals(123450L, parsed.rows[0].debitPaise)
        assertEquals(987650L, parsed.rows[0].balancePaise)
        assertEquals("Say \"hi\" shop", parsed.rows[1].description)
        assertEquals(25000000L, parsed.rows[1].creditPaise)
        assertEquals(listOf(-123450L, 25000000L, -25050L), parsed.rows.map { it.signedPaise })
    }

    @Test fun coverSheetFirstFirstMappableSheetIsChosenCoverSkipped() {
        val result = success(StatementXlsx.xlsxArrayBufferToCsvText(resourceBytes("statement-xlsx/cover-first.xlsx")))
        assertEquals("Statement", result.sheetName)
        val parsed = StatementTable.parseStatementCsv(result.csvText)
        assertNotEquals(null, parsed.header)
        assertEquals(listOf("Tea shop"), parsed.rows.map { it.description })
    }

    @Test fun blankFirstSheetSkippedStatementSheetChosen() {
        val result = success(StatementXlsx.xlsxArrayBufferToCsvText(resourceBytes("statement-xlsx/blank-first.xlsx")))
        assertEquals("Statement", result.sheetName)
        val parsed = StatementTable.parseStatementCsv(result.csvText)
        assertEquals(listOf("Tea shop"), parsed.rows.map { it.description })
    }

    @Test fun coverOnlyWorkbookNoSheetErrorNoMappableSheet() {
        assertEquals(
            XlsxToCsvResult.Failure(XlsxError.NO_SHEET),
            StatementXlsx.xlsxArrayBufferToCsvText(resourceBytes("statement-xlsx/cover-only.xlsx")),
        )
    }

    @Test fun multiSheetWorkbookConvertsTheFirstMappableSheetOnly() {
        val result = success(StatementXlsx.xlsxArrayBufferToCsvText(resourceBytes("statement-xlsx/multi-sheet.xlsx")))
        assertEquals("First", result.sheetName)
        val parsed = StatementTable.parseStatementCsv(result.csvText)
        assertEquals(listOf("From first"), parsed.rows.map { it.description })
        assertEquals(1000L, parsed.rows[0].debitPaise)
    }

    @Test fun numericExcelDatesFormattedMDYyNormalizeToYyyyMmDd() {
        // Numeric date cells (serial + m/d/yy format), as a US-locale Excel
        // export writes them. Without normalization the CSV carries "2/1/26"
        // (MDY), which the DMY statement parser swaps or rejects.
        val result = success(StatementXlsx.xlsxArrayBufferToCsvText(resourceBytes("statement-xlsx/numeric-dates.xlsx")))
        assertTrue(Regex("2026-02-01").containsMatchIn(result.csvText))
        assertTrue(Regex("2026-02-13").containsMatchIn(result.csvText))
        val parsed = StatementTable.parseStatementCsv(result.csvText)
        assertEquals(listOf("2026-02-01", "2026-02-13"), parsed.rows.map { it.dateRaw })
        assertEquals(listOf("Feb one", "Feb thirteen"), parsed.rows.map { it.description })
    }

    @Test fun emptyWorkbookNoSheetErrorNoThrow() {
        // A workbook whose only sheet has no rows (SheetJS cannot write a
        // zero-sheet workbook, so a blank sheet is the empty-workbook fixture).
        val blankSheet = resourceBytes("statement-xlsx/empty-sheet.xlsx")
        assertEquals(XlsxToCsvResult.Failure(XlsxError.NO_SHEET), StatementXlsx.xlsxArrayBufferToCsvText(blankSheet))
        assertEquals(XlsxToCsvResult.Failure(XlsxError.NO_SHEET), StatementXlsx.xlsxArrayBufferToCsvText(ByteArray(0)))
    }

    @Test fun garbageBytesUnreadableErrorNoThrow() {
        // Truncated ZIP signature: SheetJS throws where a real XLSX parse starts.
        val garbage = byteArrayOf(0x50, 0x4b, 0x03, 0x04, 0xff.toByte(), 0x00, 0x42, 0x13, 0x37)
        // assert.doesNotThrow: JUnit 4 has no explicit helper, and any thrown
        // exception fails the test just the same.
        val result = StatementXlsx.xlsxArrayBufferToCsvText(garbage)
        assertEquals(XlsxToCsvResult.Failure(XlsxError.UNREADABLE), result)
    }

    @Test fun numberFormatsMatchOracle() {
        // Golden CSV recorded from the JS oracle (SheetJS 0.20.2) reading
        // number-formats.xlsx: #,##0.00 / 0.00 / #,##0.00;(#,##0.00) / 0% / #,##0.
        val result = success(StatementXlsx.xlsxArrayBufferToCsvText(resourceBytes("statement-xlsx/number-formats.xlsx")))
        assertEquals("Statement", result.sheetName)
        assertEquals(
            "Date,Description,Debit,Balance\n" +
                "01/02/2026,n1,\"1,234.50\",0.00\n" +
                "01/02/2026,n2,250.51,\"(1,234.50)\"\n" +
                "01/02/2026,n3,50%,\"1,235\"",
            result.csvText,
        )
    }

    @Test fun dateFormatsOtherThanFmt14MatchOracle() {
        // Golden CSV recorded from the JS oracle (SheetJS 0.20.2) reading
        // date-formats.xlsx: dateNF only overrides format 14 (m/d/yy); other
        // date formats keep their own code (dd/mm/yyyy, h:mm, m/d/yy h:mm, d-mmm-yy).
        val result = success(StatementXlsx.xlsxArrayBufferToCsvText(resourceBytes("statement-xlsx/date-formats.xlsx")))
        assertEquals(
            "Date,Description,Debit\n" +
                "01/02/2026,d1,10\n" +
                "12:00,d2,20\n" +
                "2/1/26 12:00,d3,30\n" +
                "1-Feb-26,d4,40",
            result.csvText,
        )
    }

    @Test fun sheetDimensionSeedsUsedRangeLikeSheetJs() {
        // dimension A1:C4 but data only at rows 3-4: SheetJS !ref is A1:C4, so
        // the CSV starts with blank rows and the header does not map.
        assertEquals(
            XlsxToCsvResult.Failure(XlsxError.NO_SHEET),
            StatementXlsx.xlsxArrayBufferToCsvText(resourceBytes("statement-xlsx/dimension-padded.xlsx")),
        )
        // dimension A1:C2 while row 2 has cells out to E: SheetJS keeps the
        // dimension, so D/E are not emitted (golden recorded from the oracle).
        val result = success(StatementXlsx.xlsxArrayBufferToCsvText(resourceBytes("statement-xlsx/dimension-extended.xlsx")))
        assertEquals("Date,Description,Debit\n01/02/2026,Ext test,10.00", result.csvText)
    }

    @Test fun ooxmlUnderscoreEscapesDecodedLikeSheetJs() {
        // Golden CSV recorded from the JS oracle reading ooxml-escape.xlsx,
        // whose cell text is a_x000d_b: SheetJS decodes it to CR (and a lone
        // CR is not CSV-quoted - legacy quirk).
        val result = success(StatementXlsx.xlsxArrayBufferToCsvText(resourceBytes("statement-xlsx/ooxml-escape.xlsx")))
        assertEquals("Date,Description,Debit\n01/02/2026,a\rb,10.00", result.csvText)
    }

    @Test fun workbookSheetCsvTextsEnumeratesAllSheetsLikeOracle() {
        // Golden per-sheet CSV recorded from the JS oracle (SheetJS 0.20.2)
        // reading multi-sheet.xlsx (utils.sheet_to_csv per workbook.SheetNames).
        assertEquals(
            listOf(
                "First" to "Date,Description,Debit\n01/02/2026,From first,10.00",
                "Second" to "Date,Description,Debit\n02/02/2026,From second,99.00",
            ),
            StatementXlsx.workbookSheetCsvTexts(resourceBytes("statement-xlsx/multi-sheet.xlsx")),
        )
    }

    @Test fun staxApiAndAaltoImplementationArePackagedOnRuntimeClasspath() {
        // android.jar ships NO javax.xml.stream classes, so fastexcel-reader
        // would die with NoClassDefFoundError on device unless the StAX API is
        // packaged. No device is attached; prove it on the runtime classpath.
        val classpath = System.getProperty("java.class.path").orEmpty()
            .split(java.io.File.pathSeparator)
            .filter { it.endsWith(".jar") }
        fun onClasspath(entry: String): Boolean = classpath.any { jar ->
            java.util.zip.ZipFile(jar).use { it.getEntry(entry) != null }
        }
        assertTrue(
            "javax.xml.stream API missing from the packaged classpath (Android has no StAX)",
            onClasspath("javax/xml/stream/XMLInputFactory.class"),
        )
        assertTrue(
            "aalto-xml StAX implementation missing from the packaged classpath",
            onClasspath("com/fasterxml/aalto/stax/InputFactoryImpl.class"),
        )
    }
}

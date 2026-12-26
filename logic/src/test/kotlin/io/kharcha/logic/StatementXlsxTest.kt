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
 *
 * The exotic-format tests below mirror `SSF.format` (the engine behind
 * `statementXlsx.ts`); the JS suite has no dedicated test for them, so their
 * goldens were recorded from SSF 0.20.2 directly.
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

    private data class SsfCase(val fmt: String, val value: Double, val date1904: Boolean, val want: String)

    @Test fun exoticFormatQuirksMatchSsfOracle() {
        // Goldens recorded from SheetJS SSF 0.20.2 (the engine
        // statementXlsx.ts delegates to). Covers the quirks the file KDoc
        // used to list as unmodeled: fractions, scientific, phone masks,
        // conditional sections, elapsed time, Buddhist era, serial 60, day 0
        // and the 1904 date system.
        val cases = listOf(
            SsfCase("yyyy-mm-dd", 60.0, false, "1900-02-29"),
            SsfCase("yyyy-mm-dd", 0.0, false, "1900-01-00"),
            SsfCase("h:mm", 0.5, false, "12:00"),
            SsfCase("yyyy-mm-dd hh:mm", 60.75, false, "1900-02-29 18:00"),
            SsfCase("[h]:mm:ss", 60.5, false, "1452:00:00"),
            SsfCase("[h]:mm", 45658.5, false, "1095804:00"),
            SsfCase("[m]", 0.5, false, "720"),
            SsfCase("[s]", 0.00001, false, "1"),
            SsfCase("bbbb", 45658.0, false, "2568"),
            SsfCase("d/m/bbbb", 45658.0, false, "1/1/2568"),
            SsfCase("B1 yyyy-mm-dd", 45658.0, false, " 2025-01-01"),
            SsfCase("B2 yyyy-mm-dd", 45658.0, false, " 1444-01-01"),
            SsfCase("[$-107041E]d/m/bbbb", 45658.0, false, "1/1/2568"),
            SsfCase("mm:ss.0", 45658.123456789, false, "57:46.7"),
            SsfCase("h:mm:ss", 0.9999999, false, "0:00:00"),
            SsfCase("m/d/yy", 60.0, false, "2/29/00"),
            SsfCase("ddd", 60.0, false, "Wed"),
            SsfCase("ddd", 0.0, false, "Sat"),
            SsfCase("ddd", 1.0, false, "Sun"),
            SsfCase("# ?/?", 1.5, false, "1 1/2"),
            SsfCase("# ?/?", 0.25, false, " 1/4"),
            SsfCase("# ??/??", 3.14159, false, "3  1/7 "),
            SsfCase("?/?", 0.5, false, "1/2"),
            SsfCase("# ?/8", 1.375, false, "1 3/8"),
            SsfCase("# ??/16", 2.1, false, "2  2/16"),
            SsfCase("# ?/?", 0.0, false, "0    "),
            SsfCase("# ?/?", -1.5, false, "-1 1/2"),
            SsfCase("0.00E+00", 1234.5, false, "1.23E+03"),
            SsfCase("0.00E+00", 0.000123, false, "1.23E-04"),
            SsfCase("##0.0E+0", 1234.0, false, "1.2E+3"),
            SsfCase("0.00E-00", 1234.5, false, "1.23E3"),
            SsfCase("0.00E+00", 0.0, false, "0.00E+00"),
            SsfCase("0.0E+00%", 0.1234, false, "1.2E+01%"),
            SsfCase("(###) ###-####", 1234567890.0, false, "(123) 456-7890"),
            SsfCase("###-####", 5551234.0, false, "555-1234"),
            SsfCase("[<=9999999]###-####;(###) ###-####", 5551234.0, false, "555-1234"),
            SsfCase("[<=9999999]###-####;(###) ###-####", 1234567890.0, false, "(123) 456-7890"),
            SsfCase("000-00-0000", 123456789.0, false, "123-45-6789"),
            SsfCase("[>100]0.0;[<=100]0.00", 50.0, false, "50.00"),
            SsfCase("[>100]0.0;[<=100]0.00", 150.0, false, "150.0"),
            SsfCase("[Red][<0]0;[Blue][>=0]0.0", -5.0, false, "5"),
            SsfCase("[=0]0.00;0", 0.0, false, "0.00"),
            SsfCase("yyyy-mm-dd", 0.0, true, "1904-01-01"),
            SsfCase("yyyy-mm-dd", 1462.0, true, "1908-01-02"),
            SsfCase("h:mm", 0.5, true, "12:00"),
            SsfCase("[h]", 0.0, true, "0"),
            SsfCase("yyyy-mm-dd", 46054.0, true, "2030-02-02"),
            SsfCase("yyyy-mm-dd", 46066.0, true, "2030-02-14"),
        )
        for (case in cases) {
            assertEquals(
                "fmt=${case.fmt} value=${case.value} date1904=${case.date1904}",
                case.want,
                StatementXlsx.ssfFormat(case.fmt, case.value, case.date1904),
            )
        }
    }

    /**
     * Rewrites one entry of an in-memory zip (xlsx package), keeping every
     * other entry byte-for-byte.
     */
    private fun patchZipEntry(bytes: ByteArray, entryName: String, transform: (String) -> String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipInputStream(bytes.inputStream()).use { zip ->
            java.util.zip.ZipOutputStream(out).use { zout ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    zout.putNextEntry(java.util.zip.ZipEntry(entry.name))
                    if (!entry.isDirectory) {
                        val content = zip.readBytes()
                        zout.write(
                            if (entry.name == entryName) {
                                transform(content.toString(Charsets.UTF_8)).toByteArray(Charsets.UTF_8)
                            } else {
                                content
                            },
                        )
                    }
                    zout.closeEntry()
                    zip.closeEntry()
                }
            }
        }
        return out.toByteArray()
    }

    /** In-memory zip package with the given entries, for package-shape tests. */
    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /**
     * Rewrites the declared uncompressed size of [entryName] in both its local
     * header and central directory record, leaving the actual data untouched.
     * The declared size is metadata only, so this exercises the read path's
     * bound on what a zip claims it expands to.
     */
    private fun patchDeclaredUncompressedSize(zip: ByteArray, entryName: String, declared: Long): ByteArray {
        val out = zip.copyOf()
        fun u16(at: Int): Int = (out[at].toInt() and 0xFF) or ((out[at + 1].toInt() and 0xFF) shl 8)
        fun u32(at: Int): Long = u16(at).toLong() or (u16(at + 2).toLong() shl 16)
        fun putU32(at: Int, value: Long) {
            out[at] = (value and 0xFF).toByte()
            out[at + 1] = ((value ushr 8) and 0xFF).toByte()
            out[at + 2] = ((value ushr 16) and 0xFF).toByte()
            out[at + 3] = ((value ushr 24) and 0xFF).toByte()
        }
        var eocd = out.size - 22
        while (eocd >= 0 && u32(eocd) != 0x06054b50L) eocd--
        check(eocd >= 0) { "EOCD not found" }
        val count = u16(eocd + 10)
        var pos = u32(eocd + 16).toInt()
        repeat(count) {
            check(u32(pos) == 0x02014b50L) { "central directory record expected" }
            val nameLen = u16(pos + 28)
            if (String(out, pos + 46, nameLen, Charsets.UTF_8) == entryName) {
                putU32(pos + 24, declared)
                putU32(u32(pos + 42).toInt() + 22, declared)
                return out
            }
            pos += 46 + nameLen + u16(pos + 30) + u16(pos + 32)
        }
        error("zip entry $entryName not found")
    }

    @Test fun declaredHugeZipEntryIsUnreadableInsteadOfDecompressed() {
        // The sheet data stays small; only the declared uncompressed size lies.
        // Without the central-directory gate fastexcel would parse this fine.
        val huge = patchDeclaredUncompressedSize(
            resourceBytes("statement-xlsx/multi-sheet.xlsx"),
            "xl/worksheets/sheet1.xml",
            1L shl 30,
        )
        assertEquals(XlsxToCsvResult.Failure(XlsxError.UNREADABLE), StatementXlsx.xlsxArrayBufferToCsvText(huge))
        try {
            StatementXlsx.workbookSheetCsvTexts(huge)
            org.junit.Assert.fail("expected IOException for an oversized declared entry")
        } catch (_: java.io.IOException) {
            // Same contract as any other unreadable package.
        }
    }

    @Test fun declaredEntrySizeAtTheCapIsStillRead() {
        // The cap is inclusive: exactly 32 MB declared must pass the gate and
        // leave the workbook readable (the actual data is unchanged).
        val atCap = patchDeclaredUncompressedSize(
            resourceBytes("statement-xlsx/multi-sheet.xlsx"),
            "xl/worksheets/sheet1.xml",
            32L * 1024 * 1024,
        )
        assertEquals(
            listOf(
                "First" to "Date,Description,Debit\n01/02/2026,From first,10.00",
                "Second" to "Date,Description,Debit\n02/02/2026,From second,99.00",
            ),
            StatementXlsx.workbookSheetCsvTexts(atCap),
        )
    }

    @Test fun oversizedWorkbookPartIsUnreadableInsteadOfHeldWhole() {
        // 8 MB + 1 in a single workbook.xml: past the per-entry cap, so the
        // dimension pass refuses it and the import contract says unreadable.
        val oversized = zipOf("xl/workbook.xml" to ByteArray(8 * 1024 * 1024 + 1) { 'a'.code.toByte() })
        assertEquals(XlsxToCsvResult.Failure(XlsxError.UNREADABLE), StatementXlsx.xlsxArrayBufferToCsvText(oversized))
        try {
            StatementXlsx.workbookSheetCsvTexts(oversized)
            org.junit.Assert.fail("expected IOException for an oversized zip entry")
        } catch (_: java.io.IOException) {
            // Same contract as any other unreadable package.
        }
    }

    @Test fun workbookPartAtTheEntryCapIsStillRead() {
        // Exactly 8 MB must pass the cap (it is a limit, not a heuristic):
        // pad workbook.xml with an XML comment and keep the workbook readable.
        val cap = 8 * 1024 * 1024
        val padded = patchZipEntry(resourceBytes("statement-xlsx/multi-sheet.xlsx"), "xl/workbook.xml") { xml ->
            val pad = cap - xml.length - "<!--".length - "-->".length
            check(pad > 0) { "workbook.xml is unexpectedly large" }
            val at = xml.indexOf("<sheets")
            check(at > 0) { "sheets element missing from workbook.xml" }
            xml.substring(0, at) + "<!--" + "a".repeat(pad) + "-->" + xml.substring(at)
        }
        assertEquals(
            listOf(
                "First" to "Date,Description,Debit\n01/02/2026,From first,10.00",
                "Second" to "Date,Description,Debit\n02/02/2026,From second,99.00",
            ),
            StatementXlsx.workbookSheetCsvTexts(padded),
        )
    }

    @Test fun workbookDate1904ShiftsDateSerialsLikeOracle() {
        // numeric-dates.xlsx patched to declare date1904, as a 1904 workbook
        // does. SheetJS (and this port) shift every date serial by 1462 days;
        // the golden is the same workbook read by SheetJS with date1904.
        val patched = patchZipEntry(resourceBytes("statement-xlsx/numeric-dates.xlsx"), "xl/workbook.xml") { xml ->
            val replaced = xml.replace(Regex("<workbookPr\\b"), "<workbookPr date1904=\"1\"")
            check(replaced != xml) { "workbookPr element missing from workbook.xml" }
            replaced
        }
        val result = success(StatementXlsx.xlsxArrayBufferToCsvText(patched))
        assertEquals(
            "Date,Description,Debit\n" +
                "2030-02-02,Feb one,1000\n" +
                "2030-02-14,Feb thirteen,2000",
            result.csvText,
        )
    }
}

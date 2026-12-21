package io.kharcha.nativeapp.ui

import io.kharcha.logic.BackupCrypto
import io.kharcha.logic.ExportRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupStateTest {

    @Test
    fun exportPassphraseRulesMatchTheJsSheet() {
        assertEquals(
            PassphraseCheck.Invalid("Enter a passphrase first."),
            validateExportPassphrase("", ""),
        )
        assertEquals(
            PassphraseCheck.Invalid("Use a passphrase of at least 12 characters."),
            validateExportPassphrase("short-pass", "short-pass"),
        )
        assertEquals(
            PassphraseCheck.Invalid("Passphrases do not match."),
            validateExportPassphrase("correct horse battery", "correct horse batterY"),
        )
        assertEquals(
            PassphraseCheck.Ok,
            validateExportPassphrase("correct horse battery", "correct horse battery"),
        )
    }

    @Test
    fun exactlyTwelveCharactersIsAccepted() {
        val twelve = "abcdefghijkl"
        assertEquals(12, twelve.length)
        assertEquals(PassphraseCheck.Ok, validateExportPassphrase(twelve, twelve))
    }

    @Test
    fun restoreNeedsAFileAndANonEmptyPassphraseButNoLengthFloor() {
        assertFalse(canDecryptBackup(fileLoaded = false, passphrase = "x"))
        assertFalse(canDecryptBackup(fileLoaded = true, passphrase = ""))
        assertTrue(canDecryptBackup(fileLoaded = true, passphrase = "x"))
        assertTrue(canDecryptBackup(fileLoaded = true, passphrase = "legacy-short"))
    }

    @Test
    fun backupFileNameUsesTheUtcCalendarDay() {
        // 2026-12-22T23:30:00Z stays the 22nd; one hour later flips to the 23rd.
        assertEquals("kharcha-backup-2026-12-22.json", backupFileName(1_797_982_200_000L))
        assertEquals("kharcha-backup-2026-12-23.json", backupFileName(1_797_985_800_000L))
    }

    @Test
    fun fileSizeCopyRoundsToOneDecimal() {
        assertEquals("0 B", formatFileSize(0))
        assertEquals("512 B", formatFileSize(512))
        assertEquals("1 KB", formatFileSize(1024))
        assertEquals("1.5 KB", formatFileSize(1536))
        assertEquals("12.1 KB", formatFileSize(12_345))
        assertEquals("1 MB", formatFileSize(1024L * 1024L))
        assertEquals("2.5 MB", formatFileSize((2.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun summaryCountsTransactionsAndPresentSections() {
        val parsed = linkedMapOf<String, Any?>(
            "version" to 1L,
            "themeMode" to "dark",
            "stealth" to true,
            "categoryLimitsPaise" to linkedMapOf("Food" to 10_000L),
            "customCategories" to listOf(mapOf("id" to "c1")),
            "hiddenCategoryIds" to emptyList<Any>(),
            "accounts" to listOf(mapOf("key" to "hdfc|1234")),
            "budgets" to emptyList<Any>(),
            "rules" to listOf(mapOf("id" to "r1"), mapOf("id" to "r2")),
            "consciencePrefs" to mapOf("burst" to true),
            "homeSectionOrder" to listOf("hero", "recent"),
            "transactions" to listOf(mapOf("id" to 1L), mapOf("id" to 2L), mapOf("id" to 3L)),
        )

        val summary = summarizeBackup(parsed)

        assertEquals(3, summary.transactionCount)
        val labels = summary.sections.map { it.label }
        assertTrue("Theme" in labels)
        assertTrue("Privacy mode" in labels)
        assertTrue("Category limits" in labels)
        assertTrue("Custom categories" in labels)
        assertTrue("Accounts" in labels)
        assertTrue("Smart rules" in labels)
        assertTrue("Conscience alerts" in labels)
        assertTrue("Home layout" in labels)
        // Empty arrays are omitted, exactly like the payload builder omits them.
        assertFalse("Hidden categories" in labels)
        assertFalse("Budgets" in labels)
        assertEquals(2, summary.sections.first { it.label == "Smart rules" }.count)
    }

    @Test
    fun summaryWithoutTransactionsStillReportsZero() {
        val summary = summarizeBackup(linkedMapOf("themeMode" to "light"))
        assertEquals(0, summary.transactionCount)
        assertEquals(listOf("Theme"), summary.sections.map { it.label })
    }

    @Test
    fun restoreConfirmCopyIsHonestAboutReplacingTheLedger() {
        assertEquals(
            "This backup contains 1 transaction entry. Restoring replaces this device's matching " +
                "settings and its ledger (1 transaction) with the backup's rows.",
            restoreConfirmMessage(backupTransactionCount = 1, currentTransactionCount = 1),
        )
        assertEquals(
            "This backup contains 5 transaction entries. Restoring replaces this device's matching " +
                "settings and its ledger (42 transactions) with the backup's rows.",
            restoreConfirmMessage(backupTransactionCount = 5, currentTransactionCount = 42),
        )
    }

    @Test
    fun newerEnvelopeVersionIsDetectedForAHonestError() {
        assertEquals(
            2,
            unsupportedEnvelopeVersion(mapOf("app" to "kharcha-backup", "version" to 2L)),
        )
        assertEquals(
            null,
            unsupportedEnvelopeVersion(mapOf("app" to "kharcha-backup", "version" to 1L)),
        )
        assertEquals(
            null,
            unsupportedEnvelopeVersion(mapOf("app" to "something-else", "version" to 9L)),
        )
        assertEquals(null, unsupportedEnvelopeVersion(emptyMap()))
    }

    @Test
    fun decryptErrorsKeepTheJsCopySplit() {
        assertEquals(
            "Wrong passphrase or damaged file — check the passphrase and try again.",
            decryptErrorCopy(BackupCrypto.DecryptResult.ErrorKind.WRONG_PASSPHRASE),
        )
        assertEquals(
            "This file is not a valid encrypted backup. Choose a kharcha-backup.enc.json file.",
            decryptErrorCopy(BackupCrypto.DecryptResult.ErrorKind.CORRUPT),
        )
    }

    @Test
    fun plainExportFormatsCarryTheJsFileNamesAndMimeTypes() {
        assertEquals("text/csv", PlainExportFormat.CSV.mimeType)
        assertEquals("kharcha-export.csv", PlainExportFormat.CSV.fileName)
        assertEquals("application/json", PlainExportFormat.JSON.mimeType)
        assertEquals("kharcha-export.json", PlainExportFormat.JSON.fileName)
    }

    @Test
    fun exportRangeLabelsMatchTheJsDialog() {
        assertEquals("This month", exportRangeLabel(ExportRange.THIS_MONTH))
        assertEquals("Last 3 months", exportRangeLabel(ExportRange.LAST_3_MONTHS))
        assertEquals("All", exportRangeLabel(ExportRange.ALL))
    }

    @Test
    fun exportCountLabelMatchesTheJsDialog() {
        assertEquals("No transactions in this range", exportCountLabel(0))
        assertEquals("1 transaction", exportCountLabel(1))
        assertEquals("2 transactions", exportCountLabel(2))
    }

    @Test
    fun plainExportSuccessNamesTheFileSizeAndRows() {
        assertEquals(
            "Saved kharcha-export.csv (1.5 KB) with 3 transactions.",
            plainExportSuccess("kharcha-export.csv", 1536, 3),
        )
        assertEquals(
            "Saved kharcha-export.json (512 B) with 1 transaction.",
            plainExportSuccess("kharcha-export.json", 512, 1),
        )
    }

    @Test
    fun stealthWarningSaysTheExportedAmountsAreReal() {
        assertTrue(PLAIN_EXPORT_STEALTH_WARNING.contains("Stealth mode only hides amounts on screen"))
        assertTrue(PLAIN_EXPORT_STEALTH_WARNING.contains("real amounts"))
    }
}

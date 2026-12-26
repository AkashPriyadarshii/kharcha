package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Test

class BackupPreviewTest {

    @Test fun validBackupReportsTransactionCount() {
        val raw = "{\"transactions\":[{\"id\":1},{\"id\":2},{\"id\":3}]}"
        assertEquals(BackupPreviewResult.Count(3), BackupPreview.summarizeBackupJson(raw))
    }

    @Test fun emptyTransactionsArrayReportsZero() {
        assertEquals(BackupPreviewResult.Count(0), BackupPreview.summarizeBackupJson("{\"transactions\":[]}"))
    }

    @Test fun malformedJsonReturnsInvalidJson() {
        assertEquals(
            BackupPreviewResult.Error("Invalid JSON — paste the complete backup, then tap Restore again."),
            BackupPreview.summarizeBackupJson("{not json"),
        )
        assertEquals(
            BackupPreviewResult.Error("Invalid JSON — paste the complete backup, then tap Restore again."),
            BackupPreview.summarizeBackupJson(""),
        )
    }

    @Test fun missingTransactionsArrayReturnsMissingArrayError() {
        val err = "Invalid backup JSON — choose a Kharcha backup file, then try again."
        assertEquals(BackupPreviewResult.Error(err), BackupPreview.summarizeBackupJson("{\"foo\":1}"))
        assertEquals(BackupPreviewResult.Error(err), BackupPreview.summarizeBackupJson("{\"transactions\":\"nope\"}"))
    }

    @Test fun nonObjectPayloadsReturnMissingArrayError() {
        val err = "Invalid backup JSON — choose a Kharcha backup file, then try again."
        for (raw in listOf("null", "42", "\"text\"", "[1,2]")) {
            assertEquals(BackupPreviewResult.Error(err), BackupPreview.summarizeBackupJson(raw))
        }
    }
}

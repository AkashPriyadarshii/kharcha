package io.kharcha.nativeapp.screenshot

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.nativeapp.ui.BackupMode
import io.kharcha.nativeapp.ui.BackupPreviewSummary
import io.kharcha.nativeapp.ui.BackupRestorePreview
import io.kharcha.nativeapp.ui.BackupScreen
import io.kharcha.nativeapp.ui.BackupSectionSummary
import io.kharcha.nativeapp.ui.BackupUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Backup visual contracts: export idle, export error, restore with a picked
 * file, and the restore confirm preview. The clock is pinned so every golden is
 * deterministic.
 *
 * Record: gradlew.bat recordRoborazziDebug --tests "*BackupScreenshotTest*"
 * Verify: gradlew.bat verifyRoborazziDebug --tests "*BackupScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class BackupScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** Fixed "now" so the range count never depends on the wall clock. */
    private val anchorMs = 1_766_000_000_000L

    private fun ComposeContentTestRule.captureBackup(
        name: String,
        dark: Boolean,
        state: BackupUiState,
    ) {
        captureGolden(name, dark) {
            BackupScreen(uiState = state, onBack = {})
        }
    }

    @Test
    fun backup_export_idle_light() = composeRule.captureBackup(
        name = "backup-export-idle-light",
        dark = false,
        state = BackupUiState(plainAnchorMs = anchorMs),
    )

    @Test
    fun backup_export_error_dark() = composeRule.captureBackup(
        name = "backup-export-error-dark",
        dark = true,
        state = BackupUiState(
            passphrase = "correct horse battery",
            confirmPassphrase = "correct horse batterY",
            error = "Passphrases do not match.",
            plainAnchorMs = anchorMs,
        ),
    )

    @Test
    fun backup_restore_file_picked_light() = composeRule.captureBackup(
        name = "backup-restore-file-picked-light",
        dark = false,
        state = BackupUiState(
            mode = BackupMode.RESTORE,
            envelopeText = """{"app":"kharcha","version":1}""",
            pickedFileName = "kharcha-backup-2026-12-24.json",
            passphrase = "correct horse battery",
            plainAnchorMs = anchorMs,
        ),
    )

    @Test
    fun backup_restore_pending_preview_dark() = composeRule.captureGolden(
        "backup-restore-pending-preview-dark",
        dark = true,
    ) {
        BackupRestorePreview(
            summary = BackupPreviewSummary(
                transactionCount = 128,
                sections = listOf(
                    BackupSectionSummary("themeMode", "Theme"),
                    BackupSectionSummary("rules", "Smart rules", count = 4),
                    BackupSectionSummary("accounts", "Accounts", count = 2),
                ),
            ),
            currentTransactionCount = 96,
            modifier = Modifier.padding(16.dp),
        )
    }
}

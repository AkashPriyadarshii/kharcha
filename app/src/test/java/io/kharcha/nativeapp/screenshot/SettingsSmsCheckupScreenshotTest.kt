package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.engine.CaptureHealth
import io.kharcha.engine.ScanRecord
import io.kharcha.nativeapp.ui.SettingsSmsCheckupScreen
import io.kharcha.nativeapp.ui.SmsCheckupUiState
import io.kharcha.nativeapp.ui.UNUSED_RESTRICTIONS_API_31
import io.kharcha.nativeapp.ui.UNUSED_RESTRICTIONS_DISABLED
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * SMS check-up visual contracts: healthy/bound, permission-missing, a running
 * scan and the load-error card.
 *
 * Determinism: every state pins [SmsCheckupUiState.nowMs], so the relative
 * labels never read the wall clock. The screen's
 * `remember { System.currentTimeMillis() }` fallback only applies when nowMs
 * is 0 and is therefore never rendered here. Loading (skeleton) is
 * intentionally uncaptured: the shimmer frame is nondeterministic.
 *
 * Record: gradlew.bat recordRoborazziDebug --tests "*SettingsSmsCheckupScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class SettingsSmsCheckupScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** Fixed clock for every capture; the records below are placed around it. */
    private val nowMs = 1_766_000_500_000L

    private fun record(
        id: Long,
        startedMs: Long,
        endedMs: Long?,
        status: String,
        examined: Long = 0L,
        parsed: Long = 0L,
        saved: Long = 0L,
        duplicates: Long = 0L,
        failed: Long = 0L,
    ) = ScanRecord(
        id = id,
        startedMs = startedMs,
        endedMs = endedMs,
        status = status,
        examined = examined,
        parsed = parsed,
        saved = saved,
        duplicates = duplicates,
        failed = failed,
        windowStartMs = startedMs - 30L * 24L * 60L * 60L * 1000L,
        windowEndMs = startedMs,
    )

    /** Latest scan finished, history present, listener bound, battery exempt, hibernation exempt. */
    @Test
    fun smsCheckup_healthy_dark() =
        composeRule.captureGolden("sms-checkup-healthy-dark", dark = true) {
            SettingsSmsCheckupScreen(
                uiState = SmsCheckupUiState(
                    isLoading = false,
                    latest = record(
                        id = 41,
                        startedMs = 1_765_999_800_000L,
                        endedMs = 1_765_999_920_000L,
                        status = "done",
                        examined = 214L,
                        parsed = 63L,
                        saved = 58L,
                        duplicates = 5L,
                        failed = 2L,
                    ),
                    history = listOf(
                        record(40, 1_765_900_000_000L, 1_765_900_060_000L, "failed"),
                        record(39, 1_765_800_000_000L, 1_765_800_030_000L, "cancelled", saved = 0L),
                        record(38, 1_765_700_000_000L, 1_765_700_120_000L, "done", saved = 12L),
                    ),
                    health = CaptureHealth(listenerRunning = true, batteryExempt = true),
                    unusedRestrictionsStatus = UNUSED_RESTRICTIONS_DISABLED,
                    nowMs = nowMs,
                ),
                onBack = {},
            )
        }

    /** Nothing scanned yet, listener off, battery restricted, hibernation applicable: every explainer shows. */
    @Test
    fun smsCheckup_permissionMissing_light() =
        composeRule.captureGolden("sms-checkup-permission-missing-light", dark = false) {
            SettingsSmsCheckupScreen(
                uiState = SmsCheckupUiState(
                    isLoading = false,
                    health = CaptureHealth(listenerRunning = false, batteryExempt = false),
                    unusedRestrictionsStatus = UNUSED_RESTRICTIONS_API_31,
                    nowMs = nowMs,
                ),
                onBack = {},
            )
        }

    /** Scan in flight: running record, placeholder counters and an unavailable saved count in history. */
    @Test
    fun smsCheckup_running_dark() =
        composeRule.captureGolden("sms-checkup-running-dark", dark = true) {
            val running = record(
                id = 42,
                startedMs = nowMs - 120_000L,
                endedMs = null,
                status = "running",
                examined = 12L,
                saved = 3L,
            )
            SettingsSmsCheckupScreen(
                uiState = SmsCheckupUiState(
                    isLoading = false,
                    latest = running,
                    history = listOf(running),
                    health = CaptureHealth(listenerRunning = true, batteryExempt = true),
                    unusedRestrictionsStatus = UNUSED_RESTRICTIONS_DISABLED,
                    nowMs = nowMs,
                ),
                onBack = {},
            )
        }

    /** Worst case: the load failed, so the retry card leads and health is unknown. */
    @Test
    fun smsCheckup_error_dark() =
        composeRule.captureGolden("sms-checkup-error-dark", dark = true) {
            SettingsSmsCheckupScreen(
                uiState = SmsCheckupUiState(
                    isLoading = false,
                    error = "Scan history unavailable.",
                    nowMs = nowMs,
                ),
                onBack = {},
                onRetry = {},
            )
        }
}

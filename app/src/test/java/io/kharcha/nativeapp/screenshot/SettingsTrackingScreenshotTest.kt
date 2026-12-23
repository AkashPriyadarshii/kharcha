package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.engine.CaptureHealth
import io.kharcha.nativeapp.ui.CaptureStatusUiState
import io.kharcha.nativeapp.ui.SettingsTrackingScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Capture-status settings visual contracts: healthy/bound, permission-missing,
 * nothing-available, and the load-error card.
 *
 * Determinism: the screen derives its "Last scan" relative label from
 * System.currentTimeMillis() (no injectable clock), so every capture keeps
 * latest = null and renders "No scan recorded yet". Scan-record states stay
 * uncaptured until the screen takes a nowMs parameter.
 *
 * Record: gradlew.bat recordRoborazziDebug --tests "*SettingsTrackingScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class SettingsTrackingScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** Listener bound and battery exempt; the health rows are all OK. */
    @Test
    fun settings_tracking_healthy_dark() =
        composeRule.captureGolden("settings-tracking-healthy-dark", dark = true) {
            SettingsTrackingScreen(
                uiState = CaptureStatusUiState(
                    isLoading = false,
                    health = CaptureHealth(listenerRunning = true, batteryExempt = true),
                ),
                onBack = {},
                nowMs = 1_766_000_500_000L,
            )
        }

    /** Notification access and battery exemption both missing: every explainer shows. */
    @Test
    fun settings_tracking_permissions_missing_light() =
        composeRule.captureGolden("settings-tracking-permissions-missing-light", dark = false) {
            SettingsTrackingScreen(
                uiState = CaptureStatusUiState(
                    isLoading = false,
                    health = CaptureHealth(listenerRunning = false, batteryExempt = false),
                ),
                onBack = {},
                nowMs = 1_766_000_500_000L,
            )
        }

    /** Source returned nothing yet: health rows fall back to "Unavailable", no error. */
    @Test
    fun settings_tracking_unavailable_light() =
        composeRule.captureGolden("settings-tracking-unavailable-light", dark = false) {
            SettingsTrackingScreen(
                uiState = CaptureStatusUiState(isLoading = false),
                onBack = {},
                nowMs = 1_766_000_500_000L,
            )
        }

    /** Worst case: the load failed, so the retry card leads and health is unknown. */
    @Test
    fun settings_tracking_error_dark() =
        composeRule.captureGolden("settings-tracking-error-dark", dark = true) {
            SettingsTrackingScreen(
                uiState = CaptureStatusUiState(
                    isLoading = false,
                    error = "Capture service timed out.",
                ),
                onBack = {},
                nowMs = 1_766_000_500_000L,
                onRetry = {},
            )
        }
}

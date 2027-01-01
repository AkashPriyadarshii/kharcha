package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.nativeapp.ui.LockOverlayMode
import io.kharcha.nativeapp.ui.LockScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Lock gate visual contracts: the plain prompt, a failed attempt, the in-flight
 * unlock, and the honest no-credential state. Loading is excluded on purpose -
 * it is a transient state, not a visual contract.
 * Record: gradlew.bat recordRoborazziDebug --tests "*LockScreenScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class LockScreenScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun lock_locked_prompt_dark() = composeRule.captureGolden("lock-locked-prompt-dark", dark = true) {
        LockScreen(
            mode = LockOverlayMode.Locked,
            verifying = false,
            message = null,
            onUnlock = {},
            onOpenSecuritySettings = {},
            onContinueWithoutLock = {},
        )
    }

    @Test
    fun lock_wrong_attempt_light() = composeRule.captureGolden("lock-wrong-attempt-light", dark = false) {
        LockScreen(
            mode = LockOverlayMode.Locked,
            verifying = false,
            message = "Couldn't confirm it. Try again.",
            onUnlock = {},
            onOpenSecuritySettings = {},
            onContinueWithoutLock = {},
        )
    }

    @Test
    fun lock_verifying_dark() = composeRule.captureGolden("lock-verifying-dark", dark = true) {
        LockScreen(
            mode = LockOverlayMode.Locked,
            verifying = true,
            message = null,
            onUnlock = {},
            onOpenSecuritySettings = {},
            onContinueWithoutLock = {},
        )
    }

    @Test
    fun lock_no_device_lock_dark() = composeRule.captureGolden("lock-no-device-lock-dark", dark = true) {
        LockScreen(
            mode = LockOverlayMode.NoCredential,
            verifying = false,
            message = null,
            onUnlock = {},
            onOpenSecuritySettings = {},
            onContinueWithoutLock = {},
        )
    }
}

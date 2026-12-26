package io.kharcha.nativeapp.screenshot

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import io.kharcha.nativeapp.theme.KharchaTheme
import io.kharcha.nativeapp.ui.OnboardingScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Onboarding visual contracts: welcome page, capture-access checklist, scan page, ready page.
 * Record: gradlew.bat recordRoborazziDebug --tests "*OnboardingScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class OnboardingScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    /**
     * [OnboardingScreen] has no initial-page parameter: the pager always starts at index 0,
     * so later pages are reached by pressing Continue and letting the pager animation settle
     * on the test clock. Robolectric reports every capture permission as off/denied, which
     * makes the capture-access page the honest worst case without faking platform state.
     */
    private fun ComposeContentTestRule.captureOnboarding(
        name: String,
        dark: Boolean,
        continueClicks: Int,
    ) {
        setContent {
            KharchaTheme(darkTheme = dark) {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    OnboardingScreen(onComplete = {}, onDismiss = {})
                }
            }
        }
        repeat(continueClicks) {
            onNodeWithText("Continue").performClick()
            waitForIdle()
        }
        onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    @Test
    fun onboarding_welcome_dark() = composeRule.captureGolden("onboarding-welcome-dark", dark = true) {
        OnboardingScreen(onComplete = {}, onDismiss = {})
    }

    @Test
    fun onboarding_capture_access_light() = composeRule.captureOnboarding(
        name = "onboarding-capture-access-light",
        dark = false,
        continueClicks = 1,
    )

    @Test
    fun onboarding_scan_dark() = composeRule.captureOnboarding(
        name = "onboarding-scan-dark",
        dark = true,
        continueClicks = 2,
    )

    @Test
    fun onboarding_ready_light() = composeRule.captureOnboarding(
        name = "onboarding-ready-light",
        dark = false,
        continueClicks = 3,
    )
}

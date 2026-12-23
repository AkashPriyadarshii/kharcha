package io.kharcha.nativeapp.screenshot

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import io.kharcha.nativeapp.theme.KharchaTheme
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaProgressBar
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import io.kharcha.nativeapp.ui.design.MoneyText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * JVM visual proof: renders real design-system composables through Robolectric
 * and captures PNGs with Roborazzi - no device needed.
 *
 * Record goldens:  gradlew.bat recordRoborazziDebug --tests "*DesignSystemScreenshotTest*"
 * Verify goldens:  gradlew.bat verifyRoborazziDebug --tests "*DesignSystemScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class DesignSystemScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun designSystemCard_dark() = capture(dark = true)

    @Test
    fun designSystemCard_light() = capture(dark = false)

    private fun capture(dark: Boolean) {
        composeRule.setContent {
            KharchaTheme(darkTheme = dark) {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        KharchaSectionHeader(title = "Today", count = 3)
                        KharchaCard {
                            MoneyText(paise = 129_900L)
                            Spacer(Modifier.height(12.dp))
                            MoneyText(paise = 5_000_000L, isIncome = true)
                            Spacer(Modifier.height(12.dp))
                            KharchaProgressBar(fraction = 0.62f)
                        }
                    }
                }
            }
        }
        composeRule.onRoot().captureRoboImage(
            "src/test/screenshots/design-system-card-${if (dark) "dark" else "light"}.png",
        )
    }
}

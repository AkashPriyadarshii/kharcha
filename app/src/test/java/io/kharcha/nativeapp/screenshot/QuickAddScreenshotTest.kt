package io.kharcha.nativeapp.screenshot

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import io.kharcha.nativeapp.theme.KharchaTheme
import io.kharcha.nativeapp.ui.QuickAddSheetContent
import io.kharcha.nativeapp.ui.QuickAddUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Quick-add sheet visual contracts: empty form, typed expression, validation error, filled form.
 *
 * [QuickAddSheet] is a ModalBottomSheet, which hosts its content in a dialog window: the screen has
 * two compose roots, so onRoot() is ambiguous and each capture targets the dialog root instead.
 *
 * Record: gradlew.bat recordRoborazziDebug --tests "*QuickAddScreenshotTest*"
 * Verify: gradlew.bat verifyRoborazziDebug --tests "*QuickAddScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class QuickAddScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun ComposeContentTestRule.captureQuickAdd(
        name: String,
        dark: Boolean,
        state: QuickAddUiState,
    ) {
        setContent {
            KharchaTheme(darkTheme = dark) {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    QuickAddSheetContent(
                        state = state,
                        onKey = {},
                        onMerchantChange = {},
                        onCategoryChange = {},
                        onKindChange = {},
                        onSave = {},
                        onDismiss = {},
                    )
                }
            }
        }
        waitForIdle()
        onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    @Test
    fun quickAdd_empty_dark() = composeRule.captureQuickAdd(
        name = "quick-add-empty-dark",
        dark = true,
        state = QuickAddUiState(),
    )

    @Test
    fun quickAdd_expression_light() = composeRule.captureQuickAdd(
        name = "quick-add-expression-light",
        dark = false,
        state = QuickAddUiState(amountText = "1200 + 349", category = "Groceries"),
    )

    @Test
    fun quickAdd_error_dark() = composeRule.captureQuickAdd(
        name = "quick-add-error-dark",
        dark = true,
        state = QuickAddUiState(
            amountText = "1200 ÷ 0",
            merchant = "Swiggy",
            category = "Food",
            error = "Can't divide by zero",
        ),
    )

    @Test
    fun quickAdd_filled_light() = composeRule.captureQuickAdd(
        name = "quick-add-filled-light",
        dark = false,
        state = QuickAddUiState(amountText = "349", merchant = "Swiggy", category = "Food"),
    )
}

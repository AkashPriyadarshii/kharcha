package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.logic.ShareIntakeResult
import io.kharcha.logic.SharePrefill
import io.kharcha.logic.ShareRejectReason
import io.kharcha.nativeapp.ui.ShareIntakeScreen
import io.kharcha.nativeapp.ui.ShareIntakeStage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Share-intake visual contracts: parsed prefill, manual fallback, honest empty
 * reject and secret-context veto. Stages are fed directly with fixed data -
 * the route's clock-dependent parsing is out of scope here.
 * Record: gradlew.bat recordRoborazziDebug --tests "*ShareIntakeScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ShareIntakeScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val prefillText =
        "Rs.2499.00 debited from A/c XX1234 to BigBasket via UPI Ref 416723998812 on 12-12-25."

    private val unreadableText = "Paid at the metro counter, amount not mentioned in this message."

    @Test
    fun share_intake_prefill_dark() = composeRule.captureGolden("share-intake-prefill-dark", dark = true) {
        ShareIntakeScreen(
            stage = ShareIntakeStage.Ready(
                result = ShareIntakeResult.Prefill(
                    key = "h:5a1f0c2e",
                    prefill = SharePrefill(
                        amountPaise = 249_900L,
                        merchant = "BigBasket",
                        category = "Groceries",
                    ),
                ),
                text = prefillText,
            ),
            onReview = {},
            onDone = {},
        )
    }

    @Test
    fun share_intake_manual_dark() = composeRule.captureGolden("share-intake-manual-dark", dark = true) {
        ShareIntakeScreen(
            stage = ShareIntakeStage.Ready(
                result = ShareIntakeResult.Manual(key = "h:9b3d7e41"),
                text = unreadableText,
            ),
            onReview = {},
            onDone = {},
        )
    }

    @Test
    fun share_intake_empty_light() = composeRule.captureGolden("share-intake-empty-light", dark = false) {
        ShareIntakeScreen(
            stage = ShareIntakeStage.Reject(ShareRejectReason.EMPTY),
            onReview = {},
            onDone = {},
        )
    }

    @Test
    fun share_intake_veto_light() = composeRule.captureGolden("share-intake-veto-light", dark = false) {
        ShareIntakeScreen(
            stage = ShareIntakeStage.Veto,
            onReview = {},
            onDone = {},
        )
    }
}

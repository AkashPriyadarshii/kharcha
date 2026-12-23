package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.nativeapp.ui.FakeKharchaRepository
import io.kharcha.nativeapp.ui.TransactionDetailScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Transaction detail visual contracts: a fully populated row, the honest
 * placeholder row (no account, no note, no category), the worst case (long
 * note, review flag, large amount) and stealth mode. Fixed data only; the
 * repository is the shell's preview fake and no action is fired at capture.
 * Record: gradlew.bat recordRoborazziDebug --tests "*TransactionDetailScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class TransactionDetailScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val repository = FakeKharchaRepository()

    @Test
    fun tx_detail_full_row_dark() = composeRule.captureGolden("tx-detail-full-row-dark", dark = true) {
        TransactionDetailScreen(
            tx = sampleTx(
                id = 7,
                paise = 129_900L,
                merchant = "Amazon",
                category = "Shopping",
                bank = "ICICI",
                ts = 1_766_000_100_000L,
            ).copy(note = "Order #402-8891 · headphones and a USB-C cable"),
            repository = repository,
            onBack = {},
        )
    }

    @Test
    fun tx_detail_minimal_row_light() = composeRule.captureGolden("tx-detail-minimal-row-light", dark = false) {
        TransactionDetailScreen(
            tx = sampleTx(
                id = 8,
                paise = 1_500L,
                merchant = "Chai Point",
                category = "",
                ts = 1_766_000_200_000L,
            ).copy(bankName = null, accountMask = null, note = null),
            repository = repository,
            onBack = {},
        )
    }

    @Test
    fun tx_detail_worst_case_dark() = composeRule.captureGolden("tx-detail-worst-case-dark", dark = true) {
        TransactionDetailScreen(
            tx = sampleTx(
                id = 9,
                paise = 12_345_678L,
                merchant = "AMAZONMARKETPLACEPRIVATELIMITEDPURCHASE",
                category = "Shopping",
                review = true,
                bank = "HDFC",
                ts = 1_766_000_300_000L,
            ).copy(
                note = "Refund pending since 14 Nov. Card 4455 charged twice for order #402-8891; " +
                    "support ticket INC-00918273645 still open. Keep the SMS trail and follow up " +
                    "with customer care on 1800-202-6161 before the statement closes.",
            ),
            repository = repository,
            onBack = {},
        )
    }

    @Test
    fun tx_detail_stealth_light() = composeRule.captureGolden("tx-detail-stealth-light", dark = false) {
        TransactionDetailScreen(
            tx = sampleTx(
                id = 10,
                paise = 8_900L,
                merchant = "Metro Card",
                category = "Transport",
                review = true,
                ts = 1_765_999_900_000L,
            ),
            repository = repository,
            stealth = true,
            onBack = {},
        )
    }
}

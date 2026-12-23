package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.engine.InboxItem
import io.kharcha.nativeapp.ui.InboxFilter
import io.kharcha.nativeapp.ui.UnrecognizedScreen
import io.kharcha.nativeapp.ui.UnrecognizedUiState
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.TimeZone

/**
 * Unrecognized-inbox visual contracts: review queue, honest empty state,
 * worst-case density, taught filter.
 * Record: gradlew.bat recordRoborazziDebug --tests "*UnrecognizedScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class UnrecognizedScreenshotTest {

    private val originalZone: TimeZone = TimeZone.getDefault()

    @Before
    fun pinZone() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
    }

    @After
    fun restoreZone() {
        TimeZone.setDefault(originalZone)
    }

    @get:Rule
    val composeRule = createComposeRule()

    private fun item(
        id: Long,
        sender: String,
        body: String,
        receivedMs: Long,
        status: String = "pending",
    ) = InboxItem(id = id, sender = sender, body = body, receivedMs = receivedMs, status = status)

    // Fixed stamps (Nov 2025): relativeTime is far past the hour buckets, so the
    // card renders the calendar date derived from receivedMs, not a ticking "Nm ago".
    private val queue = listOf(
        item(
            1, "HDFCBK",
            "Dear Customer, Rs.349.00 has been debited from A/c XX1234 on 10-11-25 to VPA swiggy@axisbank. Ref 512345678901. Not you? Call 1800 202 6161.",
            1_766_000_200_000L,
        ),
        item(
            2, "ICICIB",
            "ICICI Bank: Rs 1,299.00 spent on Credit Card XX4521 at Amazon India on 10-Nov-25. Available limit Rs 84,701.00. Dispute? Call 1800 2662.",
            1_766_000_100_000L,
        ),
        item(
            3, "AXISBK",
            "Rs.45.00 debited from A/c XX7781 on 09-11-25 to Metro Card recharge. UPI Ref 409812345678.",
            1_765_999_900_000L,
        ),
        item(
            4, "SBIINB",
            "Your A/c XX9902 credited with Rs.45,000.00 on 08-11-25 (Salary Nov 2025). Ref 611223344556.",
            1_765_999_800_000L,
        ),
    )

    private val taught = listOf(
        item(
            21, "HDFCBK",
            "Rs.1,499.00 debited from A/c XX1234 on 07-11-25 to VPA myntra@axisbank. Ref 500112233445.",
            1_765_999_700_000L, status = "taught",
        ),
        item(
            22, "PAYTM",
            "Rs.250.00 paid to Big Bazaar via Paytm UPI on 06-11-25. Txn 702911334455.",
            1_765_999_600_000L, status = "taught",
        ),
    )

    private val crowded = listOf(
        item(
            31, "AMAZONPAY-ALERTS",
            "Dear Customer, Rs.12,999.00 has been debited from your account XX5678 on 10-11-25 to VPA amazonpay@axisbank for order 403-7781234-5566778. If this was not you, report at amazon.in/help. Ref 512345678902.",
            1_766_000_500_000L,
        ),
        item(
            32, "HDFCBK",
            "Dear Customer,\nRs 5,000.00 transferred from A/c XX1234 to A/c XX6677 on 10-11-25 via NEFT. Ref HDFCN2500112233. Balance: Rs 21,408.75.",
            1_766_000_400_000L,
        ),
        item(
            33, "ICICIB",
            "ICICI Bank: Your A/c XX4521 is debited by Rs.899.00 towards SBI Life Insurance premium on 10-11-25. Mandate UMRN 778812345678.",
            1_766_000_300_000L,
        ),
        item(
            34, "AXISBK",
            "Rs.1,10,000.00 credited to A/c XX7781 on 09-11-25 by VPA rahul.sharma@okhdfcbank. UPI Ref 409812345679.",
            1_766_000_200_000L,
        ),
        item(
            35, "SBIINB",
            "Dear SBI Customer, Rs.67.50 debited from A/c XX9902 towards SMS charges for Q3 FY25-26. Ref 611223344557.",
            1_766_000_100_000L,
        ),
        item(
            36, "KOTAKB",
            "Kotak Bank: Rs.23,450.00 spent on your card XX8810 at Croma Retail on 08-11-25. Reward points earned: 234. Call 1860 266 2666 to report fraud.",
            1_765_999_900_000L,
        ),
        item(
            37, "YESBNK",
            "Rs.9.00 debited from A/c XX3345 for the auto-debit of your mutual fund SIP on 08-11-25. Ref YESBN25110812345.",
            1_765_999_800_000L,
        ),
        item(
            38, "PAYTM",
            "Rs.780.00 paid to Reliance Fresh via Paytm UPI on 07-11-25. Txn 702911334456. Balance in wallet: Rs 1,204.50.",
            1_765_999_700_000L,
        ),
        item(
            39, "IDFCFB",
            "IDFC FIRST Bank: Rs.15,000.00 credited to your savings A/c XX2210 on 06-11-25 as interest payout. Ref IDFC25110699887.",
            1_765_999_600_000L, status = "dismissed",
        ),
        item(
            40, "HDFCBK",
            "Rs.2,499.00 debited from A/c XX1234 on 05-11-25 to VPA zomato@axisbank. Ref 500112233446.",
            1_765_999_500_000L, status = "taught",
        ),
    )

    @Test
    fun unrecognized_queue_dark() = composeRule.captureGolden("unrecognized-queue-dark", dark = true) {
        UnrecognizedScreen(
            uiState = UnrecognizedUiState(isLoading = false, items = queue),
            onBack = {},
                nowMs = 1_766_000_500_000L,
        )
    }

    @Test
    fun unrecognized_empty_light() = composeRule.captureGolden("unrecognized-empty-light", dark = false) {
        UnrecognizedScreen(
            uiState = UnrecognizedUiState(isLoading = false),
            onBack = {},
            nowMs = 1_766_000_500_000L,
        )
    }

    @Test
    fun unrecognized_worst_case_dark() =
        composeRule.captureGolden("unrecognized-worst-case-dark", dark = true) {
            UnrecognizedScreen(
                uiState = UnrecognizedUiState(
                    isLoading = false,
                    items = crowded,
                    filter = InboxFilter.WAITING,
                    loadError = "Couldn't load your inbox.",
                    actionError = "Saved outcome as expense, but couldn't move it out of Waiting. Please refresh and try again.",
                ),
                onBack = {},
                nowMs = 1_766_000_500_000L,
            )
        }

    @Test
    fun unrecognized_taught_filter_light() =
        composeRule.captureGolden("unrecognized-taught-filter-light", dark = false) {
            UnrecognizedScreen(
                uiState = UnrecognizedUiState(
                    isLoading = false,
                    items = taught,
                    filter = InboxFilter.TAUGHT,
                    actionNotice = "Message dismissed.",
                ),
                onBack = {},
                nowMs = 1_766_000_500_000L,
            )
        }
}

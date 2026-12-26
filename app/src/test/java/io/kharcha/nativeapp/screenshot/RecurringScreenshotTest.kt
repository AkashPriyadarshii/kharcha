package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.logic.BillCadence
import io.kharcha.logic.PriceChangeTxLike
import io.kharcha.nativeapp.ui.InsightsRecurring
import io.kharcha.nativeapp.ui.RecurringScreen
import io.kharcha.nativeapp.ui.recurringDismissKey
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val DAY_MS = 86_400_000L

/**
 * Recurring visual contracts: populated list, honest empty state, a worst case
 * (long merchant names, lakh-scale amount, price drift, overdue and unknown
 * dates, dismissed group) and the stealth variant with masked amounts.
 * Fixed data only: the screen's clock and zone are injected as [nowMs] and
 * [zone], never read from the wall clock, so every derived date label records
 * identically everywhere.
 * Record: gradlew.bat recordRoborazziDebug --tests "*RecurringScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class RecurringScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** 24 Dec 2026, 10:00 IST - the fixed anchor every relative date label reads. */
    private val nowMs = 1_798_086_600_000L

    /** Pinned so "Due in N days" and short dates never depend on the host machine zone. */
    private val zone: ZoneId = ZoneId.of("Asia/Kolkata")

    private fun sub(
        merchant: String,
        paise: Long,
        cadence: BillCadence = BillCadence.MONTHLY,
        occurrences: Long = 6L,
        lastMs: Long = nowMs - 20 * DAY_MS,
        nextMs: Long = nowMs + 3 * DAY_MS,
    ) = InsightsRecurring(
        merchant = merchant,
        amountPaise = paise,
        cadence = cadence,
        occurrences = occurrences,
        lastTimestampMs = lastMs,
        nextExpectedMs = nextMs,
    )

    private val populatedSubs = listOf(
        sub(merchant = "Netflix", paise = 64_900L, occurrences = 8L),
        sub(
            merchant = "Airtel Xstream Fiber",
            paise = 99_900L,
            occurrences = 12L,
            nextMs = nowMs + DAY_MS,
        ),
        sub(
            merchant = "Cult.fit",
            paise = 149_900L,
            occurrences = 5L,
            lastMs = nowMs - 24 * DAY_MS,
            nextMs = nowMs + 12 * DAY_MS,
        ),
    )

    private val sip = sub(
        merchant = "Zerodha Coin SIP",
        paise = 500_000L,
        occurrences = 12L,
        nextMs = nowMs + 8 * DAY_MS,
    )

    private val dth = sub(
        merchant = "Tata Play DTH",
        paise = 39_900L,
        cadence = BillCadence.YEARLY,
        occurrences = 3L,
        nextMs = nowMs + 40 * DAY_MS,
    )

    private val dismissedKeys = setOf(recurringDismissKey(sip), recurringDismissKey(dth))

    private val worstCaseSubs = listOf(
        sub(
            merchant = "Sri Venkateshwara Super Speciality Hospital",
            paise = 2_34_56_700L,
            occurrences = 4L,
            nextMs = nowMs + 5 * DAY_MS,
        ),
        sub(merchant = "Netflix", paise = 72_400L, occurrences = 9L, nextMs = nowMs + 2 * DAY_MS),
        sub(
            merchant = "Bengaluru Metropolitan Transport Corporation",
            paise = 8_900L,
            cadence = BillCadence.WEEKLY,
            occurrences = 22L,
            nextMs = 0L,
        ),
        sub(
            merchant = "Landlord - Koramangala 5th Block",
            paise = 2_800_000L,
            occurrences = 18L,
            nextMs = nowMs - 5 * DAY_MS,
        ),
        sip,
        dth,
    )

    /** Netflix drifted ₹649 -> ₹799: beyond 5% but inside the plausible 0.5x-2x band. */
    private val priceChangeTxs = listOf(
        PriceChangeTxLike(
            merchant = "Netflix",
            amountPaise = 64_900L,
            isIncome = false,
            timestampMs = nowMs - 32 * DAY_MS,
        ),
        PriceChangeTxLike(
            merchant = "Netflix",
            amountPaise = 79_900L,
            isIncome = false,
            timestampMs = nowMs - 2 * DAY_MS,
        ),
    )

    @Test
    fun `recurring-populated-dark`() = composeRule.captureGolden("recurring-populated-dark", dark = true) {
        RecurringScreen(subs = populatedSubs, dismissedKeys = emptySet(), nowMs = nowMs, zoneId = zone)
    }

    @Test
    fun `recurring-empty-light`() = composeRule.captureGolden("recurring-empty-light", dark = false) {
        RecurringScreen(subs = emptyList(), dismissedKeys = emptySet(), nowMs = nowMs, zoneId = zone)
    }

    @Test
    fun `recurring-worst-case-dark`() = composeRule.captureGolden("recurring-worst-case-dark", dark = true) {
        RecurringScreen(
            subs = worstCaseSubs,
            dismissedKeys = dismissedKeys,
            txs = priceChangeTxs,
            nowMs = nowMs,
            zoneId = zone,
        )
    }

    @Test
    fun `recurring-stealth-light`() = composeRule.captureGolden("recurring-stealth-light", dark = false) {
        RecurringScreen(
            subs = populatedSubs,
            dismissedKeys = emptySet(),
            nowMs = nowMs,
            stealth = true,
            zoneId = zone,
        )
    }
}

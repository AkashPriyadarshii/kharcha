package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.nativeapp.ui.CalendarScreen
import io.kharcha.nativeapp.ui.CalendarTx
import io.kharcha.nativeapp.ui.CalendarUiState
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Calendar visual contracts: a spent-in month, an honest no-spend month, the
 * full-screen load error and a worst case (ten rows on one day, a transfer, a
 * deleted row, stale error banner). Fixed data only: the month is pinned via
 * [CalendarScreen]'s injectable `today`, timestamps sit at local noon IST and
 * the JVM default zone is pinned so day bucketing records identically
 * everywhere.
 * Record: gradlew.bat recordRoborazziDebug --tests "*CalendarScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class CalendarScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var originalZone: TimeZone

    /** The grid cursor starts at [today]'s month, so this fixes January 2026. */
    private val january = LocalDate.of(2026, 1, 15)

    /** Local noon IST on [day] of January 2026 - timezone-proof day bucketing. */
    private fun jan(day: Int, hour: Int = 12): Long =
        LocalDate.of(2026, 1, day)
            .atTime(hour, 0)
            .atZone(ZoneId.of("Asia/Kolkata"))
            .toInstant()
            .toEpochMilli()

    private fun tx(
        id: Long,
        paise: Long,
        merchant: String,
        category: String,
        day: Int,
        hour: Int = 12,
        income: Boolean = false,
        deleted: Boolean = false,
        method: String? = "UPI",
    ) = CalendarTx(
        id = id,
        merchant = merchant,
        category = category,
        amountPaise = paise,
        timestampMs = jan(day, hour),
        isIncome = income,
        isDeleted = deleted,
        paymentMethod = method,
    )

    /** Every intensity level, an income row (filtered from spend) and a big-ticket rent. */
    private val rows = listOf(
        tx(1, 34_900L, "Swiggy", "Food", day = 3),
        tx(2, 129_900L, "Amazon", "Shopping", day = 8),
        tx(3, 4_500_000L, "Salary", "Income", day = 1, income = true),
        tx(4, 8_900L, "Metro Card", "Transport", day = 12),
        tx(5, 2_800_000L, "Rent", "Rent", day = 5),
        tx(6, 249_000L, "Zomato", "Food", day = 15, hour = 20),
    )

    /** Worst case: ten rows on one day plus a transfer and a deleted row. */
    private val denseRows = rows + listOf(
        tx(10, 12_000L, "Chai Point", "Food", day = 15, hour = 8),
        tx(11, 45_000L, "Blinkit", "Groceries", day = 15, hour = 9),
        tx(12, 26_500L, "Rapido", "Transport", day = 15, hour = 10),
        tx(13, 19_900L, "Jio Recharge", "Bills", day = 15, hour = 11),
        tx(14, 89_000L, "DMart", "Groceries", day = 15, hour = 12),
        tx(15, 15_000L, "Uber", "Transport", day = 15, hour = 13),
        tx(16, 7_500L, "Airtel", "Bills", day = 15, hour = 14),
        tx(17, 120_000L, "BigBasket", "Groceries", day = 15, hour = 15),
        tx(18, 6_000L, "IRCTC", "Travel", day = 15, hour = 16),
        tx(19, 34_900L, "Swiggy", "Food", day = 15, hour = 17),
        tx(20, 500_000L, "Self transfer", "Transfer", day = 20, method = "TRANSFER"),
        tx(21, 60_000L, "Cancelled order", "Shopping", day = 21, deleted = true),
    )

    @Before
    fun pinTimeZone() {
        originalZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
    }

    @After
    fun restoreTimeZone() {
        TimeZone.setDefault(originalZone)
    }

    @Test
    fun calendar_populated_dark() = composeRule.captureGolden("calendar-populated-dark", dark = true) {
        CalendarScreen(
            uiState = CalendarUiState(isLoading = false, transactions = rows),
            onBack = {},
            today = january,
        )
    }

    @Test
    fun calendar_no_spend_light() = composeRule.captureGolden("calendar-no-spend-light", dark = false) {
        CalendarScreen(
            uiState = CalendarUiState(isLoading = false),
            onBack = {},
            today = january,
        )
    }

    @Test
    fun calendar_error_dark() = composeRule.captureGolden("calendar-error-dark", dark = true) {
        CalendarScreen(
            uiState = CalendarUiState(
                isLoading = false,
                error = "Couldn't load transactions.",
            ),
            onBack = {},
            onRetry = {},
            today = january,
        )
    }

    @Test
    fun calendar_dense_stale_error_light() =
        composeRule.captureGolden("calendar-dense-stale-error-light", dark = false) {
            CalendarScreen(
                uiState = CalendarUiState(
                    isLoading = false,
                    transactions = denseRows,
                    error = "Couldn't load transactions.",
                ),
                onBack = {},
                today = january,
            )
        }
}

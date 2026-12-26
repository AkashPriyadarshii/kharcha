package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.data.ExchangeRates
import io.kharcha.nativeapp.ui.COMMON_CURRENCIES
import io.kharcha.nativeapp.ui.ExchangeRatesScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Exchange-rates visual contracts: populated rates, honest empty state, a
 * base with no foreign currencies, and a worst-case rate list (max and
 * minimum scaled rates). All data is fixed; the screen reads no clock.
 * Record: gradlew.bat recordRoborazziDebug --tests "*ExchangeRatesScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ExchangeRatesScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** Typical INR-based wallet: a handful of saved travel/remittance rates. */
    private val savedInr = ExchangeRates(
        base = "INR",
        rates = mapOf(
            "USD" to 84_000_000L,
            "EUR" to 91_500_000L,
            "GBP" to 106_200_000L,
            "AED" to 22_850_000L,
            "SGD" to 62_400_000L,
            "JPY" to 560_000L,
        ),
    )

    /** USD-based worst case: every row populated, spanning the scaled-rate range. */
    private val savedUsdWorstCase = ExchangeRates(
        base = "USD",
        rates = mapOf(
            "INR" to 100_000_000_000L, // MAX_RATE_SCALED: 100000 base units
            "EUR" to 92_000_000L,
            "GBP" to 127_000_000L,
            "AED" to 25_500_000L,
            "SGD" to 61_000_000L,
            "JPY" to 1L, // minimum positive rate: 0.000001
            "AUD" to 55_000_000L,
            "CAD" to 70_000_000L,
            "CHF" to 104_000_000L,
        ),
    )

    @Test
    fun exchange_populated_dark() = composeRule.captureGolden("exchange-populated-dark", dark = true) {
        ExchangeRatesScreen(
            saved = savedInr,
            currencyOptions = COMMON_CURRENCIES,
            onSave = {},
            onReset = {},
            onBack = {},
        )
    }

    @Test
    fun exchange_empty_light() = composeRule.captureGolden("exchange-empty-light", dark = false) {
        ExchangeRatesScreen(
            saved = ExchangeRates(),
            currencyOptions = COMMON_CURRENCIES,
            onSave = {},
            onReset = {},
            onBack = {},
        )
    }

    @Test
    fun exchange_no_foreign_currencies_dark() =
        composeRule.captureGolden("exchange-no-foreign-currencies-dark", dark = true) {
            ExchangeRatesScreen(
                saved = savedInr,
                currencyOptions = listOf("INR"),
                onSave = {},
                onReset = {},
                onBack = {},
            )
        }

    @Test
    fun exchange_worst_case_light() = composeRule.captureGolden("exchange-worst-case-light", dark = false) {
        ExchangeRatesScreen(
            saved = savedUsdWorstCase,
            currencyOptions = COMMON_CURRENCIES,
            onSave = {},
            onReset = {},
            onBack = {},
        )
    }
}

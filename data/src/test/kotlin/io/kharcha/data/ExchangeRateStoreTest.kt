package io.kharcha.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExchangeRateStoreTest {

    private val inrBaseUsd84 = ExchangeRates("INR", mapOf("USD" to 84_000_000L))

    // ---- parse / serialize round-trip ----

    @Test
    fun missingOrBlankPayloadYieldsDefaults() {
        assertEquals(DEFAULT_EXCHANGE_RATES, parseExchangeRates(null))
        assertEquals(DEFAULT_EXCHANGE_RATES, parseExchangeRates(""))
        assertEquals(DEFAULT_EXCHANGE_RATES, parseExchangeRates("   "))
        assertEquals(ExchangeRates("INR", emptyMap()), parseExchangeRates("base=INR"))
    }

    @Test
    fun parseAndSerializeRoundTrip() {
        val stored = ExchangeRates(
            base = "usd",
            rates = mapOf("inr" to 84_000_000L, "eur" to 90_500_000L),
        )
        val serialized = serializeExchangeRates(stored)
        assertEquals("base=USD;EUR=90500000;INR=84000000", serialized)
        assertEquals(
            ExchangeRates("USD", mapOf("EUR" to 90_500_000L, "INR" to 84_000_000L)),
            parseExchangeRates(serialized),
        )
    }

    @Test
    fun serializeIsCanonicalWithBaseFirstAndCodesSorted() {
        val messy = ExchangeRates(
            base = "inr",
            rates = linkedMapOf("usd" to 84_000_000L, "eur" to 90_500_000L),
        )
        assertEquals("base=INR;EUR=90500000;USD=84000000", serializeExchangeRates(messy))
        // Parsing an already canonical payload is idempotent.
        assertEquals(
            serializeExchangeRates(messy),
            serializeExchangeRates(parseExchangeRates(serializeExchangeRates(messy))),
        )
    }

    @Test
    fun baseTokenCanAppearAnywhereAndCodesAreCaseInsensitive() {
        assertEquals(
            ExchangeRates("INR", mapOf("USD" to 84_000_000L)),
            parseExchangeRates("usd=84000000;base=inr"),
        )
    }

    // ---- sanitizer junk cases ----

    @Test
    fun junkTokensAreDroppedFieldByField() {
        val parsed = parseExchangeRates(
            "base=INR;USD=0;EUR=-5;GBP=abc;JPY=84000000;XX=1;INR=5000000;usd=84000000;USD=999;=7;NONSENSE",
        )
        // Zero/negative/non-numeric/2-letter codes and the base's own entry are
        // dropped; the first valid USD wins over the duplicate.
        assertEquals(ExchangeRates("INR", mapOf("JPY" to 84_000_000L, "USD" to 84_000_000L)), parsed)
    }

    @Test
    fun invalidBaseFallsBackToDefault() {
        assertEquals(DEFAULT_BASE_CURRENCY, parseExchangeRates("base=US1;USD=84000000").base)
        assertEquals(DEFAULT_BASE_CURRENCY, parseExchangeRates("base=;USD=84000000").base)
    }

    @Test
    fun outOfRangeRatesAreDroppedButTheSaneMaxSurvives() {
        val atMax = parseExchangeRates("base=INR;USD=$MAX_RATE_SCALED")
        assertEquals(MAX_RATE_SCALED, atMax.rates["USD"])

        val aboveMax = parseExchangeRates("base=INR;USD=${MAX_RATE_SCALED + 1}")
        assertEquals(emptyMap<String, Long>(), aboveMax.rates)

        val overflow = parseExchangeRates("base=INR;USD=999999999999999999999999")
        assertEquals(emptyMap<String, Long>(), overflow.rates)
    }

    @Test
    fun normalizeCapsEntriesAndDropsBaseAndInvalidCodes() {
        val many = (0 until 60).associate { i ->
            "${'A' + i / 26}${'A' + i % 26}X" to 1_000_000L
        }
        // Invalid entries come first so the cap can never hide them from the loop.
        val normalized = normalizeExchangeRates(
            "INR",
            mapOf("INR" to 5_000_000L, "1$" to 7L) + many,
        )
        assertEquals(EXCHANGE_RATES_MAX_CURRENCIES, normalized.rates.size)
        assertFalse(normalized.rates.containsKey("INR"))
        assertFalse(normalized.rates.containsKey("1$"))
    }

    @Test
    fun currencyCodeSanitizerAcceptsOnlyThreeAsciiLetters() {
        assertEquals("USD", sanitizeCurrencyCode(" usd "))
        assertEquals("INR", sanitizeCurrencyCode("inr"))
        assertNull(sanitizeCurrencyCode(null))
        assertNull(sanitizeCurrencyCode(""))
        assertNull(sanitizeCurrencyCode("US"))
        assertNull(sanitizeCurrencyCode("USDT"))
        assertNull(sanitizeCurrencyCode("U5D"))
        assertNull(sanitizeCurrencyCode("₹₹₹"))
    }

    // ---- base is always 1, missing rate falls back to 1 ----

    @Test
    fun baseCurrencyIsAlwaysRateOne() {
        assertEquals(RATE_SCALE, rateFor(inrBaseUsd84, "INR"))
        assertEquals(RATE_SCALE, rateFor(inrBaseUsd84, "inr"))
        // Even a corrupt map entry for the base never leaks through.
        val corrupt = ExchangeRates("INR", mapOf("INR" to 7L))
        assertEquals(RATE_SCALE, rateFor(corrupt, "INR"))
        assertTrue(hasRate(corrupt, "INR"))
    }

    @Test
    fun missingRateFallsBackToOneAndHasRateIsFalse() {
        assertEquals(RATE_SCALE, rateFor(inrBaseUsd84, "EUR"))
        assertFalse(hasRate(inrBaseUsd84, "EUR"))
        assertEquals(RATE_SCALE, rateFor(inrBaseUsd84, "not-a-code"))
        assertFalse(hasRate(inrBaseUsd84, "not-a-code"))
        assertTrue(hasRate(inrBaseUsd84, "USD"))
    }

    // ---- conversion rounding ----

    @Test
    fun convertUsesBaseRelativeRatesInBothDirections() {
        // 1 USD = 84 INR: 100 paise ($1) -> 8400 paise (₹84) and back.
        assertEquals(8400L, convertToBasePaise(100L, "USD", inrBaseUsd84))
        assertEquals(100L, convertPaise(8400L, fromRate = RATE_SCALE, toRate = 84_000_000L))
    }

    @Test
    fun convertRoundsHalfAwayFromZero() {
        assertEquals(1L, convertPaise(1L, fromRate = 1L, toRate = 2L))   // 0.5 -> 1
        assertEquals(-1L, convertPaise(-1L, fromRate = 1L, toRate = 2L)) // -0.5 -> -1
        assertEquals(2L, convertPaise(3L, fromRate = 1L, toRate = 2L))   // 1.5 -> 2
        assertEquals(-2L, convertPaise(-3L, fromRate = 1L, toRate = 2L)) // -1.5 -> -2
        assertEquals(0L, convertPaise(1L, fromRate = 1L, toRate = 3L))   // 0.33 -> 0
        assertEquals(1L, convertPaise(2L, fromRate = 1L, toRate = 3L))   // 0.67 -> 1
    }

    @Test
    fun aggregateConversionKeepsTheSumInvariantWithoutPerRowDrift() {
        val rows = listOf(101L, 203L, 405L)
        val from = 2L * RATE_SCALE
        val to = RATE_SCALE
        // Converting the aggregate once is the totals-seam path: no per-row rounding drift.
        assertEquals(1418L, rows.map { convertPaise(it, from, to) }.sum())
        assertEquals(1418L, convertPaise(rows.sum(), from, to))
    }

    @Test
    fun convertFallsBackToRateOneForInvalidRates() {
        assertEquals(777L, convertPaise(777L, fromRate = 0L, toRate = -4L))
        assertEquals(0L, convertPaise(0L, fromRate = 84_000_000L, toRate = 1L))
    }

    // ---- rebase ----

    @Test
    fun rebaseReexpressesRatesAgainstTheNewBase() {
        val rebased = rebaseExchangeRates(inrBaseUsd84, "USD")
        assertEquals("USD", rebased.base)
        // 1 INR = 1/84 USD = 0.011905 USD (rounded to the 1e-6 scale).
        assertEquals(mapOf("INR" to 11_905L), rebased.rates)
        assertEquals(RATE_SCALE, rateFor(rebased, "USD"))
    }

    @Test
    fun rebaseToSameOrUnknownBaseKeepsRates() {
        assertEquals(
            normalizeExchangeRates("INR", inrBaseUsd84.rates),
            rebaseExchangeRates(inrBaseUsd84, "INR"),
        )
        // An unknown new base has implicit rate 1, so values are unchanged and
        // the old base becomes an explicit 1:1 entry.
        val unknown = rebaseExchangeRates(inrBaseUsd84, "CHF")
        assertEquals("CHF", unknown.base)
        assertEquals(84_000_000L, unknown.rates["USD"])
        assertEquals(RATE_SCALE, unknown.rates["INR"])
    }

    // ---- rate input parsing / formatting ----

    @Test
    fun rateInputParsesDecimalsExactly() {
        assertEquals(83_200_000L, parseRateInput("83.20"))
        assertEquals(1_500_000L, parseRateInput("1.5"))
        assertEquals(1L, parseRateInput("0.000001"))
        assertEquals(MAX_RATE_SCALED, parseRateInput("100000"))
    }

    @Test
    fun rateInputRejectsMalformedOrOutOfRangeText() {
        assertNull(parseRateInput(""))
        assertNull(parseRateInput("0"))
        assertNull(parseRateInput("-2"))
        assertNull(parseRateInput("1e3"))
        assertNull(parseRateInput("83,20"))
        assertNull(parseRateInput("0.0000001")) // 7 decimals
        assertNull(parseRateInput("100000.000001")) // above the sane max
    }

    @Test
    fun scaledRateFormattingTrimsZerosButHonoursMinDecimals() {
        assertEquals("84", formatScaledRate(84_000_000L))
        assertEquals("84.00", formatScaledRate(84_000_000L, minDecimals = 2))
        assertEquals("83.2", formatScaledRate(83_200_000L))
        assertEquals("83.20", formatScaledRate(83_200_000L, minDecimals = 2))
        assertEquals("0.01185", formatScaledRate(11_850L))
        assertEquals("0", formatScaledRate(0L))
    }

    @Test
    fun rateInputFormatRoundTripsAtTheStoredScale() {
        for (text in listOf("83.2", "1.5", "0.011905", "100000")) {
            val scaled = parseRateInput(text)!!
            assertEquals(scaled, parseRateInput(formatScaledRate(scaled)))
        }
    }
}

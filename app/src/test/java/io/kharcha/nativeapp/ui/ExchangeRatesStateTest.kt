package io.kharcha.nativeapp.ui

import io.kharcha.data.ExchangeRates
import io.kharcha.logic.FilteredTotals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExchangeRatesStateTest {

    private val inrBase = ExchangeRates("INR", mapOf("USD" to 84_000_000L))

    // ---- currency options ----

    @Test
    fun currencyOptionsOffersCommonCurrenciesWhenTheLedgerHasNone() {
        assertEquals(COMMON_CURRENCIES, currencyOptions(emptyList()))
    }

    @Test
    fun currencyOptionsPutsLedgerCurrenciesFirstDedupedAndSanitized() {
        val options = currencyOptions(listOf("usd", "inr", "USD", "junk", "eur"))
        assertEquals(listOf("USD", "INR", "EUR", "GBP", "AED", "SGD", "JPY", "AUD", "CAD", "CHF"), options)
    }

    // ---- previews and hints ----

    @Test
    fun ratePreviewReadsAsOneForeignUnitInBase() {
        assertEquals("1 USD = 83.20 INR", ratePreview("INR", "USD", 83_200_000L))
        assertEquals("1 USD = 84.00 INR", ratePreview("inr", "usd", 84_000_000L))
        // Corrupt rate falls back to the 1:1 reading instead of "0".
        assertEquals("1 USD = 1.00 INR", ratePreview("INR", "USD", 0L))
    }

    @Test
    fun missingRateHintOnlyForCurrenciesWithoutARate() {
        assertNull(missingRateHint(inrBase, "INR"))
        assertNull(missingRateHint(inrBase, "USD"))
        assertEquals(NO_RATE_HINT, missingRateHint(inrBase, "EUR"))
        assertNull(missingRateHint(inrBase, "not-a-code"))
    }

    @Test
    fun rateDraftForFormatsStoredRatesAndBlanksMissingOnes() {
        assertEquals("84", rateDraftFor(inrBase, "USD"))
        assertEquals("", rateDraftFor(inrBase, "EUR"))
    }

    // ---- draft validation ----

    @Test
    fun blankDraftIsAllowedAndInvalidDraftIsFlagged() {
        assertEquals(RateDraftCheck.Empty, checkRateDraft(""))
        assertEquals(RateDraftCheck.Empty, checkRateDraft("   "))
        assertEquals(RateDraftCheck.Ok(83_200_000L), checkRateDraft("83.2"))
        assertTrue(checkRateDraft("0") is RateDraftCheck.Invalid)
        assertTrue(checkRateDraft("abc") is RateDraftCheck.Invalid)
    }

    @Test
    fun draftsValidIgnoresBlankRowsButRejectsMalformedOnes() {
        assertTrue(draftsValid(mapOf("USD" to "83.2", "EUR" to "")))
        assertFalse(draftsValid(mapOf("USD" to "83.2", "EUR" to "oops")))
    }

    @Test
    fun ratesFromDraftsKeepsOnlyParsableForeignCurrencies() {
        val rates = ratesFromDrafts(
            base = "INR",
            drafts = mapOf(
                "USD" to "83.2",
                "EUR" to "",
                "GBP" to "oops",
                "INR" to "2",
                "1$" to "5",
            ),
        )
        assertEquals(ExchangeRates("INR", mapOf("USD" to 83_200_000L)), rates)
    }

    @Test
    fun savedRatesSummaryCountsRates() {
        assertEquals("Base INR - all other currencies convert 1:1", savedRatesSummary(ExchangeRates()))
        assertEquals("Base INR - 1 rate saved", savedRatesSummary(inrBase))
        assertEquals(
            "Base INR - 2 rates saved",
            savedRatesSummary(ExchangeRates("INR", mapOf("USD" to 84_000_000L, "EUR" to 90_000_000L))),
        )
    }

    // ---- base switching ----

    @Test
    fun rebaseDraftsKeepsUnsavedEditsWhenTheBaseChanges() {
        val (base, drafts) = rebaseDrafts("INR", mapOf("USD" to "84"), "USD")
        assertEquals("USD", base)
        assertEquals(mapOf("INR" to "0.011905"), drafts)
    }

    @Test
    fun rebaseDraftsToTheSameBaseOnlyNormalizes() {
        val (base, drafts) = rebaseDrafts("INR", mapOf("USD" to "84"), "INR")
        assertEquals("INR", base)
        assertEquals(mapOf("USD" to "84"), drafts)
    }

    // ---- ledger totals seam ----

    @Test
    fun convertLedgerTotalsLeavesInrTotalsAloneUnderTheDefaultBase() {
        val totals = FilteredTotals(spentPaise = 8_400L, incomePaise = 16_800L, count = 2)
        val converted = convertLedgerTotals(totals, fromCurrency = "INR", rates = ExchangeRates())
        assertEquals(ConvertedTotals(8_400L, 16_800L, 8_400L, "INR"), converted)
    }

    @Test
    fun convertLedgerTotalsConvertsAggregatesIntoTheBase() {
        // Base USD with 1 INR = 0.011905 USD: ₹84 -> $1, ₹168 -> $2.
        val rates = ExchangeRates("USD", mapOf("INR" to 11_905L))
        val totals = FilteredTotals(spentPaise = 8_400L, incomePaise = 16_800L, count = 2)
        val converted = convertLedgerTotals(totals, fromCurrency = "INR", rates = rates)
        assertEquals(100L, converted.spentPaise)
        assertEquals(200L, converted.incomePaise)
        assertEquals(100L, converted.netPaise)
        assertEquals("USD", converted.base)
    }
}

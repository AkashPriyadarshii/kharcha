package io.kharcha.nativeapp.ui

import io.kharcha.data.DEFAULT_BASE_CURRENCY
import io.kharcha.data.ExchangeRates
import io.kharcha.data.RATE_SCALE
import io.kharcha.data.convertToBasePaise
import io.kharcha.data.formatScaledRate
import io.kharcha.data.hasRate
import io.kharcha.data.normalizeExchangeRates
import io.kharcha.data.parseRateInput
import io.kharcha.data.rebaseExchangeRates
import io.kharcha.data.sanitizeCurrencyCode
import io.kharcha.logic.FilteredTotals

/**
 * Pure helpers for the exchange-rates settings screen and the ledger-totals
 * conversion seam. No Compose imports, so every rule here is JVM-unit-testable;
 * persistence lives in [io.kharcha.data.ExchangeRateStore].
 */

/**
 * Currencies offered even when the ledger has not seen them. INR leads because
 * it is the ledger currency the native app records today; the rest are common
 * travel/remittance currencies, not an exhaustive ISO list.
 */
val COMMON_CURRENCIES: List<String> = listOf(
    "INR", "USD", "EUR", "GBP", "AED", "SGD", "JPY", "AUD", "CAD", "CHF",
)

/**
 * Currency choices: currencies the ledger actually uses first (sanitized,
 * deduped, encounter order), then [COMMON_CURRENCIES]. Native ledger rows
 * carry no currency field yet, so callers pass an empty list today and the
 * selector offers the common set; once rows are currency-tagged the same
 * function surfaces them first with no screen change.
 */
fun currencyOptions(ledgerCurrencies: List<String>): List<String> {
    val out = LinkedHashSet<String>()
    for (raw in ledgerCurrencies) sanitizeCurrencyCode(raw)?.let(out::add)
    out.addAll(COMMON_CURRENCIES)
    return out.toList()
}

/** "1 USD = 83.20 INR" - the base side is implicit (base is always 1). */
fun ratePreview(base: String, currency: String, rateScaled: Long): String {
    val cleanBase = sanitizeCurrencyCode(base) ?: DEFAULT_BASE_CURRENCY
    val cleanCurrency = sanitizeCurrencyCode(currency) ?: return "1 $cleanBase"
    val rate = if (rateScaled > 0L) rateScaled else RATE_SCALE
    return "1 $cleanCurrency = ${formatScaledRate(rate, minDecimals = 2)} $cleanBase"
}

/** Visible hint for a currency with no stored rate (it still converts 1:1). */
const val NO_RATE_HINT: String = "No rate set - converts 1:1"

fun missingRateHint(rates: ExchangeRates, currency: String): String? {
    val clean = sanitizeCurrencyCode(currency) ?: return null
    val base = sanitizeCurrencyCode(rates.base) ?: DEFAULT_BASE_CURRENCY
    if (clean == base || hasRate(rates, clean)) return null
    return NO_RATE_HINT
}

/** Editable rate field state after validating one draft string. */
sealed interface RateDraftCheck {
    /** Blank draft: allowed, the currency converts 1:1 with [NO_RATE_HINT]. */
    data object Empty : RateDraftCheck

    data class Ok(val rateScaled: Long) : RateDraftCheck

    data class Invalid(val message: String) : RateDraftCheck
}

const val RATE_DRAFT_INVALID_MESSAGE: String =
    "Enter a positive number like 83.20 (up to 6 decimals)."

fun checkRateDraft(text: String): RateDraftCheck {
    if (text.isBlank()) return RateDraftCheck.Empty
    val rate = parseRateInput(text) ?: return RateDraftCheck.Invalid(RATE_DRAFT_INVALID_MESSAGE)
    return RateDraftCheck.Ok(rate)
}

/** The editable draft for one currency, empty when no rate is stored. */
fun rateDraftFor(rates: ExchangeRates, currency: String): String =
    rates.rates[currency]?.let { formatScaledRate(it) }.orEmpty()

/**
 * Builds the rates the drafts describe. Blank, invalid or duplicate drafts are
 * omitted (they convert 1:1 with the hint); an entry for the base is dropped
 * by [normalizeExchangeRates]. [draftsValid] decides whether Save is allowed.
 */
fun ratesFromDrafts(base: String, drafts: Map<String, String>): ExchangeRates {
    val cleanBase = sanitizeCurrencyCode(base) ?: DEFAULT_BASE_CURRENCY
    val rates = LinkedHashMap<String, Long>()
    for ((code, text) in drafts) {
        val cleanCode = sanitizeCurrencyCode(code) ?: continue
        val parsed = (checkRateDraft(text) as? RateDraftCheck.Ok)?.rateScaled ?: continue
        rates[cleanCode] = parsed
    }
    return normalizeExchangeRates(cleanBase, rates)
}

/** True when no draft is malformed; blank rows are allowed (1:1 with the hint). */
fun draftsValid(drafts: Map<String, String>): Boolean =
    drafts.values.none { checkRateDraft(it) is RateDraftCheck.Invalid }

/** One-line status for the persisted rates shown under the screen title. */
fun savedRatesSummary(rates: ExchangeRates): String {
    val count = rates.rates.size
    if (count == 0) return "Base ${rates.base} - all other currencies convert 1:1"
    return "Base ${rates.base} - $count rate${if (count == 1) "" else "s"} saved"
}

/**
 * Switching the base re-expresses the current drafts (not the saved values),
 * so unsaved edits survive: "1 USD = 84 INR" becomes "1 INR = 0.011905 USD".
 * Returns the new base and the new draft map.
 */
fun rebaseDrafts(
    base: String,
    drafts: Map<String, String>,
    newBase: String,
): Pair<String, Map<String, String>> {
    val rebased = rebaseExchangeRates(ratesFromDrafts(base, drafts), newBase)
    return rebased.base to rebased.rates.mapValues { (_, rate) -> formatScaledRate(rate) }
}

/** Ledger totals re-expressed in the exchange base currency. */
data class ConvertedTotals(
    val spentPaise: Long,
    val incomePaise: Long,
    val netPaise: Long,
    val base: String,
)

/**
 * Conversion seam for ledger totals: converts the AGGREGATE spent/income
 * figures once (never row by row), so rounding drift cannot accumulate, and
 * derives net from the converted figures so the three displayed numbers
 * always agree. Ledger rows are INR today; a caller with per-currency rows
 * should convert each currency's aggregate separately.
 */
fun convertLedgerTotals(
    totals: FilteredTotals,
    fromCurrency: String,
    rates: ExchangeRates,
): ConvertedTotals {
    val spent = convertToBasePaise(totals.spentPaise, fromCurrency, rates)
    val income = convertToBasePaise(totals.incomePaise, fromCurrency, rates)
    return ConvertedTotals(
        spentPaise = spent,
        incomePaise = income,
        netPaise = income - spent,
        base = rates.base,
    )
}

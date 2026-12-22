package io.kharcha.data

import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * Manual multi-currency exchange rates. No network, no rate provider: the
 * user types every rate, and the whole slice persists as one compact string
 * under [EXCHANGE_RATES_SETTINGS_KEY] (DataStore-backed through [SettingsStore]).
 *
 * Model: [ExchangeRates.rates] maps a currency code to how many BASE units one
 * unit of that currency is worth, as an integer scaled by [RATE_SCALE]. This
 * is the number the settings screen edits and the preview renders
 * ("1 USD = 83.20 INR" is `USD -> 83_200_000` with base INR), matching the
 * serialized example `base=INR;USD=84000000`. The base currency never has a
 * map entry: its rate is always exactly [RATE_SCALE] (1), see [rateFor].
 *
 * Every value that comes off disk goes through [parseExchangeRates], which
 * drops junk field-by-field instead of failing the whole slice - the same
 * discipline as the other settings sanitizers in [SettingsSanitizers].
 */

/** DataStore key holding the serialized rates (see [serializeExchangeRates]). */
const val EXCHANGE_RATES_SETTINGS_KEY: String = "exchange.rates.v1"

/** Rates are fixed-point integers: 1 unit of a currency = this many base units / 10^6. */
const val RATE_SCALE: Long = 1_000_000L

/** Sane ceiling: 100_000 base units for one unit of a currency (never a 0 or absurd rate). */
const val MAX_RATE_UNITS: Long = 100_000L

/** [MAX_RATE_UNITS] in scaled form; a parsed rate must be in `1..MAX_RATE_SCALED`. */
const val MAX_RATE_SCALED: Long = MAX_RATE_UNITS * RATE_SCALE

/** Fallback base when nothing valid is stored. */
const val DEFAULT_BASE_CURRENCY: String = "INR"

/** Upper bound on persisted currencies so one corrupt payload cannot grow unbounded. */
const val EXCHANGE_RATES_MAX_CURRENCIES: Int = 50

/** Base currency plus one scaled rate per foreign currency (base has no entry). */
data class ExchangeRates(
    val base: String = DEFAULT_BASE_CURRENCY,
    val rates: Map<String, Long> = emptyMap(),
)

val DEFAULT_EXCHANGE_RATES: ExchangeRates = ExchangeRates()

/**
 * A currency code is exactly three ASCII letters; surrounding whitespace is
 * trimmed and case is normalized to upper, anything else is null (dropped).
 */
fun sanitizeCurrencyCode(raw: String?): String? {
    val code = raw?.trim()?.uppercase(Locale.ROOT) ?: return null
    if (code.length != 3) return null
    if (!code.all { it in 'A'..'Z' }) return null
    return code
}

/** Keeps only positive rates up to [MAX_RATE_SCALED]; null means drop the entry. */
fun sanitizeRateScaled(raw: Long?): Long? =
    if (raw != null && raw > 0L && raw <= MAX_RATE_SCALED) raw else null

/**
 * Canonical form: a valid 3-letter base (fallback [DEFAULT_BASE_CURRENCY]),
 * uppercase unique codes, no entry for the base itself, positive in-range
 * rates, capped at [EXCHANGE_RATES_MAX_CURRENCIES] entries (first wins).
 */
fun normalizeExchangeRates(base: String?, rates: Map<String, Long>?): ExchangeRates {
    val cleanBase = sanitizeCurrencyCode(base) ?: DEFAULT_BASE_CURRENCY
    val out = LinkedHashMap<String, Long>()
    if (rates != null) {
        for ((rawCode, rawRate) in rates) {
            if (out.size >= EXCHANGE_RATES_MAX_CURRENCIES) break
            val code = sanitizeCurrencyCode(rawCode) ?: continue
            if (code == cleanBase || out.containsKey(code)) continue
            val rate = sanitizeRateScaled(rawRate) ?: continue
            out[code] = rate
        }
    }
    return ExchangeRates(base = cleanBase, rates = out)
}

/**
 * Parses `base=INR;USD=84000000;EUR=90500000`.
 *
 * Junk handling, per token: missing `=`, empty key/value, unknown key shapes,
 * non-3-letter codes, non-digit or out-of-range rates are dropped. The first
 * valid `base=` token wins; duplicate currency tokens keep the first valid
 * value; an entry for the base is discarded by [normalizeExchangeRates].
 * Missing/blank input yields [DEFAULT_EXCHANGE_RATES].
 */
fun parseExchangeRates(raw: String?): ExchangeRates {
    if (raw.isNullOrBlank()) return DEFAULT_EXCHANGE_RATES
    var base: String? = null
    val rates = LinkedHashMap<String, Long>()
    for (token in raw.split(';')) {
        val entry = token.trim()
        if (entry.isEmpty()) continue
        val eq = entry.indexOf('=')
        if (eq <= 0 || eq == entry.length - 1) continue
        val key = entry.substring(0, eq).trim()
        val value = entry.substring(eq + 1).trim()
        if (key.equals("base", ignoreCase = true)) {
            if (base == null) base = sanitizeCurrencyCode(value)
            continue
        }
        val code = sanitizeCurrencyCode(key) ?: continue
        if (rates.size >= EXCHANGE_RATES_MAX_CURRENCIES || rates.containsKey(code)) continue
        if (value.isEmpty() || !value.all { it in '0'..'9' }) continue
        val rate = sanitizeRateScaled(value.toLongOrNull()) ?: continue
        rates[code] = rate
    }
    return normalizeExchangeRates(base, rates)
}

/** Canonical serialization: `base=CODE` first, then currency entries sorted by code. */
fun serializeExchangeRates(rates: ExchangeRates): String {
    val clean = normalizeExchangeRates(rates.base, rates.rates)
    val text = StringBuilder("base=").append(clean.base)
    for (code in clean.rates.keys.sorted()) {
        text.append(';').append(code).append('=').append(clean.rates.getValue(code))
    }
    return text.toString()
}

/**
 * Scaled rate of [currency] relative to [ExchangeRates.base]. The base itself
 * is always exactly [RATE_SCALE] (1); a currency with no stored rate falls
 * back to 1 as well - callers use [hasRate] to surface the "no rate" hint.
 */
fun rateFor(rates: ExchangeRates, currency: String): Long {
    val code = sanitizeCurrencyCode(currency) ?: return RATE_SCALE
    val base = sanitizeCurrencyCode(rates.base) ?: DEFAULT_BASE_CURRENCY
    if (code == base) return RATE_SCALE
    return sanitizeRateScaled(rates.rates[code]) ?: RATE_SCALE
}

/** True when [currency] is the base or has an explicit stored rate. */
fun hasRate(rates: ExchangeRates, currency: String): Boolean {
    val code = sanitizeCurrencyCode(currency) ?: return false
    val base = sanitizeCurrencyCode(rates.base) ?: DEFAULT_BASE_CURRENCY
    if (code == base) return true
    return sanitizeRateScaled(rates.rates[code]) != null
}

/**
 * Converts paise between two scaled rates: `amount * fromRate / toRate`.
 * [fromRate] describes the amount's currency and [toRate] the target, both as
 * "base units per one unit of that currency"; the base's rate is
 * [RATE_SCALE]. Invalid rates fall back to 1, mirroring [rateFor].
 *
 * Rounding is half AWAY FROM ZERO (exactly what BigDecimal's default HALF_UP
 * does for positives and its opposite for negatives), computed with exact
 * BigInteger math so no double ever touches the result.
 *
 * Sum invariant: rounding each row and then summing can drift by at most one
 * paise per row. Convert the AGGREGATE once instead of converting rows and
 * adding them up - then the converted sum equals the sum of the converted
 * total, which is what the ledger totals seam ([convertToBasePaise]) does.
 */
fun convertPaise(amountPaise: Long, fromRate: Long, toRate: Long): Long {
    val from = sanitizeRateScaled(fromRate) ?: RATE_SCALE
    val to = sanitizeRateScaled(toRate) ?: RATE_SCALE
    if (amountPaise == 0L || from == to) return amountPaise
    val numerator = BigInteger.valueOf(amountPaise).multiply(BigInteger.valueOf(from))
    val denominator = BigInteger.valueOf(to)
    val quotient = numerator.divide(denominator)
    val remainder = numerator.remainder(denominator)
    if (remainder.signum() == 0) return quotient.clampedToLong()
    val roundAway = remainder.abs().shiftLeft(1) >= denominator.abs()
    val rounded = when {
        !roundAway -> quotient
        numerator.signum() >= 0 -> quotient + BigInteger.ONE
        else -> quotient - BigInteger.ONE
    }
    return rounded.clampedToLong()
}

private val LONG_MIN_BIG: BigInteger = BigInteger.valueOf(Long.MIN_VALUE)
private val LONG_MAX_BIG: BigInteger = BigInteger.valueOf(Long.MAX_VALUE)

private fun BigInteger.clampedToLong(): Long = when {
    this > LONG_MAX_BIG -> Long.MAX_VALUE
    this < LONG_MIN_BIG -> Long.MIN_VALUE
    else -> toLong()
}

/** Converts an amount in [fromCurrency] into the configured base currency. */
fun convertToBasePaise(amountPaise: Long, fromCurrency: String, rates: ExchangeRates): Long =
    convertPaise(amountPaise, fromRate = rateFor(rates, fromCurrency), toRate = RATE_SCALE)

/**
 * Re-expresses every rate relative to [newBase] (`newRate(c) = oldRate(c) /
 * oldRate(newBase)`), so switching the base keeps the same relative values.
 * Rounded to the stored 1e-6 scale; a rate that rounds to zero is dropped
 * (it then falls back to 1:1 with the visible no-rate hint).
 */
fun rebaseExchangeRates(rates: ExchangeRates, newBase: String): ExchangeRates {
    val clean = normalizeExchangeRates(rates.base, rates.rates)
    val code = sanitizeCurrencyCode(newBase) ?: return clean
    if (code == clean.base) return clean
    val newBaseRate = rateFor(clean, code)
    val all = LinkedHashMap<String, Long>()
    all[clean.base] = RATE_SCALE
    all.putAll(clean.rates)
    all.remove(code)
    val rebased = LinkedHashMap<String, Long>()
    for ((currency, rate) in all) {
        val converted = convertPaise(RATE_SCALE, fromRate = rate, toRate = newBaseRate)
        val cleanRate = sanitizeRateScaled(converted) ?: continue
        rebased[currency] = cleanRate
    }
    return normalizeExchangeRates(code, rebased)
}

// "83.20" -> 83_200_000. At most 9 integer digits and 6 decimals, no sign,
// no exponent, no separators: the exact shape the fixed-point store can hold.
private val RATE_INPUT_RE = Regex("^\\d{1,9}(?:\\.\\d{1,6})?$")

/** User-typed rate -> scaled rate, or null when malformed/out of range/zero. */
fun parseRateInput(text: String): Long? {
    val s = text.trim()
    if (!RATE_INPUT_RE.matches(s)) return null
    val scaled = try {
        BigDecimal(s).movePointRight(6).setScale(0, RoundingMode.HALF_UP).longValueExact()
    } catch (_: ArithmeticException) {
        return null
    } catch (_: NumberFormatException) {
        return null
    }
    return sanitizeRateScaled(scaled)
}

/**
 * Scaled rate -> editable text. Trailing zeros are trimmed, but at least
 * [minDecimals] decimals are kept (capped at the stored 6) so a preview can
 * render money-like "83.20" while an input field can stay compact "83.2".
 */
fun formatScaledRate(rateScaled: Long, minDecimals: Int = 0): String {
    val clean = if (rateScaled > 0L) rateScaled else 0L
    val whole = clean / RATE_SCALE
    val fraction = (clean % RATE_SCALE).toInt()
    val digits = fraction.toString().padStart(6, '0').trimEnd('0')
    val min = minDecimals.coerceIn(0, 6)
    val padded = if (digits.length >= min) digits else digits.padEnd(min, '0')
    return if (padded.isEmpty()) whole.toString() else "$whole.$padded"
}

/**
 * Persists [ExchangeRates] under [EXCHANGE_RATES_SETTINGS_KEY]. Every read is
 * sanitized by [parseExchangeRates]; writes are normalized first. With no
 * [SettingsStore] wired (not the app path) an in-memory flow keeps the screen
 * usable in previews/tests.
 */
class ExchangeRateStore(private val settingsStore: SettingsStore?) {

    private val memory = MutableStateFlow(DEFAULT_EXCHANGE_RATES)

    fun ratesFlow(): Flow<ExchangeRates> =
        settingsStore?.stringFlow(EXCHANGE_RATES_SETTINGS_KEY)?.map(::parseExchangeRates) ?: memory

    suspend fun setRates(rates: ExchangeRates) {
        val clean = normalizeExchangeRates(rates.base, rates.rates)
        if (settingsStore != null) {
            settingsStore.setString(EXCHANGE_RATES_SETTINGS_KEY, serializeExchangeRates(clean))
        } else {
            memory.value = clean
        }
    }

    suspend fun resetRates() {
        if (settingsStore != null) {
            settingsStore.remove(EXCHANGE_RATES_SETTINGS_KEY)
        } else {
            memory.value = DEFAULT_EXCHANGE_RATES
        }
    }
}

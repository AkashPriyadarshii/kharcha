package io.kharcha.logic

import java.math.BigInteger

enum class NumberGrouping { IN, INTL }
data class RupeeParts(val main: String, val paise: String)

object Money {
    val CATEGORIES = listOf("Food", "Groceries", "Transport", "Travel", "Subscriptions", "Bills", "Health", "Shopping", "Other")

    private var config: NumberGrouping = NumberGrouping.IN
    private val listeners = mutableSetOf<(NumberGrouping) -> Unit>()
    private val maxSafe = BigInteger.valueOf(9007199254740991L) // JS Number.MAX_SAFE_INTEGER

    fun setNumberGroupingConfig(grouping: String?) {
        val next = if (grouping == "intl") NumberGrouping.INTL else NumberGrouping.IN
        if (next == config) return
        config = next
        for (listener in listeners.toList()) {
            try { listener(next) } catch (_: Exception) { /* one failing consumer must not block others (JS) */ }
        }
    }

    fun subscribeNumberGroupingConfig(listener: (NumberGrouping) -> Unit): () -> Unit {
        listeners.add(listener)
        return { listeners.remove(listener) }
    }

    fun getNumberGroupingConfig(): NumberGrouping = config

    private fun resolve(grouping: NumberGrouping?): NumberGrouping = grouping ?: config

    private fun groupIntl(v: Long): String {
        val s = v.toString()
        val sb = StringBuilder()
        for (i in s.indices) {
            if (i > 0 && (s.length - i) % 3 == 0) sb.append(',')
            sb.append(s[i])
        }
        return sb.toString()
    }

    private fun groupIn(v: Long): String {
        val s = v.toString()
        if (s.length <= 3) return s
        val sb = StringBuilder(s.substring(0, s.length - 3))
        var rest = s.substring(s.length - 3)
        // group head in pairs from the right
        val head = sb.toString()
        val parts = mutableListOf<String>()
        var end = head.length
        while (end > 0) {
            val start = maxOf(0, end - 2)
            parts.add(0, head.substring(start, end))
            end = start
        }
        return parts.joinToString(",") + "," + rest
    }

    private fun grouped(rupees: Long, grouping: NumberGrouping): String =
        if (grouping == NumberGrouping.INTL) groupIntl(rupees) else groupIn(rupees)

    /** Magnitude saturated to [Long.MAX_VALUE] so `Long.MIN_VALUE` never wraps negative. */
    fun safeAbsPaise(value: Long): Long = if (value == Long.MIN_VALUE) Long.MAX_VALUE else kotlin.math.abs(value)

    fun formatPaiseWithGrouping(paise: Long, grouping: NumberGrouping, showPlus: Boolean = false): String {
        val neg = paise < 0
        val abs = safeAbsPaise(paise)
        val rupees = abs / 100
        val rem = (abs % 100).toInt()
        val dec = if (rem == 0) "" else "." + rem.toString().padStart(2, '0')
        val prefix = if (neg) "-₹" else if (showPlus && paise > 0) "+₹" else "₹"
        return "$prefix${grouped(rupees, grouping)}$dec"
    }

    fun formatPaiseWithGrouping(paise: Double, grouping: NumberGrouping, showPlus: Boolean = false): String {
        if (!paise.isFinite()) return "₹0"
        return formatPaiseWithGrouping(java.lang.Math.round(paise), grouping, showPlus)
    }

    fun formatPaise(paise: Long, showPlus: Boolean = false, grouping: NumberGrouping? = null): String =
        formatPaiseWithGrouping(paise, resolve(grouping), showPlus)

    fun formatPaise(paise: Double, showPlus: Boolean = false, grouping: NumberGrouping? = null): String {
        if (!paise.isFinite()) return "₹0"
        return formatPaiseWithGrouping(paise, resolve(grouping), showPlus)
    }

    fun formatPaiseWhole(paise: Long, showPlus: Boolean = false, grouping: NumberGrouping? = null): String {
        val abs = safeAbsPaise(paise)
        val rupeesRounded = (abs / 100L) + if (abs % 100L >= 50L) 1L else 0L
        val neg = paise < 0L && rupeesRounded > 0L
        val prefix = if (neg) "-₹" else if (showPlus && rupeesRounded > 0L) "+₹" else "₹"
        return "$prefix${grouped(rupeesRounded, resolve(grouping))}"
    }

    fun formatPaiseWhole(paise: Double, showPlus: Boolean = false, grouping: NumberGrouping? = null): String {
        if (!paise.isFinite()) return "₹0"
        return formatPaiseWhole(java.lang.Math.round(paise), showPlus, grouping)
    }

    fun splitRupeeParts(paise: Long, grouping: NumberGrouping? = null): RupeeParts {
        val neg = paise < 0
        val abs = safeAbsPaise(paise)
        val rupees = abs / 100
        val rem = (abs % 100).toString().padStart(2, '0')
        return RupeeParts("${if (neg) "-₹" else "₹"}${grouped(rupees, resolve(grouping))}", ".$rem")
    }

    fun splitRupeeParts(paise: Double, grouping: NumberGrouping? = null): RupeeParts {
        if (!paise.isFinite()) return RupeeParts("₹0", ".00")
        return splitRupeeParts(java.lang.Math.round(paise), grouping)
    }

    fun parseRupeesToPaise(input: String): Long? {
        val s = input.trim().replace(",", "")
        if (s.isEmpty() || s.startsWith("-") || !Regex("^\\d+(?:\\.\\d{1,2})?$").matches(s)) return null
        val parts = s.split(".")
        // Cheap pre-check: 17+ significant digits is already > MAX_SAFE, and
        // BigInteger on a huge digit run is a CPU sink on untrusted CSV cells.
        val intDigits = parts[0].trimStart('0').ifEmpty { "0" }
        if (intDigits.length > 16) return null
        val intVal = try { BigInteger(intDigits) } catch (_: Exception) { return null }
        if (intVal > maxSafe) return null
        val frac = if (parts.size > 1) parts[1] else ""
        val p1 = if (frac.isNotEmpty()) (frac[0] - '0') else 0
        val p2 = if (frac.length > 1) (frac[1] - '0') else 0
        val paise = intVal.multiply(BigInteger.valueOf(100)).add(BigInteger.valueOf((p1 * 10 + p2).toLong()))
        return if (paise > maxSafe) null else paise.toLong()
    }

    fun parseSignedRupeesToPaise(input: String): Long? {
        val s = input.trim().replace(",", "")
        if (s.isEmpty()) return null
        val neg = s.startsWith("-")
        val body = if (neg || s.startsWith("+")) s.substring(1) else s
        val unsigned = parseRupeesToPaise(body) ?: return null
        if (unsigned == 0L) return 0L
        return if (neg) -unsigned else unsigned
    }
}

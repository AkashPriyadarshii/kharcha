package io.kharcha.logic

import java.text.Collator
import java.util.Locale

data class AccountIdentityInput(val bank: String? = null, val mask: String? = null)
data class ParsedAccountKey(val bank: String, val mask: String)
data class AccountHintTx(
    val bank: String? = null, val mask: String? = null,
    val timestampMs: Long? = null, val isDeleted: Boolean? = null,
)
data class AccountHint(
    val key: String, val bank: String, val mask: String,
    val txCount: Int, val lastSeenMs: Long,
)

internal object JsCompat {
    const val MAX_SAFE_LONG: Long = 9007199254740991L

    fun isJsWhitespace(c: Char): Boolean = when (c) {
        ' ', '\t', '\n', '\u000B', '\u000C', '\r', '\u00A0', '\u1680',
        '\u2028', '\u2029', '\u202F', '\u205F', '\u3000', '\uFEFF',
        -> true
        else -> c in '\u2000'..'\u200A'
    }

    fun trimJs(s: String): String {
        var start = 0
        var end = s.length
        while (start < end && isJsWhitespace(s[start])) start++
        while (end > start && isJsWhitespace(s[end - 1])) end--
        return s.substring(start, end)
    }

    fun collapseWhitespace(s: String): String {
        val sb = StringBuilder()
        var inRun = false
        for (c in s) {
            if (isJsWhitespace(c)) {
                if (!inRun) sb.append(' ')
                inRun = true
            } else {
                sb.append(c)
                inRun = false
            }
        }
        return sb.toString()
    }

    fun normalizeSpaced(s: String): String =
        collapseWhitespace(trimJs(s).lowercase(Locale.ROOT))

    private val collatorLocal = ThreadLocal.withInitial { Collator.getInstance(Locale.US) }

    fun localeCompare(a: String, b: String): Int =
        collatorLocal.get().compare(a, b)

    fun jsStringValue(v: Any?): String = when (v) {
        null -> "null"
        is String -> v
        is Boolean -> v.toString()
        is Double -> if (v.isFinite() && v % 1.0 == 0.0 && kotlin.math.abs(v) <= 9007199254740991.0) {
            v.toLong().toString()
        } else {
            v.toString()
        }
        is Float -> jsStringValue(v.toDouble())
        is Number -> v.toString()
        else -> v.toString()
    }
}

object AccountKey {
    fun normalizeBankName(raw: String?): String {
        if (raw == null) return ""
        val sb = StringBuilder()
        for (ch in raw) {
            val code = ch.code
            val isWhitespaceControl = code in 9..13
            val isControl = code <= 31 || code in 127..159
            if (!isControl || isWhitespaceControl) sb.append(ch)
        }
        return JsCompat.trimJs(JsCompat.collapseWhitespace(sb.toString().lowercase(Locale.ROOT)))
    }

    fun normalizeMask(raw: String?): String {
        if (raw == null) return ""
        val digits = raw.filter { it in '0'..'9' }
        return if (digits.length > 4) digits.takeLast(4) else digits
    }

    private fun escapeBankSegment(bank: String): String =
        bank.replace("%", "%25").replace("|", "%7C")

    fun accountKeyFor(input: AccountIdentityInput?): String? {
        if (input == null) return null
        val bank = normalizeBankName(input.bank)
        val mask = normalizeMask(input.mask)
        if (bank.isEmpty() && mask.isEmpty()) return null
        return "${escapeBankSegment(bank)}|$mask"
    }

    fun parseAccountKey(key: String?): ParsedAccountKey? {
        if (key.isNullOrEmpty()) return null
        val sep = key.indexOf('|')
        if (sep < 0 || key.indexOf('|', sep + 1) >= 0) return null
        val rawBank = key.slice(0 until sep)
        val mask = key.substring(sep + 1)
        if (!Regex("[0-9]{0,4}").matches(mask)) return null
        var i = 0
        while (i < rawBank.length) {
            if (rawBank[i] == '%') {
                val ok = i + 2 < rawBank.length + 1 && i + 2 <= rawBank.length - 1 &&
                    (rawBank.substring(i + 1, i + 3) == "25" ||
                        rawBank.substring(i + 1, i + 3).equals("7C", ignoreCase = true))
                if (!ok) return null
                i += 3
            } else {
                i++
            }
        }
        val unescaped = rawBank.replace(Regex("%7[Cc]"), "|").replace("%25", "%")
        val bank = normalizeBankName(unescaped)
        if (bank.isEmpty() && mask.isEmpty()) return null
        return ParsedAccountKey(bank, mask)
    }

    fun accountHintsFromTxs(txs: List<AccountHintTx>): List<AccountHint> {
        val byKey = LinkedHashMap<String, AccountHint>()
        for (tx in txs) {
            if (tx.isDeleted == true) continue
            val key = accountKeyFor(AccountIdentityInput(tx.bank, tx.mask)) ?: continue
            val ts = tx.timestampMs?.takeIf { it >= 0L } ?: 0L
            val prev = byKey[key]
            byKey[key] = if (prev == null) {
                AccountHint(key, normalizeBankName(tx.bank), normalizeMask(tx.mask), 1, ts)
            } else {
                prev.copy(txCount = prev.txCount + 1, lastSeenMs = maxOf(prev.lastSeenMs, ts))
            }
        }
        return byKey.values.sortedWith(
            compareByDescending<AccountHint> { it.lastSeenMs }.thenBy { it.key },
        )
    }
}

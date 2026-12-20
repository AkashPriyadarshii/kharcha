package io.kharcha.logic

/**
 * Masks sensitive tokens in raw bank/UPI SMS messages before generating a
 * support or teach report: OTPs, UPI/UTR/RRN refs, card masks, and 4+ digit
 * account numbers, while preserving currency amounts and dates.
 *
 * Ported mechanically from ~/kharcha/src/utils/smsTeach.ts. Behavioral traps
 * preserved on purpose:
 * - `String.trim()` / regex `\s` use JS whitespace (includes NBSP, U+2028,
 *   U+FEFF, ...), so [WS] spells the set out explicitly; Java's default `\s`
 *   is only ASCII [ \t\n\x0B\f\r]. Trim itself goes through [JsCompat.trimJs].
 * - `\d` is ASCII [0-9] in JS (no `u` flag), hence explicit [0-9] classes.
 * - `\b` is ASCII-word-based in JS; Java's default `\b` matches it (verified).
 * - `/i` without `u` does ASCII-only folding here; Kotlin IGNORE_CASE maps to
 *   Pattern.CASE_INSENSITIVE (no UNICODE_CASE), matching the oracle.
 * - Rules run in order and later rules see earlier replacements; a keyword
 *   separator capture, when present, is kept verbatim (otherwise one space).
 */
object SmsTeach {
    /** JS `\s`: [\t\n\v\f\r \u00a0\u1680\u2000-\u200a\u2028\u2029\u202f\u205f\u3000\ufeff]. */
    private const val WS =
        """[\t\n\u000B\u000C\r \u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000\uFEFF]"""

    // 1. Mask OTPs (4-8 digits following OTP / verification code keywords).
    private val OTP = Regex(
        """\b(otp|one(?:$WS|-)*time(?:$WS|-)*password|verification$WS*code|passcode)\b($WS*(?:is|:|-))?$WS*[0-9]{4,8}\b""",
        RegexOption.IGNORE_CASE,
    )

    // 2. Mask UPI VPAs (e.g. zomato@okaxis, 9876543210@ybl).
    private val VPA = Regex("""[a-z0-9._%+-]+@[a-z0-9.-]+""", RegexOption.IGNORE_CASE)

    // 3. Mask UPI refs / UTR / RRN / Ref No / Txn ID (including hyphenated IDs).
    private val UPI_REF = Regex(
        """\b(upi$WS*ref(?:$WS*no\.?)?|utr(?:$WS*no\.?)?|rrn|ref(?:$WS*no\.?)?|txn$WS*id)\b($WS*(?:is|:|-|\.))?$WS*[A-Z0-9][A-Z0-9-]{4,28}[A-Z0-9]\b""",
        RegexOption.IGNORE_CASE,
    )
    private val UPI_SLASH = Regex(
        """\bUPI/[A-Z0-9][A-Z0-9-]{4,28}[A-Z0-9]\b""",
        RegexOption.IGNORE_CASE,
    )

    // 4. Mask card numbers / card masks ("Card ending 9876", "Card XXXX5512",
    //    "XX1234", "****1234").
    private val CARD = Regex(
        """\b(card(?:$WS+(?:ending(?:$WS+in)?|no\.?|number))?)$WS*(?:[xX*]+$WS*-?$WS*)?[0-9]{3,4}\b""",
        RegexOption.IGNORE_CASE,
    )
    private val STAR_MASK = Regex("""(?<![A-Za-z0-9])[xX*]{2,}$WS*-?$WS*[0-9]{4}\b""")

    // 5. Mask account numbers with A/c / Ac / Acct / Account prefix
    //    (including X123).
    private val ACCOUNT = Regex(
        """\b(a/c|acct|account|ac)($WS*(?:no\.?|number))?($WS*(?:is|:|-))?$WS*(?:[xX*]+$WS*-?$WS*[0-9]{3,18}|[0-9]{4,18})\b""",
        RegexOption.IGNORE_CASE,
    )

    // 6. Mask Avl Bal / Available Balance / Avl Limit / Credit Limit amounts.
    private val BALANCE = Regex(
        """\b((?:avl\.?|available)$WS*(?:bal(?:ance)?|limit)|credit$WS*limit)\b($WS*(?:is|:|-))?$WS*(?:(?:Rs\.?|INR|₹)$WS*)?[0-9,]+(?:\.[0-9]{1,2})?""",
        RegexOption.IGNORE_CASE,
    )

    // 7. Mask any remaining standalone 4+ digit numbers while preserving
    //    currency amounts and dates (capturing group 1 = bare digits only).
    private val REMAINING_DIGITS = Regex(
        """(?:(?:Rs\.?|INR|₹)$WS*[0-9,]+(?:\.[0-9]{1,2})?|\b[0-9]{1,2}[-/][0-9]{1,2}[-/][0-9]{2,4}\b|\b[0-9]{4}[-/][0-9]{1,2}[-/][0-9]{1,2}\b)|(\b[0-9]{4,}\b)""",
        RegexOption.IGNORE_CASE,
    )

    fun redactSensitiveSms(rawBody: String): String {
        val trimmed = JsCompat.trimJs(rawBody)
        if (trimmed.isEmpty()) return ""

        var out = trimmed

        out = OTP.replace(out) { m ->
            val kw = m.groupValues[1]
            val sep = m.groupValues[2].ifEmpty { " " }
            "$kw$sep[OTP]"
        }

        out = VPA.replace(out, "[VPA]")

        out = UPI_REF.replace(out) { m ->
            val label = m.groupValues[1]
            val sep = m.groupValues[2].ifEmpty { " " }
            "$label$sep[UPI_REF]"
        }
        out = UPI_SLASH.replace(out, "UPI/[UPI_REF]")

        out = CARD.replace(out) { m -> "${m.groupValues[1]} [CARD]" }
        out = STAR_MASK.replace(out, "[CARD]")

        out = ACCOUNT.replace(out) { m ->
            val prefix = m.groupValues[1]
            val noPart = m.groupValues[2]
            val sep = m.groupValues[3].ifEmpty { " " }
            "$prefix$noPart$sep[ACCOUNT]"
        }

        out = BALANCE.replace(out) { m ->
            val label = m.groupValues[1]
            val sep = m.groupValues[2].ifEmpty { " " }
            "$label$sep[BALANCE]"
        }

        out = REMAINING_DIGITS.replace(out) { m ->
            if (m.groupValues[1].isNotEmpty()) "[REDACTED]" else m.value
        }

        return out
    }
}

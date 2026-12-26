package io.kharcha.logic

private const val EDIT_MAX_SAFE_PAISE = 9_007_199_254_740_991L // JS Number.MAX_SAFE_INTEGER

/**
 * Amount editing for the transaction editor (pure). The editor works in
 * rupees text; the store works in paise. An edit is valid only as a
 * positive whole number of paise above zero — anything else (blank, zero,
 * negative, garbage, unsafe magnitude) parses to null and is rejected
 * inline before any save is attempted.
 */
fun parseEditAmountPaise(input: Any?): Long? {
    if (input !is String) return null
    val paise = Money.parseRupeesToPaise(input) ?: return null
    if (paise !in 1L..EDIT_MAX_SAFE_PAISE) return null
    return paise
}

/**
 * Seeds the editor input from stored paise (integer arithmetic only, no
 * float rounding): whole rupees plain, fraction trimmed (420.50 -> "420.5").
 * Non-positive / out-of-safe-range paise seed an empty input.
 */
fun formatEditAmountPaise(paise: Long): String {
    if (paise !in 1L..EDIT_MAX_SAFE_PAISE) return ""
    val rupees = paise / 100L
    val frac = paise % 100L
    if (frac == 0L) return rupees.toString()
    val fracText = if (frac % 10L == 0L) (frac / 10L).toString() else frac.toString().padStart(2, '0')
    return "$rupees.$fracText"
}

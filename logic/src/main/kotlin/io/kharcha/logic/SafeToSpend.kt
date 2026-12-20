package io.kharcha.logic

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val SAFE_PAISE_MAX = 9_007_199_254_740_991L // JS Number.MAX_SAFE_INTEGER
private const val SAFE_PAISE_MIN = -9_007_199_254_740_991L // JS Number.MIN_SAFE_INTEGER
private const val MAX_JS_DATE_MS = 8_640_000_000_000_000L

enum class SafeToSpendCap { BALANCE, BILLS, LIMIT }

enum class SafeToSpendLineKind { ACCOUNT, BILL, CAP, TOTAL }

data class SafeToSpendLiteInput(
    val derivedTotalPaise: Long?,
    val billsDuePaise: Long?,
    val monthlyLimitRemainingPaise: Long?,
)

data class SafeToSpendLite(
    val amountPaise: Long,
    val cappedBy: SafeToSpendCap,
    val partial: Boolean,
)

data class SafeToSpendAccountLineInput(
    val label: String?,
    val derivedBalancePaise: Long?,
    val included: Boolean,
    val excludeReason: String? = null,
)

data class SafeToSpendBillLineInput(
    val label: String?,
    val amountPaise: Long?,
    val dueMs: Long?,
)

data class SafeToSpendBreakdownInput(
    val derivedTotalPaise: Long?,
    val billsDuePaise: Long?,
    val monthlyLimitRemainingPaise: Long?,
    val accountLines: List<SafeToSpendAccountLineInput?>? = null,
    val billLines: List<SafeToSpendBillLineInput?>? = null,
)

data class SafeToSpendBreakdownLine(
    val kind: SafeToSpendLineKind,
    val label: String,
    val amountPaise: Long?,
    val note: String? = null,
)

data class SafeToSpendBreakdown(
    val amountPaise: Long,
    val cappedBy: SafeToSpendCap,
    val partial: Boolean,
    val lines: List<SafeToSpendBreakdownLine>,
)

private fun isSafePaise(value: Long?): Boolean =
    value != null && value in SAFE_PAISE_MIN..SAFE_PAISE_MAX

// JS `value.trim()` semantics: Kotlin isBlank() disagrees for NBSP/BOM,
// which JS trims but Java's Char.isWhitespace does not.
private fun hasJsContent(value: String?): Boolean =
    value != null && JsCompat.trimJs(value).isNotEmpty()

private fun lineLabel(value: String?, fallback: String): String =
    if (hasJsContent(value)) value!! else fallback

// java.time formats in the proleptic Gregorian calendar, like JS Date.
// SimpleDateFormat's GregorianCalendar switches to Julian before 1582, so a
// valid extreme dueMs (down to -8.64e15) would render a different day/month.
private val SHORT_DATE_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("en-IN"))

private fun formatShortDateIn(dueMs: Long): String =
    SHORT_DATE_FORMAT.format(Instant.ofEpochMilli(dueMs).atZone(ZoneId.systemDefault()).toLocalDate())

fun computeSafeToSpendLite(input: SafeToSpendLiteInput?): SafeToSpendLite? {
    if (input == null) return null
    val derivedTotal = input.derivedTotalPaise ?: return null
    if (!isSafePaise(derivedTotal)) return null

    var partial = false
    val billsDue = if (isSafePaise(input.billsDuePaise) && input.billsDuePaise!! >= 0L) {
        input.billsDuePaise
    } else {
        partial = true
        0L
    }

    val base = try {
        Math.subtractExact(derivedTotal, billsDue)
    } catch (_: ArithmeticException) {
        return null
    }
    if (!isSafePaise(base)) return null

    if (derivedTotal < 0L) {
        return SafeToSpendLite(amountPaise = 0L, cappedBy = SafeToSpendCap.BALANCE, partial = partial)
    }

    val limit = if (isSafePaise(input.monthlyLimitRemainingPaise)) input.monthlyLimitRemainingPaise else null

    if (limit != null && limit < 0L) {
        return SafeToSpendLite(amountPaise = 0L, cappedBy = SafeToSpendCap.LIMIT, partial = partial)
    }

    if (base < 0L) {
        return SafeToSpendLite(amountPaise = 0L, cappedBy = SafeToSpendCap.BILLS, partial = partial)
    }

    if (limit != null && limit < base) {
        return SafeToSpendLite(amountPaise = limit, cappedBy = SafeToSpendCap.LIMIT, partial = partial)
    }

    return if (billsDue > 0L) {
        SafeToSpendLite(amountPaise = base, cappedBy = SafeToSpendCap.BILLS, partial = partial)
    } else {
        SafeToSpendLite(amountPaise = base, cappedBy = SafeToSpendCap.BALANCE, partial = partial)
    }
}

fun computeSafeToSpendBreakdown(input: SafeToSpendBreakdownInput?): SafeToSpendBreakdown? {
    if (input == null) return null
    val lite = computeSafeToSpendLite(
        SafeToSpendLiteInput(
            derivedTotalPaise = input.derivedTotalPaise,
            billsDuePaise = input.billsDuePaise,
            monthlyLimitRemainingPaise = input.monthlyLimitRemainingPaise,
        ),
    ) ?: return null

    val lines = mutableListOf<SafeToSpendBreakdownLine>()

    input.accountLines?.forEach { entry ->
        if (entry == null) return@forEach
        val derived = if (isSafePaise(entry.derivedBalancePaise)) entry.derivedBalancePaise else null
        val label = lineLabel(entry.label, "Account")
        if (entry.included) {
            lines.add(SafeToSpendBreakdownLine(kind = SafeToSpendLineKind.ACCOUNT, label = label, amountPaise = derived))
        } else {
            val reason = if (hasJsContent(entry.excludeReason)) entry.excludeReason!! else "Not counted"
            lines.add(
                SafeToSpendBreakdownLine(
                    kind = SafeToSpendLineKind.ACCOUNT,
                    label = label,
                    amountPaise = derived,
                    note = reason,
                ),
            )
        }
    }

    input.billLines?.let { billLines ->
        val valid = billLines.filterNotNull().filter { entry ->
            isSafePaise(entry.amountPaise) &&
                entry.dueMs != null &&
                entry.dueMs in -MAX_JS_DATE_MS..MAX_JS_DATE_MS
        }
        val sorted = valid.sortedBy { it.dueMs!! }
        for (entry in sorted) {
            lines.add(
                SafeToSpendBreakdownLine(
                    kind = SafeToSpendLineKind.BILL,
                    label = lineLabel(entry.label, "Bill"),
                    amountPaise = entry.amountPaise!!,
                    note = formatShortDateIn(entry.dueMs!!),
                ),
            )
        }
    }

    val limit = if (isSafePaise(input.monthlyLimitRemainingPaise)) input.monthlyLimitRemainingPaise else null
    if (limit != null) {
        val billsDue = if (isSafePaise(input.billsDuePaise) && input.billsDuePaise!! >= 0L) {
            input.billsDuePaise
        } else {
            0L
        }
        val base = input.derivedTotalPaise!! - billsDue
        val note = when {
            lite.cappedBy == SafeToSpendCap.LIMIT -> "Limiting"
            base < 0L -> "Overdrawn before limit"
            else -> "Not limiting"
        }
        lines.add(
            SafeToSpendBreakdownLine(
                kind = SafeToSpendLineKind.CAP,
                label = "Monthly limit remaining",
                amountPaise = limit,
                note = note,
            ),
        )
    }

    lines.add(
        SafeToSpendBreakdownLine(
            kind = SafeToSpendLineKind.TOTAL,
            label = "Safe to spend",
            amountPaise = lite.amountPaise,
        ),
    )

    return SafeToSpendBreakdown(
        amountPaise = lite.amountPaise,
        cappedBy = lite.cappedBy,
        partial = lite.partial,
        lines = lines,
    )
}

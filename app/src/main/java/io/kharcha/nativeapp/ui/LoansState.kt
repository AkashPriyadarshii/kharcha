package io.kharcha.nativeapp.ui

import io.kharcha.data.LOAN_LENDER_MAX_LENGTH
import io.kharcha.data.LOAN_NAME_MAX_LENGTH
import io.kharcha.data.Loan
import io.kharcha.data.MAX_LOAN_ANNUAL_RATE_BP
import io.kharcha.data.MAX_LOAN_PAISE
import io.kharcha.data.MAX_LOAN_TENURE_MONTHS
import io.kharcha.data.sanitizeLoan
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId

/**
 * Pure math and form rules for the loans screen. No Compose imports, so every
 * rule is JVM-unit-testable; persistence lives in
 * [io.kharcha.data.LoanStore] and rendering in [LoansScreen].
 *
 * Amortization is integer paise:
 * - monthly interest = half-up(balance * rateBp / 120000), i.e. the annual
 *   basis-point rate divided by 12 and by 10000;
 * - the EMI is the standard annuity formula `P*r / (1 - (1+r)^-n)` rounded
 *   half-up once (`BigDecimal` with `DECIMAL128` is used only for this scalar;
 *   the schedule itself is all Long arithmetic);
 * - each installment is the EMI, and the LAST installment is
 *   `remaining principal + interest`, so the schedule always repays exactly
 *   [Loan.principalPaise] and `sum(payments) == principal + sum(interest)`.
 *
 * Honest limits: rounding means the last installment can differ noticeably
 * from the EMI (a half-up EMI may under-amortize by a few paise a month);
 * [Loan.paidMonths] is a count with no per-payment dates or amounts; due dates
 * are the start date plus N calendar months with no holiday calendar; and a
 * stored EMI that does not even cover interest falls back to
 * `interest + remaining principal` for that installment so the schedule still
 * terminates instead of growing forever.
 */

// ---- EMI and schedule ----

private const val MONTHLY_RATE_DENOMINATOR: Long = 120_000L // 12 months * 10000 bp

/** Integer half-up division for a non-negative denominator; used for interest. */
private fun halfUpDiv(numerator: Long, denominator: Long): Long {
    if (denominator <= 0L) return 0L
    return if (numerator >= 0L) {
        (numerator + denominator / 2L) / denominator
    } else {
        -((-numerator + denominator / 2L) / denominator)
    }
}

/**
 * Standard annuity EMI in paise, half-up. Zero interest splits the principal
 * evenly (last installment absorbs the remainder). The result is always at
 * least 1 paise and at most [MAX_LOAN_PAISE].
 */
fun computeLoanEmiPaise(principalPaise: Long, annualRateBp: Int, tenureMonths: Int): Long {
    val principal = principalPaise.coerceIn(1L, MAX_LOAN_PAISE)
    val tenure = tenureMonths.coerceIn(1, MAX_LOAN_TENURE_MONTHS)
    val rateBp = annualRateBp.coerceIn(0, MAX_LOAN_ANNUAL_RATE_BP)
    if (rateBp == 0) return maxOf(1L, halfUpDiv(principal, tenure.toLong()))
    val mc = java.math.MathContext.DECIMAL128
    val monthlyRate = BigDecimal.valueOf(rateBp.toLong())
        .divide(BigDecimal.valueOf(MONTHLY_RATE_DENOMINATOR), mc)
    val onePlusRate = BigDecimal.ONE.add(monthlyRate, mc)
    val discount = BigDecimal.ONE.divide(onePlusRate.pow(tenure, mc), mc)
    val factor = BigDecimal.ONE.subtract(discount, mc)
    if (factor.signum() <= 0) return principal
    val exact = BigDecimal.valueOf(principal)
        .multiply(monthlyRate, mc)
        .divide(factor, mc)
    val maxLoan = BigDecimal.valueOf(MAX_LOAN_PAISE)
    if (exact >= maxLoan) return MAX_LOAN_PAISE
    return exact.setScale(0, RoundingMode.HALF_UP).toLong().coerceIn(1L, MAX_LOAN_PAISE)
}

/** The EMI actually charged: the stored one when usable, else the computed one. */
fun effectiveEmiPaise(loan: Loan): Long {
    val stored = loan.emiPaise
    if (stored != null && stored > 0L) return minOf(stored, MAX_LOAN_PAISE)
    return computeLoanEmiPaise(loan.principalPaise, loan.annualRateBp, loan.tenureMonths)
}

/**
 * One amortization row. [balancePaise] is what is left AFTER [paymentPaise];
 * [number] is 1-based and equals the month index.
 */
data class LoanInstallment(
    val number: Int,
    val paymentPaise: Long,
    val interestPaise: Long,
    val principalPaise: Long,
    val balancePaise: Long,
)

/** Full schedule for the loan's tenure (rows after an early payoff are zero). */
fun loanSchedule(loan: Loan): List<LoanInstallment> {
    val tenure = loan.tenureMonths.coerceIn(1, MAX_LOAN_TENURE_MONTHS)
    val rateBp = loan.annualRateBp.coerceIn(0, MAX_LOAN_ANNUAL_RATE_BP).toLong()
    val emi = effectiveEmiPaise(loan)
    var balance = loan.principalPaise.coerceIn(1L, MAX_LOAN_PAISE)
    val rows = ArrayList<LoanInstallment>(tenure)
    for (month in 1..tenure) {
        if (balance == 0L) {
            rows.add(LoanInstallment(month, 0L, 0L, 0L, 0L))
            continue
        }
        val interest = halfUpDiv(balance * rateBp, MONTHLY_RATE_DENOMINATOR)
        var payment: Long
        var principalPart: Long
        if (month == tenure) {
            principalPart = balance
            payment = principalPart + interest
        } else {
            payment = minOf(emi, balance + interest)
            principalPart = payment - interest
            if (principalPart <= 0L) {
                // A stored EMI below the monthly interest cannot amortize;
                // repay the rest now rather than loop with a growing balance.
                principalPart = balance
                payment = principalPart + interest
            }
        }
        balance -= principalPart
        rows.add(LoanInstallment(month, payment, interest, principalPart, balance))
    }
    return rows
}

/** Sums over the whole schedule; principal always equals the loan principal. */
data class LoanScheduleTotals(
    val paymentPaise: Long,
    val interestPaise: Long,
    val principalPaise: Long,
)

fun loanScheduleTotals(loan: Loan): LoanScheduleTotals {
    var payment = 0L
    var interest = 0L
    var principal = 0L
    for (row in loanSchedule(loan)) {
        payment += row.paymentPaise
        interest += row.interestPaise
        principal += row.principalPaise
    }
    return LoanScheduleTotals(payment, interest, principal)
}

/** First month after which the balance is zero (tenure when never early). */
fun loanPayoffMonths(loan: Loan): Int =
    loanSchedule(loan).firstOrNull { it.balancePaise == 0L }?.number
        ?: loan.tenureMonths.coerceIn(1, MAX_LOAN_TENURE_MONTHS)

/**
 * The installments that actually carry money, i.e. the schedule truncated at
 * [loanPayoffMonths]. For a normally amortizing loan this is the whole tenure;
 * an overpaying stored EMI pays off early and the zero tail is hidden.
 */
fun loanInstallments(loan: Loan): List<LoanInstallment> =
    loanSchedule(loan).take(loanPayoffMonths(loan))

/** Outstanding principal after the already-paid installments. */
fun remainingBalancePaise(loan: Loan): Long {
    val tenure = loan.tenureMonths.coerceIn(1, MAX_LOAN_TENURE_MONTHS)
    val paid = loan.paidMonths.coerceIn(0, tenure)
    if (paid == 0) return loan.principalPaise.coerceIn(0L, MAX_LOAN_PAISE)
    return loanSchedule(loan).getOrNull(paid - 1)?.balancePaise ?: 0L
}

/** The next unpaid installment, or null when the loan is fully paid. */
fun nextInstallment(loan: Loan): LoanInstallment? {
    val paid = loan.paidMonths.coerceAtLeast(0)
    return loanInstallments(loan).getOrNull(paid)
}

fun loanIsFullyPaid(loan: Loan): Boolean =
    loan.paidMonths >= loanPayoffMonths(loan)

/** Paid installments over the payoff schedule, clamped to 0..1 for progress bars. */
fun loanProgressFraction(loan: Loan): Float {
    val payoff = loanPayoffMonths(loan).coerceAtLeast(1)
    return (loan.paidMonths.coerceIn(0, payoff).toFloat() / payoff.toFloat()).coerceIn(0f, 1f)
}

// ---- Paid-installment tracking ----

private fun updatePaidCount(loans: List<Loan>, id: String, delta: Int): List<Loan> {
    var changed = false
    val out = loans.map { loan ->
        if (loan.id != id) {
            loan
        } else {
            val cap = minOf(loan.tenureMonths.coerceIn(1, MAX_LOAN_TENURE_MONTHS), loanPayoffMonths(loan))
            val next = (loan.paidMonths + delta).coerceIn(0, cap)
            if (next == loan.paidMonths) {
                loan
            } else {
                changed = true
                loan.copy(paidMonths = next)
            }
        }
    }
    return if (changed) out else loans
}

/** Marks the next unpaid installment paid; a no-op at tenure/payoff or unknown id. */
fun markNextInstallmentPaid(loans: List<Loan>, id: String): List<Loan> =
    updatePaidCount(loans, id, 1)

/** Un-marks the most recently paid installment; a no-op at zero or unknown id. */
fun undoLastInstallmentPaid(loans: List<Loan>, id: String): List<Loan> =
    updatePaidCount(loans, id, -1)

// ---- List transitions ----

/**
 * Inserts or replaces one loan and re-sanitizes. A new loan goes to the front
 * so it survives the [io.kharcha.data.LOANS_MAX_ENTRIES] cap; an invalid loan
 * leaves the list untouched.
 */
fun upsertLoan(loans: List<Loan>, loan: Loan): List<Loan> {
    val clean = sanitizeLoan(loan) ?: return loans
    val index = loans.indexOfFirst { it.id == clean.id }
    val next = if (index >= 0) {
        loans.toMutableList().also { it[index] = clean }
    } else {
        listOf(clean) + loans
    }
    return io.kharcha.data.sanitizeLoans(next)
}

fun deleteLoan(loans: List<Loan>, id: String): List<Loan> = loans.filterNot { it.id == id }

/**
 * Archives or unarchives one loan. Returns the same list when the id is
 * unknown or already in the requested state, so callers can skip a write.
 * Archived loans stay in the list (grouped last by [sortedLoans]) and drop out
 * of the summary figures.
 */
fun setLoanArchived(loans: List<Loan>, id: String, archived: Boolean): List<Loan> {
    var changed = false
    val out = loans.map { loan ->
        if (loan.id == id && loan.archived != archived) {
            changed = true
            loan.copy(archived = archived)
        } else {
            loan
        }
    }
    return if (changed) out else loans
}

/** Display order: active loans newest first, archived ones last. */
fun sortedLoans(loans: List<Loan>): List<Loan> =
    loans.sortedWith(
        compareBy<Loan> { it.archived }
            .thenByDescending { it.createdAtMs }
            .thenBy { it.id },
    )

// ---- Due dates ----

/**
 * Due date of installment [installmentNumber] (1-based): the start date plus
 * that many calendar months, at the start of the local day. Months clamp at
 * month end (31 Jan + 1 month = 28/29 Feb) exactly like `LocalDate.plusMonths`.
 */
fun loanInstallmentDueMs(
    loan: Loan,
    installmentNumber: Int,
    zone: ZoneId = ZoneId.systemDefault(),
): Long {
    val months = installmentNumber.coerceAtLeast(1).toLong()
    val date = Instant.ofEpochMilli(loan.startMs.coerceAtLeast(0L))
        .atZone(zone)
        .toLocalDate()
        .plusMonths(months)
    return date.atStartOfDay(zone).toInstant().toEpochMilli()
}

/** Due date of the next unpaid installment (or the last one when fully paid). */
fun loanNextDueMs(loan: Loan, zone: ZoneId = ZoneId.systemDefault()): Long {
    val payoff = loanPayoffMonths(loan)
    val paid = loan.paidMonths.coerceIn(0, payoff)
    return loanInstallmentDueMs(loan, minOf(paid + 1, payoff), zone)
}

/** Short human label for the next due date, using the shared Plan date helpers. */
fun loanDueLabel(loan: Loan, nowMs: Long): String {
    if (loanIsFullyPaid(loan)) return "Fully paid"
    val dueMs = loanNextDueMs(loan)
    val diff = dayDiffFromToday(dueMs, startOfDayMs(nowMs))
    return when {
        diff < 0L -> "Overdue ${-diff}d"
        diff == 0L -> "Due today"
        diff <= 7L -> "Due in ${diff}d"
        else -> shortDateLabel(dueMs)
    }
}

// ---- Formatting ----

/** Basis points -> percent label, trailing zeros trimmed: 925 -> "9.25%". */
fun loanRatePercentText(annualRateBp: Int): String {
    val clean = annualRateBp.coerceIn(0, MAX_LOAN_ANNUAL_RATE_BP)
    val whole = clean / 100
    val frac = clean % 100
    return when {
        frac == 0 -> "$whole%"
        frac % 10 == 0 -> "$whole.${frac / 10}%"
        else -> "$whole.${frac.toString().padStart(2, '0')}%"
    }
}

/** Percent text for an editable rate field (no '%' suffix): 925 -> "9.25". */
fun loanRateInputText(annualRateBp: Int): String = loanRatePercentText(annualRateBp).removeSuffix("%")

// ---- Form ----

/** Digits and a single decimal point, capped so a rate field cannot grow unbounded. */
fun sanitizeLoanRateInput(raw: String): String {
    val filtered = raw.filter { it.isDigit() || it == '.' }
    val dot = filtered.indexOf('.')
    val single = if (dot < 0) {
        filtered
    } else {
        filtered.substring(0, dot + 1) + filtered.substring(dot + 1).replace(".", "")
    }
    return single.take(8)
}

/** Percent text -> basis points half-up; null when empty/malformed/above the cap. */
fun parseLoanRateBp(raw: String): Int? {
    val text = sanitizeLoanRateInput(raw)
    if (text.isEmpty() || text == ".") return null
    return try {
        val percent = BigDecimal(text)
        if (percent < BigDecimal.ZERO) return null
        val bp = percent.movePointRight(2).setScale(0, RoundingMode.HALF_UP)
        if (bp > BigDecimal.valueOf(MAX_LOAN_ANNUAL_RATE_BP.toLong())) null else bp.intValueExact()
    } catch (_: NumberFormatException) {
        null
    }
}

fun sanitizeLoanTenureInput(raw: String): String = raw.filter(Char::isDigit).take(3)

fun parseLoanTenureMonths(raw: String): Int? =
    raw.toIntOrNull()?.takeIf { it in 1..MAX_LOAN_TENURE_MONTHS }

/** Positive principal in paise, capped at [MAX_LOAN_PAISE]. */
fun parseLoanPrincipalPaise(raw: String): Long? =
    parseRupeesToPaise(raw)?.takeIf { it <= MAX_LOAN_PAISE }

/** Optional EMI override: blank is valid (computed), junk or over-cap is not. */
data class LoanEmiField(val paise: Long?, val valid: Boolean)

fun parseLoanEmiField(raw: String): LoanEmiField {
    if (raw.isBlank()) return LoanEmiField(null, true)
    val paise = parseRupeesToPaise(raw)?.takeIf { it <= MAX_LOAN_PAISE }
    return LoanEmiField(paise, paise != null)
}

data class LoanFormState(
    val name: String = "",
    val lender: String = "",
    val principalText: String = "",
    val rateText: String = "",
    val tenureText: String = "",
    val startDateText: String = "",
    val emiText: String = "",
)

/** Seeds the editor; a new loan starts today with empty money fields. */
fun seedLoanForm(loan: Loan?, nowMs: Long): LoanFormState = LoanFormState(
    name = loan?.name.orEmpty(),
    lender = loan?.lender.orEmpty(),
    principalText = loan?.let { planRupeesText(it.principalPaise) }.orEmpty(),
    rateText = loan?.let { loanRateInputText(it.annualRateBp) }.orEmpty(),
    tenureText = loan?.tenureMonths?.toString().orEmpty(),
    startDateText = dateKeyOfLocal(loan?.startMs ?: nowMs),
    emiText = loan?.emiPaise?.let { planRupeesText(it) }.orEmpty(),
)

/**
 * Validates the whole form and builds the loan, preserving id/created/paid
 * state from [base]. Returns null when any field is missing or malformed:
 * name [LOAN_NAME_MAX_LENGTH] or shorter, lender [LOAN_LENDER_MAX_LENGTH] or
 * shorter, principal in `1..MAX_LOAN_PAISE`, rate `0..MAX_LOAN_ANNUAL_RATE_BP`,
 * tenure in months, a real start date, and a blank-or-valid EMI override.
 * [newId] is supplied by the caller so ids stay collision-free.
 */
fun applyLoanForm(
    base: Loan?,
    form: LoanFormState,
    nowMs: Long,
    newId: String = "loan-$nowMs",
): Loan? {
    val name = form.name.trim()
    if (name.isEmpty() || name.length > LOAN_NAME_MAX_LENGTH) return null
    val lender = form.lender.trim()
    if (lender.length > LOAN_LENDER_MAX_LENGTH) return null
    val principal = parseLoanPrincipalPaise(form.principalText) ?: return null
    val rateBp = parseLoanRateBp(form.rateText) ?: return null
    val tenure = parseLoanTenureMonths(form.tenureText) ?: return null
    val startMs = parseDateKeyToMs(form.startDateText) ?: return null
    val emiField = parseLoanEmiField(form.emiText)
    if (!emiField.valid) return null
    return Loan(
        id = base?.id ?: newId,
        name = name,
        lender = lender.ifEmpty { null },
        principalPaise = principal,
        annualRateBp = rateBp,
        tenureMonths = tenure,
        startMs = startMs,
        emiPaise = emiField.paise ?: computeLoanEmiPaise(principal, rateBp, tenure),
        createdAtMs = base?.createdAtMs ?: nowMs.coerceAtLeast(0L),
        paidMonths = base?.paidMonths?.coerceIn(0, tenure) ?: 0,
        archived = base?.archived ?: false,
    )
}

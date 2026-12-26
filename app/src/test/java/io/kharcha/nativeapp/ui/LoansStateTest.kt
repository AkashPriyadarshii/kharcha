package io.kharcha.nativeapp.ui

import io.kharcha.data.Loan
import io.kharcha.data.LOAN_NAME_MAX_LENGTH
import io.kharcha.data.MAX_LOAN_TENURE_MONTHS
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LoansStateTest {

    private fun loan(
        id: String = "loan-1",
        name: String = "Car loan",
        principalPaise: Long = 100_000_000L,
        annualRateBp: Int = 1000,
        tenureMonths: Int = 12,
        startMs: Long = 1_700_000_000_000L,
        emiPaise: Long? = null,
        paidMonths: Int = 0,
        createdAtMs: Long = 1_000L,
    ): Loan = Loan(
        id = id,
        name = name,
        principalPaise = principalPaise,
        annualRateBp = annualRateBp,
        tenureMonths = tenureMonths,
        startMs = startMs,
        emiPaise = emiPaise,
        createdAtMs = createdAtMs,
        paidMonths = paidMonths,
    )

    // ---- EMI formula ----

    @Test
    fun emiMatchesKnownBankCaseForTenLakhAtTenPercentForTwelveMonths() {
        // ₹10,00,000 at 10% p.a. for 12 months: the standard annuity EMI is
        // ₹87,915.89 (8,791,589 paise), matching published EMI calculators.
        assertEquals(8_791_589L, computeLoanEmiPaise(100_000_000L, 1000, 12))
    }

    @Test
    fun emiIsMonotonicInRateAndFallsWithLongerTenure() {
        val atTen = computeLoanEmiPaise(10_000_000L, 1000, 24)
        val atTwelve = computeLoanEmiPaise(10_000_000L, 1200, 24)
        val longer = computeLoanEmiPaise(10_000_000L, 1000, 36)
        assertTrue(atTwelve > atTen)
        assertTrue(longer < atTen)
    }

    @Test
    fun zeroInterestSplitsPrincipalAcrossInstallments() {
        // 1,000 rupees over 3 months: 333.33 rounds to 33,333; the last row
        // absorbs the remainder so the split is exact.
        assertEquals(33_333L, computeLoanEmiPaise(100_000L, 0, 3))
        val rows = loanSchedule(loan(principalPaise = 100_000L, annualRateBp = 0, tenureMonths = 3))
        assertEquals(listOf(33_333L, 33_333L, 33_334L), rows.map { it.paymentPaise })
        assertEquals(listOf(0L, 0L, 0L), rows.map { it.interestPaise })
        assertEquals(100_000L, rows.sumOf { it.principalPaise })
    }

    // ---- schedule invariants ----

    @Test
    fun scheduleRepaysPrincipalExactlyAndSumsToPayments() {
        val cases = listOf(
            loan(),
            loan(principalPaise = 1L, tenureMonths = 3),
            loan(principalPaise = 500_000_000L, annualRateBp = 850, tenureMonths = 240),
            loan(principalPaise = 99_999L, annualRateBp = 0, tenureMonths = 7),
            // A stored EMI below the monthly interest must not loop forever.
            loan(emiPaise = 1L),
        )
        for (case in cases) {
            val totals = loanScheduleTotals(case)
            assertEquals(case.principalPaise, totals.principalPaise)
            assertEquals(totals.principalPaise + totals.interestPaise, totals.paymentPaise)
            assertEquals(0L, loanSchedule(case).last().balancePaise)
        }
    }

    @Test
    fun firstInstallmentSplitsInterestAndPrincipalOfTheKnownCase() {
        val first = loanSchedule(loan()).first()
        assertEquals(833_333L, first.interestPaise)
        assertEquals(8_791_589L - 833_333L, first.principalPaise)
        assertEquals(100_000_000L - 7_958_256L, first.balancePaise)
    }

    @Test
    fun lastInstallmentAbsorbsRounding() {
        val rows = loanSchedule(loan())
        val last = rows.last()
        assertEquals(8_791_586L, last.paymentPaise)
        assertNotEquals(effectiveEmiPaise(loan()), last.paymentPaise)
        // Its balance is exactly the previous balance, so nothing is lost.
        assertEquals(rows[rows.size - 2].balancePaise, last.principalPaise)
    }

    @Test
    fun storedEmiOverridesTheComputedOne() {
        val custom = loan(emiPaise = 9_000_000L)
        assertEquals(9_000_000L, effectiveEmiPaise(custom))
        assertEquals(9_000_000L, loanSchedule(custom).first().paymentPaise)
        assertEquals(
            computeLoanEmiPaise(custom.principalPaise, custom.annualRateBp, custom.tenureMonths),
            effectiveEmiPaise(custom.copy(emiPaise = null)),
        )
    }

    // ---- remaining balance ----

    @Test
    fun remainingBalanceDropsByPrincipalAfterEachPayment() {
        val fresh = loan()
        assertEquals(100_000_000L, remainingBalancePaise(fresh))
        assertEquals(92_041_744L, remainingBalancePaise(fresh.copy(paidMonths = 1)))
        assertEquals(59_539_984L, remainingBalancePaise(fresh.copy(paidMonths = 5)))
        assertEquals(0L, remainingBalancePaise(fresh.copy(paidMonths = 12)))
        // Out-of-range paid counts clamp to tenure instead of indexing past it.
        assertEquals(0L, remainingBalancePaise(fresh.copy(paidMonths = 99)))
    }

    // ---- paid tracking ----

    @Test
    fun markingInstallmentsPaidAdvancesNextDueAndBalance() {
        val loans = listOf(loan())
        var next = loans
        repeat(3) { next = markNextInstallmentPaid(next, "loan-1") }
        val tracked = next.single()
        assertEquals(3, tracked.paidMonths)
        assertEquals(remainingBalancePaise(loan(paidMonths = 3)), remainingBalancePaise(tracked))
        assertEquals(4, nextInstallment(tracked)?.number)
        assertEquals(loanInstallmentDueMs(tracked, 4), loanNextDueMs(tracked))
    }

    @Test
    fun markingStopsAtTheScheduleEndAndUndoStopsAtZero() {
        val loans = listOf(loan(tenureMonths = 2))
        var next = loans
        repeat(5) { next = markNextInstallmentPaid(next, "loan-1") }
        assertEquals(2, next.single().paidMonths)
        assertNull(nextInstallment(next.single()))
        assertTrue(loanIsFullyPaid(next.single()))

        next = undoLastInstallmentPaid(next, "loan-1")
        assertEquals(1, next.single().paidMonths)
        next = undoLastInstallmentPaid(next, "loan-1")
        assertEquals(0, next.single().paidMonths)
        assertSame(next, undoLastInstallmentPaid(next, "loan-1"))
        assertSame(next, markNextInstallmentPaid(next, "missing"))
    }

    @Test
    fun progressFractionIsPaidOverThePayoffSchedule() {
        assertEquals(0f, loanProgressFraction(loan(paidMonths = 0)), 0.0001f)
        assertEquals(0.5f, loanProgressFraction(loan(paidMonths = 6)), 0.0001f)
        assertEquals(1f, loanProgressFraction(loan(paidMonths = 99)), 0.0001f)
    }

    @Test
    fun overpayingEmiPaysOffEarlyAndProgressReachesOne() {
        val overpaid = loan(emiPaise = 60_000_000L)
        val payoff = loanPayoffMonths(overpaid)
        assertTrue(payoff < 12)
        var tracked = overpaid
        repeat(payoff) {
            tracked = markNextInstallmentPaid(listOf(tracked), "loan-1").single()
        }
        assertTrue(loanIsFullyPaid(tracked))
        assertEquals(1f, loanProgressFraction(tracked), 0.0001f)
        assertEquals(0L, remainingBalancePaise(tracked))
        assertNull(nextInstallment(tracked))
        assertEquals(listOf(tracked), markNextInstallmentPaid(listOf(tracked), "loan-1"))
    }

    // ---- list transitions ----

    @Test
    fun upsertReplacesExistingLoanAndPrependsNew() {
        val a = loan(id = "a", name = "Old")
        val b = loan(id = "b")
        val replaced = upsertLoan(listOf(a, b), a.copy(name = "New"))
        assertEquals(listOf("New", "Car loan"), replaced.map { it.name })
        val added = upsertLoan(listOf(a, b), loan(id = "c", name = "Third"))
        assertEquals(listOf("c", "a", "b"), added.map { it.id })
    }

    @Test
    fun upsertRejectsInvalidLoanAndDeleteRemovesOnlyTheTarget() {
        val loans = listOf(loan(id = "a"), loan(id = "b"))
        assertSame(loans, upsertLoan(loans, loan(id = "bad", principalPaise = 0L)))
        assertEquals(listOf("b"), deleteLoan(loans, "a").map { it.id })
        assertEquals(loans, deleteLoan(loans, "missing"))
    }

    @Test
    fun sortedLoansPutsActiveNewestFirstAndArchivedLast() {
        val old = loan(id = "old", createdAtMs = 100L)
        val new = loan(id = "new", createdAtMs = 300L)
        val archived = loan(id = "arch", createdAtMs = 500L).copy(archived = true)
        assertEquals(listOf("new", "old", "arch"), sortedLoans(listOf(old, archived, new)).map { it.id })
    }

    @Test
    fun archivingMovesLoanBehindActiveOnesAndUnarchiveRestoresIt() {
        val newer = loan(id = "newer", createdAtMs = 300L)
        val older = loan(id = "older", createdAtMs = 100L)
        val loans = listOf(newer, older)
        assertEquals(listOf("newer", "older"), sortedLoans(loans).map { it.id })

        val archived = setLoanArchived(loans, "newer", true)
        assertEquals(listOf("older", "newer"), sortedLoans(archived).map { it.id })
        assertTrue(archived.first { it.id == "newer" }.archived)

        val restored = setLoanArchived(archived, "newer", false)
        assertEquals(listOf("newer", "older"), sortedLoans(restored).map { it.id })
        assertEquals(false, restored.first { it.id == "newer" }.archived)
    }

    @Test
    fun archivingUnknownIdOrSameStateReturnsTheSameList() {
        val loans = listOf(loan(id = "a"))
        assertSame(loans, setLoanArchived(loans, "a", false))
        assertSame(loans, setLoanArchived(loans, "missing", true))
        val archived = setLoanArchived(loans, "a", true)
        assertSame(archived, setLoanArchived(archived, "a", true))
    }

    // ---- due dates ----

    @Test
    fun dueDateAddsCalendarMonthsAndClampsAtMonthEnd() {
        val start = LocalDate.of(2026, 1, 31).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val base = loan(startMs = start)
        assertEquals(
            LocalDate.of(2026, 2, 28),
            java.time.Instant.ofEpochMilli(loanInstallmentDueMs(base, 1, ZoneOffset.UTC))
                .atZone(ZoneOffset.UTC).toLocalDate(),
        )
        assertEquals(
            LocalDate.of(2026, 3, 31),
            java.time.Instant.ofEpochMilli(loanInstallmentDueMs(base, 2, ZoneOffset.UTC))
                .atZone(ZoneOffset.UTC).toLocalDate(),
        )
    }

    @Test
    fun dueLabelReadsFullyPaidOverdueTodayAndUpcoming() {
        val base = loan(startMs = 1_700_000_000_000L)
        assertEquals("Fully paid", loanDueLabel(base.copy(paidMonths = 12), nowMs = 1_700_000_000_000L))
        val due = loanNextDueMs(base)
        assertEquals("Overdue 2d", loanDueLabel(base, nowMs = due + 2 * PLAN_DAY_MS))
        assertEquals("Due today", loanDueLabel(base, nowMs = due))
        assertEquals("Due in 1d", loanDueLabel(base, nowMs = due - PLAN_DAY_MS))
    }

    // ---- formatting ----

    @Test
    fun rateLabelsTrimTrailingZeros() {
        assertEquals("10%", loanRatePercentText(1000))
        assertEquals("9.25%", loanRatePercentText(925))
        assertEquals("8.5%", loanRatePercentText(850))
        assertEquals("0%", loanRatePercentText(0))
        assertEquals("9.25", loanRateInputText(925))
    }

    // ---- form ----

    @Test
    fun formParsesRatePercentToBasisPointsHalfUp() {
        assertEquals(1000, parseLoanRateBp("10"))
        assertEquals(925, parseLoanRateBp("9.25"))
        assertEquals(1001, parseLoanRateBp("10.005"))
        assertEquals(0, parseLoanRateBp("0"))
        assertNull(parseLoanRateBp(""))
        assertNull(parseLoanRateBp("."))
        assertNull(parseLoanRateBp("1001"))
        // The field sanitizer keeps only the first dot, so this is "1.23".
        assertEquals(123, parseLoanRateBp("1.2.3"))
    }

    @Test
    fun validFormBuildsALoanAndSeedsRoundTrip() {
        val form = LoanFormState(
            name = "  Home loan  ",
            lender = "  SBI  ",
            principalText = "50,00,000",
            rateText = "8.5",
            tenureText = "240",
            startDateText = "2026-04-15",
            emiText = "",
        )
        val built = applyLoanForm(base = null, form = form, nowMs = 42L, newId = "loan-42-0")
        assertEquals("loan-42-0", built?.id)
        assertEquals("Home loan", built?.name)
        assertEquals("SBI", built?.lender)
        assertEquals(500_000_000L, built?.principalPaise)
        assertEquals(850, built?.annualRateBp)
        assertEquals(240, built?.tenureMonths)
        assertEquals(42L, built?.createdAtMs)
        assertEquals(computeLoanEmiPaise(500_000_000L, 850, 240), built?.emiPaise)

        val seeded = seedLoanForm(built, nowMs = 99L)
        val again = applyLoanForm(base = built, form = seeded, nowMs = 99L)
        assertEquals(built, again)
    }

    @Test
    fun invalidFormFieldsAreRejected() {
        val good = LoanFormState(
            name = "Loan",
            principalText = "1000",
            rateText = "10",
            tenureText = "12",
            startDateText = "2026-01-01",
        )
        assertNull(applyLoanForm(null, good.copy(name = "   "), 0L))
        assertNull(applyLoanForm(null, good.copy(name = "x".repeat(LOAN_NAME_MAX_LENGTH + 1)), 0L))
        assertNull(applyLoanForm(null, good.copy(principalText = ""), 0L))
        assertNull(applyLoanForm(null, good.copy(principalText = "0"), 0L))
        assertNull(applyLoanForm(null, good.copy(rateText = ""), 0L))
        assertNull(applyLoanForm(null, good.copy(tenureText = "0"), 0L))
        assertNull(applyLoanForm(null, good.copy(tenureText = "${MAX_LOAN_TENURE_MONTHS + 1}"), 0L))
        assertNull(applyLoanForm(null, good.copy(startDateText = "15-04-2026"), 0L))
        assertNull(applyLoanForm(null, good.copy(emiText = "abc"), 0L))
        assertEquals(95_000L, applyLoanForm(null, good.copy(emiText = "950"), 0L)?.emiPaise)
    }
}

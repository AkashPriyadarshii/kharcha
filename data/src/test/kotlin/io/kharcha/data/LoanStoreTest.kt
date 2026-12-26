package io.kharcha.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoanStoreTest {

    private val carLoan = Loan(
        id = "loan-1-0",
        name = "Car loan",
        lender = "HDFC Bank",
        principalPaise = 60_000_000L,
        annualRateBp = 925,
        tenureMonths = 60,
        startMs = 1_700_000_000_000L,
        emiPaise = 1_260_000L,
        createdAtMs = 1_700_000_100_000L,
        paidMonths = 7,
    )

    private val homeLoan = Loan(
        id = "loan-1-1",
        name = "Home loan",
        principalPaise = 500_000_000L,
        annualRateBp = 850,
        tenureMonths = 240,
        startMs = 1_700_000_000_000L,
    )

    // ---- parse / serialize round-trip ----

    @Test
    fun missingOrBlankPayloadYieldsEmptyList() {
        assertEquals(emptyList<Loan>(), parseLoans(null))
        assertEquals(emptyList<Loan>(), parseLoans(""))
        assertEquals(emptyList<Loan>(), parseLoans("   "))
    }

    @Test
    fun parseAndSerializeRoundTrip() {
        val loans = listOf(carLoan, homeLoan)
        val serialized = serializeLoans(loans)
        assertEquals(loans, parseLoans(serialized))
        // Parsing an already canonical payload is idempotent.
        assertEquals(serialized, serializeLoans(parseLoans(serialized)))
    }

    @Test
    fun separatorsInFreeTextAreEscapedAndSurviveRoundTrip() {
        val tricky = carLoan.copy(name = "Car | loan; 50%", lender = "Bank|A; 1%")
        val serialized = serializeLoans(listOf(tricky))
        assertTrue(serialized.contains("%7C"))
        assertTrue(serialized.contains("%3B"))
        assertTrue(serialized.contains("%25"))
        assertEquals(listOfNotNull(sanitizeLoan(tricky)), parseLoans(serialized))
    }

    // ---- junk sanitizer ----

    @Test
    fun junkRecordsAreDroppedWithoutFailingTheList() {
        val good = serializeLoans(listOf(carLoan))
        val raw = listOf(
            good,
            "only|three|fields",
            "id-2|Bad principal|Bank|abc|900|12|0||0|0|0",
            "id-3|Bad rate|Bank|100000|nope|12|0||0|0|0",
            "id-4|Bad tenure|Bank|100000|900|nope|0||0|0|0",
            "id-5|Zero principal|Bank|0|900|12|0||0|0|0",
            "|Missing id|Bank|100000|900|12|0||0|0|0",
            good, // duplicate id: first wins
        ).joinToString(";")
        assertEquals(listOf(carLoan), parseLoans(raw))
    }

    @Test
    fun principalRateAndTenureClampToBounds() {
        val clean = sanitizeLoan(
            carLoan.copy(
                principalPaise = Long.MAX_VALUE,
                annualRateBp = Int.MAX_VALUE,
                tenureMonths = Int.MAX_VALUE,
            ),
        )
        assertEquals(MAX_LOAN_PAISE, clean?.principalPaise)
        assertEquals(MAX_LOAN_ANNUAL_RATE_BP, clean?.annualRateBp)
        assertEquals(MAX_LOAN_TENURE_MONTHS, clean?.tenureMonths)

        val floor = sanitizeLoan(carLoan.copy(annualRateBp = -10, tenureMonths = 0))
        assertEquals(0, floor?.annualRateBp)
        assertEquals(1, floor?.tenureMonths)
    }

    @Test
    fun paidMonthsClampToTenureAndTimestampsClampToTheJsSafeBound() {
        assertEquals(60, sanitizeLoan(carLoan.copy(paidMonths = 999))?.paidMonths)
        assertEquals(0, sanitizeLoan(carLoan.copy(paidMonths = -4))?.paidMonths)
        assertEquals(
            MAX_LOAN_TIMESTAMP_MS,
            sanitizeLoan(carLoan.copy(startMs = Long.MAX_VALUE))?.startMs,
        )
        assertEquals(
            MAX_LOAN_TIMESTAMP_MS,
            sanitizeLoan(carLoan.copy(createdAtMs = Long.MAX_VALUE))?.createdAtMs,
        )
    }

    @Test
    fun badIdentityDropsTheRecordButBadLenderOnlyDropsThatField() {
        assertNull(sanitizeLoan(carLoan.copy(name = "   ")))
        assertNull(sanitizeLoan(carLoan.copy(name = "bad\u0000name")))
        assertNull(sanitizeLoan(carLoan.copy(id = "  ")))
        assertNull(sanitizeLoan(carLoan.copy(principalPaise = 0L)))
        val clean = sanitizeLoan(carLoan.copy(lender = "bad\nlender"))
        assertNull(clean?.lender)
        assertEquals(carLoan.id, clean?.id)
    }

    @Test
    fun lenderIsTruncatedToTheBound() {
        val longLender = "x".repeat(LOAN_LENDER_MAX_LENGTH + 50)
        assertEquals(
            LOAN_LENDER_MAX_LENGTH,
            sanitizeLoan(carLoan.copy(lender = longLender))?.lender?.length,
        )
    }

    @Test
    fun nonPositiveEmiBecomesNullSoItCanBeRecomputed() {
        assertNull(sanitizeLoan(carLoan.copy(emiPaise = 0L))?.emiPaise)
        assertNull(sanitizeLoan(carLoan.copy(emiPaise = -5L))?.emiPaise)
        assertEquals(MAX_LOAN_PAISE, sanitizeLoan(carLoan.copy(emiPaise = Long.MAX_VALUE))?.emiPaise)
    }

    @Test
    fun listIsCappedAtMaxEntriesInEncounterOrder() {
        val many = (0 until LOANS_MAX_ENTRIES + 20).map { carLoan.copy(id = "id-$it") }
        val clean = sanitizeLoans(many)
        assertEquals(LOANS_MAX_ENTRIES, clean.size)
        assertEquals("id-0", clean.first().id)
        assertEquals("id-${LOANS_MAX_ENTRIES - 1}", clean.last().id)
    }

    @Test
    fun duplicateIdsKeepTheFirstRecord() {
        val first = carLoan.copy(name = "First")
        val second = carLoan.copy(name = "Second")
        assertEquals(listOf(first), sanitizeLoans(listOf(first, second)))
    }

    // ---- wire codec defaults ----

    @Test
    fun junkOptionalWireFieldsFallBackInsteadOfDroppingTheLoan() {
        val raw = "id-1|Car|Bank|100000|900|12|not-a-time|junk-emi|0|not-a-count|1"
        val loan = parseLoans(raw).single()
        assertEquals(0L, loan.startMs)
        assertNull(loan.emiPaise)
        assertEquals(0, loan.paidMonths)
        assertTrue(loan.archived)
    }

    // ---- id generation ----

    @Test
    fun nextIdIsDeterministicAndAvoidsExistingIds() {
        val existing = listOf(carLoan.copy(id = "loan-100-0"))
        assertEquals("loan-100-1", nextLoanId(existing, 100L))
        assertEquals("loan-100-0", nextLoanId(emptyList(), 100L))
        assertEquals("loan-0-0", nextLoanId(emptyList(), -5L))
    }
}

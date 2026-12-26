package io.kharcha.nativeapp.ui

import io.kharcha.engine.StoredTransaction
import io.kharcha.logic.CategoryRegistry
import io.kharcha.logic.ShareIntake
import io.kharcha.logic.ShareIntakeResult
import io.kharcha.logic.SharePrefill
import io.kharcha.logic.ShareRejectReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.kharcha_core.ParseOutcome
import uniffi.kharcha_core.ParsedPayment
import uniffi.kharcha_core.ParsedTransaction

class ShareIntakeStateTest {
    private fun payment(
        amountPaise: Long = 25000L,
        merchant: String = "Swiggy",
        isIncome: Boolean = false,
    ) = ParsedPayment(
        amountPaise = amountPaise,
        merchant = merchant,
        isIncome = isIncome,
        upiRef = null,
        balancePaise = null,
        accountMask = null,
        bankName = null,
        needsReview = false,
        paymentMethod = null,
        note = null,
    )

    private fun outcome(
        kind: String = "debit",
        payment: ParsedPayment? = payment(),
        confidence: Double = 0.8,
        reviewReasons: List<String> = emptyList(),
        infoReasons: List<String> = emptyList(),
    ) = ParseOutcome(
        kind = kind,
        payment = payment?.let {
            ParsedTransaction(payment = it, sender = "HDFCBK", timestampMs = 1_000L, contentHash = 42uL)
        },
        cardBill = null,
        confidence = confidence,
        reviewReasons = reviewReasons,
        infoReasons = infoReasons,
        evidenceSnippet = null,
    )

    private fun row(
        id: Long,
        merchant: String,
        category: String,
        amountPaise: Long = 25000L,
        isIncome: Boolean = false,
        needsReview: Boolean = false,
        isDeleted: Boolean = false,
    ) = StoredTransaction(
        id = id,
        amountPaise = amountPaise,
        merchant = merchant,
        category = category,
        isIncome = isIncome,
        upiRef = null,
        balancePaise = null,
        accountMask = null,
        bankName = null,
        needsReview = needsReview,
        paymentMethod = null,
        note = null,
        sender = "HDFCBK",
        timestampMs = 1_000L,
        contentHash = "0",
        isDeleted = isDeleted,
    )

    private fun guard() = ShareIntake.createShareIntakeGuard()

    // --- outcome flattening ---

    @Test
    fun shareOutcomeFromFlattensParseOutcome() {
        val flat = ShareIntakeState.shareOutcomeFrom(outcome(infoReasons = listOf("secret_context")))
        assertNotNull(flat)
        flat!!
        assertEquals("debit", flat.kind)
        assertEquals(25000L, flat.amountPaise)
        assertEquals("Swiggy", flat.merchant)
        assertEquals(false, flat.isIncome)
        assertEquals(true, flat.secretContext)
        assertEquals(25000L, flat.payment?.amountPaise)
    }

    @Test
    fun shareOutcomeFromKeepsNonPaymentKindAndHandlesNull() {
        assertNull(ShareIntakeState.shareOutcomeFrom(null))
        val flat = ShareIntakeState.shareOutcomeFrom(outcome(kind = "card_bill", payment = null))
        assertEquals("card_bill", flat?.kind)
        assertNull(flat?.payment)
        assertEquals(false, flat?.secretContext)
    }

    // --- stage resolution (JS effect parity) ---

    @Test
    fun resolveStageVetoesSecretContext() {
        assertEquals(
            ShareIntakeStage.Veto,
            ShareIntakeState.resolveStage("OTP 1", outcome(infoReasons = listOf("secret_context")), guard()),
        )
    }

    @Test
    fun resolveStageNamesNonPaymentKind() {
        assertEquals(
            ShareIntakeStage.NotPayment("card_bill"),
            ShareIntakeState.resolveStage("bill due", outcome(kind = "card_bill", payment = null), guard()),
        )
    }

    @Test
    fun resolveStageRejectsEmptyAndTooLong() {
        assertEquals(
            ShareIntakeStage.Reject(ShareRejectReason.EMPTY),
            ShareIntakeState.resolveStage("   ", null, guard()),
        )
        assertEquals(
            ShareIntakeStage.Reject(ShareRejectReason.TOO_LONG),
            ShareIntakeState.resolveStage("a".repeat(4097), null, guard()),
        )
    }

    @Test
    fun resolveStagePrefillsThenDuplicatesOnRedelivery() {
        val sharedGuard = guard()
        val first = ShareIntakeState.resolveStage("Rs 250 debited", outcome(), sharedGuard)
        assertTrue(first is ShareIntakeStage.Ready)
        assertEquals(25000L, (first as ShareIntakeStage.Ready).prefill?.amountPaise)
        assertEquals(
            ShareIntakeStage.Duplicate,
            ShareIntakeState.resolveStage("Rs 250 debited", outcome(), sharedGuard),
        )
    }

    @Test
    fun resolveStageManualsWithoutPaymentThenDuplicates() {
        val sharedGuard = guard()
        val first = ShareIntakeState.resolveStage("some shared text", null, sharedGuard)
        assertTrue(first is ShareIntakeStage.Ready)
        assertEquals("manual", (first as ShareIntakeStage.Ready).result.action)
        assertEquals(
            ShareIntakeStage.Duplicate,
            ShareIntakeState.resolveStage("some shared text", null, sharedGuard),
        )
    }

    @Test
    fun displayedStageDerivesEmptyRejectWithoutShare() {
        assertEquals(
            ShareIntakeStage.Reject(ShareRejectReason.EMPTY),
            ShareIntakeState.displayedStage(false, ShareIntakeStage.Loading),
        )
        assertEquals(ShareIntakeStage.Loading, ShareIntakeState.displayedStage(true, ShareIntakeStage.Loading))
        val ready = ShareIntakeStage.Ready(ShareIntakeResult.Manual("h:00000000"), "text")
        assertEquals(ready, ShareIntakeState.displayedStage(false, ready))
    }

    // --- category suggestion + quick-add seeding ---

    private fun preselectCorpus() = listOf(
        row(1, "SWIGGY BANGALORE", "Food"),
        row(2, "SWIGGY BANGALORE", "Food"),
        row(3, "SWIGGY BANGALORE", "Food"),
        row(4, "AMAZON PAY", "Shopping", amountPaise = 120000L),
        row(5, "AMAZON PAY", "Shopping", amountPaise = 120000L),
    )

    @Test
    fun suggestedCategoryOnlySeedsPreselectTier() {
        val visible = ShareIntakeState.visibleCategoryNames()
        val prefill = SharePrefill(25000L, "SWIGGY BANGALORE", null, false)
        assertEquals(
            "Food",
            ShareIntakeState.suggestedCategoryFor(prefill, ShareIntakeState.categoryModelFrom(preselectCorpus()), visible),
        )
        // Two Food examples -> hint tier only, which must not seed the form.
        val hintModel = ShareIntakeState.categoryModelFrom(
            listOf(
                row(1, "SWIGGY BANGALORE", "Food"),
                row(2, "SWIGGY BANGALORE", "Food"),
                row(3, "AMAZON PAY", "Shopping", amountPaise = 120000L),
                row(4, "AMAZON PAY", "Shopping", amountPaise = 120000L),
                row(5, "AMAZON PAY", "Shopping", amountPaise = 120000L),
            ),
        )
        assertNull(ShareIntakeState.suggestedCategoryFor(prefill, hintModel, visible))
    }

    @Test
    fun suggestedCategoryNeverForIncomeOrInvisibleCategory() {
        val visible = ShareIntakeState.visibleCategoryNames()
        val model = ShareIntakeState.categoryModelFrom(preselectCorpus())
        assertNull(
            ShareIntakeState.suggestedCategoryFor(SharePrefill(25000L, "SWIGGY BANGALORE", null, true), model, visible),
        )
        assertNull(
            ShareIntakeState.suggestedCategoryFor(SharePrefill(25000L, "SWIGGY BANGALORE", null, false), model, visible - "Food"),
        )
        assertNull(
            ShareIntakeState.suggestedCategoryFor(SharePrefill(25000L, "SWIGGY BANGALORE", null, false), null, visible),
        )
    }

    @Test
    fun initialQuickAddStateSeedsExistingForm() {
        val seeded = ShareIntakeState.initialQuickAddState(SharePrefill(25050L, "Swiggy", null, false), "Food")
        assertEquals("250.5", seeded.amountText)
        assertEquals("Swiggy", seeded.merchant)
        assertEquals("Food", seeded.category)
        assertEquals(false, seeded.isIncome)
        assertEquals(25050L, seeded.amountPaise)

        val income = ShareIntakeState.initialQuickAddState(SharePrefill(9900L, "SALARY", null, true), null)
        assertEquals("99", income.amountText)
        assertTrue(income.isIncome)
        assertEquals(CategoryRegistry.BUILTIN_CATEGORIES.first().name, income.category)

        assertEquals(QuickAddUiState(), ShareIntakeState.initialQuickAddState(null, null))
    }

    @Test
    fun categoryModelFromKeepsOnlyEligibleRows() {
        val model = ShareIntakeState.categoryModelFrom(
            preselectCorpus() + listOf(
                row(6, "SALARYCO", "Income", isIncome = true),
                row(7, "PARSER LABEL", "Shopping", needsReview = true),
                row(8, "DELETED", "Shopping", isDeleted = true),
                row(9, "BANK MOVE", "Transfer"),
            ),
        )
        assertEquals(5, model.totalExamples)
    }
}

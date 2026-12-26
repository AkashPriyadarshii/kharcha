package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1:1 port of `~/kharcha/src/utils/shareIntake.test.mjs` (12 tests).
 * The only shape change is Kotlin's: JS `unknown` amount fields become
 * [Number]?, so the NaN/Infinity oracle inputs stay representable.
 */
class ShareIntakeTest {
    private val paymentOutcome = ShareOutcomeLike(
        kind = "debit",
        payment = SharePaymentLike(amountPaise = 25000L, merchant = "Swiggy", isIncome = false),
        infoReasons = emptyList(),
        reviewReasons = emptyList(),
    )

    // The flat bridge shape returned by JS parseOutcomeText.
    private val flatPaymentOutcome = ShareOutcomeLike(
        kind = "debit",
        amountPaise = 25000L,
        merchant = "Swiggy",
        isIncome = false,
        secretContext = false,
        infoReasons = emptyList(),
        reviewReasons = emptyList(),
    )

    private fun resolve(text: String, outcome: ShareOutcomeLike? = null): ShareIntakeResult =
        ShareIntake.resolveShareIntake(text, outcome = outcome)

    @Test
    fun paymentOutcomePrefillsAmountMerchantDirection() {
        val r = resolve("Rs 250 debited to Swiggy", paymentOutcome)
        assertEquals("prefill", r.action)
        r as ShareIntakeResult.Prefill
        assertEquals(SharePrefill(25000L, "Swiggy", null, false), r.prefill)
        assertTrue(Regex("^h:[0-9a-f]{8}$").matches(r.key))
    }

    @Test
    fun secretContextInInfoReasonsVetoes() {
        val vetoed = paymentOutcome.copy(infoReasons = listOf("secret_context"))
        assertEquals(ShareIntakeResult.Veto, resolve("OTP 482913", vetoed))
        val vetoedReview = paymentOutcome.copy(reviewReasons = listOf("secret_context"))
        assertEquals(ShareIntakeResult.Veto, resolve("x", vetoedReview))
    }

    @Test
    fun emptyAndOverCapTextRejectedNoOutcomeManual() {
        assertEquals(ShareIntakeResult.Reject(ShareRejectReason.EMPTY), resolve("   "))
        assertEquals(
            ShareIntakeResult.Reject(ShareRejectReason.TOO_LONG),
            resolve("a".repeat(ShareIntake.SHARE_TEXT_CAP + 1)),
        )
        val manual = resolve("some shared text")
        assertEquals("manual", manual.action)
        assertTrue((manual as ShareIntakeResult.Manual).key.isNotEmpty())
        val nonPayment = resolve(
            "bill due",
            ShareOutcomeLike(kind = "card_bill", payment = null, infoReasons = emptyList()),
        )
        assertEquals("not_payment", nonPayment.action)
        nonPayment as ShareIntakeResult.NotPayment
        assertEquals("card_bill", nonPayment.kind)
        assertTrue(nonPayment.key.isNotEmpty())
    }

    @Test
    fun zeroOrInvalidPaymentAmountsNeverPrefill() {
        for (amountPaise in listOf<Number>(0L, -5L, Double.NaN, Double.POSITIVE_INFINITY)) {
            val r = resolve(
                "x",
                paymentOutcome.copy(payment = SharePaymentLike(amountPaise, "M", true)),
            )
            assertEquals("amount $amountPaise must not prefill", "manual", r.action)
        }
    }

    @Test
    fun idempotencyKeyPrefersPayloadIdFallsBackToContentHash() {
        assertEquals("p:abc:${ShareIntake.contentHashText("hello")}", ShareIntake.intakeKey("abc", "hello"))
        assertEquals("h:${ShareIntake.contentHashText("hello")}", ShareIntake.intakeKey("  ", "hello"))
        assertEquals("h:${ShareIntake.contentHashText("hello")}", ShareIntake.intakeKey(null, "hello"))
        assertNotEquals(
            ShareIntake.intakeKey(null, "hello"),
            ShareIntake.intakeKey(null, "hello!"),
        )
        // Same share re-delivered -> same key; guard claims it exactly once.
        val guard = ShareIntake.createShareIntakeGuard()
        val key = ShareIntake.intakeKey("p1", "Rs 250 debited")
        assertTrue(guard.claim(key))
        assertFalse(guard.claim(key))
        assertTrue(guard.has(key))
        assertTrue(guard.claim(ShareIntake.intakeKey("p2", "Rs 250 debited")))
    }

    @Test
    fun flatBridgeOutcomePrefillsAmountMerchantDirection() {
        val r = resolve("Rs 250 debited to Swiggy", flatPaymentOutcome)
        assertEquals("prefill", r.action)
        assertEquals(
            SharePrefill(25000L, "Swiggy", null, false),
            (r as ShareIntakeResult.Prefill).prefill,
        )
    }

    @Test
    fun flatCreditOutcomePrefillsAsIncome() {
        val r = resolve("Rs 250 credited", flatPaymentOutcome.copy(kind = "credit", isIncome = true))
        assertEquals("prefill", r.action)
        assertTrue((r as ShareIntakeResult.Prefill).prefill.isIncome)
    }

    @Test
    fun secretContextTrueVetoesEvenWithPaymentPresent() {
        val r = resolve("OTP 482913 Rs 250 debited", flatPaymentOutcome.copy(secretContext = true))
        assertEquals(ShareIntakeResult.Veto, r)
    }

    @Test
    fun nonDebitCreditKindIsHonestNotPaymentPath() {
        for (kind in listOf("card_bill", "upcoming", "financial_unparsed", "non_financial")) {
            val r = resolve(
                "total due Rs 5,000",
                flatPaymentOutcome.copy(kind = kind, amountPaise = null, merchant = null),
            )
            assertEquals("kind $kind must not prefill", "not_payment", r.action)
            r as ShareIntakeResult.NotPayment
            assertEquals(kind, r.kind)
            assertTrue(r.key.isNotEmpty())
        }
        // Contradictory fixture (payment fields but non-payment kind) never prefills.
        val contra = resolve("bill due", flatPaymentOutcome.copy(kind = "card_bill"))
        assertEquals("not_payment", contra.action)
    }

    @Test
    fun nullParseDegradesToManualEntry() {
        val r = resolve("Rs 250 debited to Swiggy", null)
        assertEquals("manual", r.action)
        assertTrue((r as ShareIntakeResult.Manual).key.isNotEmpty())
    }

    @Test
    fun flatZeroOrInvalidAmountsNeverPrefill() {
        for (amountPaise in listOf<Number?>(0L, -5L, Double.NaN, Double.POSITIVE_INFINITY, null)) {
            val r = resolve("x", flatPaymentOutcome.copy(amountPaise = amountPaise))
            assertEquals("amount $amountPaise must not prefill", "manual", r.action)
        }
    }

    @Test
    fun contentHashTextStableTrimmedInsensitiveHex32() {
        assertEquals(ShareIntake.contentHashText("  hello  "), ShareIntake.contentHashText("hello"))
        assertTrue(Regex("^[0-9a-f]{8}$").matches(ShareIntake.contentHashText("hello")))
        assertNotEquals(ShareIntake.contentHashText("a"), ShareIntake.contentHashText("b"))
        // FNV-1a 32-bit of "hello": locks the algorithm, not just its shape.
        assertEquals("4f9f2cab", ShareIntake.contentHashText("hello"))
    }
}

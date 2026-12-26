package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CardBillTest {
    private val card = "Bank A|9999"
    private val other = "Bank A|1234"
    private val start = 1_000_000L
    private val now = 2_000_000L
    private val keyOf: (CardBillTxLike) -> String? = { it.key }

    private fun credit(
        amountPaise: Long = 1000L, isIncome: Boolean = true, category: String = "Transfer",
        paymentMethod: String? = "TRANSFER", merchant: String? = "Card payment", note: String? = null,
        timestampMs: Long = start + 1, key: String? = card, isDeleted: Boolean? = null,
    ) = CardBillTxLike(
        amountPaise = amountPaise, isIncome = isIncome, category = category,
        paymentMethod = paymentMethod, merchant = merchant, note = note,
        timestampMs = timestampMs, isDeleted = isDeleted, key = key,
    )

    private fun compute(
        txs: List<CardBillTxLike>, startMs: Long = start, nowMs: Long = now, cardKey: String? = card,
    ) = CardBill.computeCardPaidSinceStatement(txs, keyOf, startMs, nowMs, cardKey)

    @Test fun refundWordsTuple() {
        assertEquals(listOf("refund", "cashback", "reversal", "chargeback"), CardBill.REFUND_WORDS)
    }

    @Test fun windowStartExclusiveNowInclusive() {
        val txs = listOf(
            credit(timestampMs = start - 1, amountPaise = 100),
            credit(timestampMs = start, amountPaise = 200),
            credit(timestampMs = start + 1, amountPaise = 300),
            credit(timestampMs = now, amountPaise = 400),
            credit(timestampMs = now + 1, amountPaise = 500),
        )
        assertEquals(CardPaidSinceResult(700, 2, 0, 2), compute(txs))
    }

    @Test fun countsCreditsOnCardOnly() {
        val txs = listOf(
            credit(amountPaise = 5000, category = "Transfer", paymentMethod = "TRANSFER"),
            credit(amountPaise = 2000, category = "Other", paymentMethod = "UPI", merchant = "Employer"),
            credit(key = other, amountPaise = 5000, isIncome = false, category = "Transfer", paymentMethod = "TRANSFER"),
            credit(key = other, amountPaise = 9999),
            credit(key = null, amountPaise = 9999),
        )
        assertEquals(CardPaidSinceResult(7000, 2, 0, 2), compute(txs))
    }

    @Test fun cardSpendsNeverCounted() {
        val txs = listOf(
            credit(isIncome = false, category = "Food", paymentMethod = "RUPAY_CC", merchant = "Refund Cafe"),
            credit(isIncome = false, category = "Transfer", paymentMethod = "TRANSFER", merchant = "Pay other card"),
            credit(amountPaise = 1000),
        )
        assertEquals(CardPaidSinceResult(1000, 1, 0, 1), compute(txs))
    }

    @Test fun refundWordedExcludedAndCounted() {
        val txs = listOf(
            credit(amountPaise = 1100, merchant = "Store REFUND"),
            credit(amountPaise = 1200, merchant = "Store", note = "Refund processed"),
            credit(amountPaise = 1300, merchant = "CashBack Rewards"),
            credit(amountPaise = 1400, merchant = "Store", note = "REVERSAL of charge"),
            credit(amountPaise = 1500, merchant = "Chargeback filed"),
            credit(amountPaise = 600, merchant = "Card payment", note = "monthly bill"),
        )
        assertEquals(CardPaidSinceResult(600, 1, 5, 1), compute(txs))
    }

    @Test fun refundWordedElsewhereNotCounted() {
        val txs = listOf(
            credit(key = other, merchant = "Refund Store"),
            credit(merchant = "Refund Store", isDeleted = true),
            credit(merchant = "Refund Store", timestampMs = start),
            credit(merchant = "Refund Store", timestampMs = now + 1),
            credit(amountPaise = 700),
        )
        assertEquals(CardPaidSinceResult(700, 1, 0, 1), compute(txs))
    }

    @Test fun invalidRowsSkippedSilently() {
        // JS fractional/NaN-amount and NaN/Infinity-timestamp rows excluded: unrepresentable in Long API.
        val txs = listOf(
            credit(amountPaise = 1000, isDeleted = true),
            credit(amountPaise = 0),
            credit(amountPaise = -500),
            credit(amountPaise = JsCompat.MAX_SAFE_LONG + 1),
            credit(amountPaise = 250),
        )
        assertEquals(CardPaidSinceResult(250, 1, 0, 1), compute(txs))
    }

    @Test fun invalidOptsReturnNull() {
        // JS NaN/Infinity bound rows excluded: unrepresentable in Long API.
        val txs = listOf(credit())
        assertNull(compute(txs, startMs = now + 1))
        assertNull(compute(txs, cardKey = ""))
        assertNull(compute(txs, cardKey = "   "))
        assertNull(compute(txs, cardKey = null))
        assertEquals(CardPaidSinceResult(0, 0, 0, 0), compute(txs, startMs = now))
    }

    @Test fun emptyInputYieldsZeros() {
        assertEquals(CardPaidSinceResult(0, 0, 0, 0), compute(emptyList()))
    }

    @Test fun overflowReturnsNull() {
        val txs = listOf(
            credit(amountPaise = JsCompat.MAX_SAFE_LONG),
            credit(amountPaise = 1, timestampMs = start + 2),
        )
        assertNull(compute(txs))
    }

    @Test fun cardAvailableBasics() {
        assertEquals(40_000L, CardBill.cardAvailablePaise(100_000, 60_000, 0))
        assertEquals(65_000L, CardBill.cardAvailablePaise(100_000, 60_000, 25_000))
        assertEquals(100_000L, CardBill.cardAvailablePaise(100_000, 60_000, 60_000))
        assertEquals(-30_000L, CardBill.cardAvailablePaise(50_000, 90_000, 10_000))
        assertEquals(-1L, CardBill.cardAvailablePaise(0, 1, 0))
        assertEquals(100_000L, CardBill.cardAvailablePaise(100_000, 60_000, 250_000))
    }

    @Test fun cardAvailableInvalidInputsNull() {
        // JS fractional/NaN/Infinity rows excluded: unrepresentable in Long? API.
        assertNull(CardBill.cardAvailablePaise(null, 60_000, 0))
        assertNull(CardBill.cardAvailablePaise(100_000, null, 0))
        assertNull(CardBill.cardAvailablePaise(100_000, 60_000, null))
        assertNull(CardBill.cardAvailablePaise(-1, 60_000, 0))
        assertNull(CardBill.cardAvailablePaise(100_000, -1, 0))
        assertNull(CardBill.cardAvailablePaise(100_000, 60_000, -1))
        assertNull(CardBill.cardAvailablePaise(JsCompat.MAX_SAFE_LONG + 1, 0, 0))
    }
}

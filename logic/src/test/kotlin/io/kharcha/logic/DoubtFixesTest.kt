package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Regression tests for doubt-review wave-2 findings F1/F2/F5/F6
// (PORTING_RULES §5 traps). Expected values verified against the JS oracle.
class DoubtFixesTest {

    // F1: JS localeCompare orders "Food-Delivery" BEFORE "FoodDelivery".
    @Test
    fun localeCompare_hyphenatedNamesMatchJs() {
        assertTrue(JsCompat.localeCompare("Food-Delivery", "FoodDelivery") < 0)
        assertTrue(JsCompat.localeCompare("Auto-Fuel", "AutoFuel") < 0)
        assertTrue(JsCompat.localeCompare("apple", "Banana") < 0)
    }

    // F2: NBSP is JS-whitespace; category "\u00A0Other\u00A0" trims to "Other" exclusion in JS.
    @Test
    fun trimJs_stripsNbspAndFeff() {
        assertEquals("Other", JsCompat.trimJs("\u00A0Other\u00A0"))
        assertEquals("x", JsCompat.trimJs("\uFEFFx\uFEFF"))
        assertEquals("", JsCompat.trimJs("\u00A0\u2028"))
        val model = CategoryModels.trainCategoryModel(
            listOf(CategoryExample(merchant = "Swiggy", amountPaise = 10000, category = "\u00A0Food\u00A0"))
        )
        assertEquals(listOf("Food"), model.categories)
    }

    // F4: JS String(number) formatting.
    @Test
    fun jsNumberToString_matchesJs() {
        assertEquals("1e+21", JsCompat.jsNumberToString(1e21))
        assertEquals("1.5e+21", JsCompat.jsNumberToString(1.5e21))
        assertEquals("123456789012345680000", JsCompat.jsNumberToString(123456789012345680000.0))
        assertEquals("42.5", JsCompat.jsNumberToString(42.5))
        assertEquals("0", JsCompat.jsNumberToString(-0.0))
        assertEquals("100", JsCompat.jsNumberToString(100.0))
    }

    // F6: extreme ms must not crash — empty results (JS Invalid Date semantics).
    @Test
    fun extremeMs_yieldsEmptyNotCrash() {
        val review = PeriodReviews.computePeriodReview(
            txs = listOf(
                PeriodReviewTx(amountPaise = 1000, isIncome = false, category = "Food", timestampMs = 1700000000000L)
            ),
            period = PeriodKind.MONTH,
            anchorMs = Long.MAX_VALUE,
        )
        assertEquals(0L, review.spentPaise)
        assertTrue(review.entries.isEmpty())

        val intents = BillReminders.buildBillReminderIntents(
            BillReminderInput(
                nowMs = Long.MAX_VALUE,
                transactions = emptyList(),
                trackedBills = emptyList(),
                cardBills = emptyList(),
            )
        )
        assertTrue(intents.isEmpty())
    }
}

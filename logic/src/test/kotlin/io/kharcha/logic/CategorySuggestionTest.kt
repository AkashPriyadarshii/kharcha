package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CategorySuggestionTest {
    private fun tx(
        id: Long? = 1L, merchant: String = "SWIGGY BANGALORE", category: String = "Food",
        amountPaise: Long = 25000L, isIncome: Boolean? = false, needsReview: Boolean? = false,
        isDeleted: Boolean? = false,
    ) = CategorySuggestionTxLike(id, merchant, category, amountPaise, isIncome, needsReview, isDeleted)

    private val visible = listOf("Food", "Shopping", "Transport", "Health", "Groceries")

    private fun strongTxs() = listOf(
        tx(1, "SWIGGY BANGALORE", "Food", 25000),
        tx(2, "SWIGGY INSTAMART", "Food", 18000),
        tx(3, "SWIGGY STORE", "Food", 20000),
        tx(4, "SWIGGY MART", "Food", 21000),
        tx(5, "AMAZON PAY", "Shopping", 90000),
        tx(6, "FLIPKART", "Shopping", 120000),
        tx(7, "UBER TRIP", "Transport", 15000),
    )

    @Test fun corpusEligibilityOnlyEligible() {
        // JS fractional-amount row (150.5) excluded: unrepresentable in Long API.
        val model = CategorySuggestionGate.buildCategoryModel(
            listOf(
                tx(1),
                tx(2, "SALARYCO", "Food", 25000, isIncome = true),
                tx(3, "MYSTERY SHOP", "Other"),
                tx(4, "BANK MOVE", "Transfer"),
                tx(5, "PARSER LABEL", "Shopping", needsReview = true),
                tx(6, "UPI Payment", "Shopping"),
                tx(7, "ATM", "Shopping"),
                tx(8, "ZERO STORE", "Shopping", amountPaise = 0),
                tx(10, "DELETED STORE", "Shopping", isDeleted = true),
            )
        )
        assertEquals(1, model.totalExamples)
        assertEquals(listOf("Food"), model.categories)
        assertEquals(1L, model.categoryCounts["Food"])
    }

    @Test fun corpusEligibilityAccumulates() {
        val model = CategorySuggestionGate.buildCategoryModel(strongTxs())
        assertEquals(7, model.totalExamples)
        assertEquals(4L, model.categoryCounts["Food"])
        assertEquals(2L, model.categoryCounts["Shopping"])
        assertEquals(1L, model.categoryCounts["Transport"])
    }

    @Test fun excludeIdDropsSelf() {
        val txs = strongTxs() + listOf(
            tx(99, "QUORUM ALPHA", "Weird", 30000),
            tx(100, "QUORUM BETA", "Weird", 31000),
        )
        val input = CategorySuggestionInput("QUORUM ALPHA", 30000, false)
        val vis = visible + "Weird"

        val leaky = CategorySuggestionGate.buildCategoryModel(txs)
        assertEquals(2L, leaky.categoryCounts["Weird"])
        val leaked = CategorySuggestionGate.suggestFor(input, leaky, vis)
        assertNotNull(leaked)
        assertEquals("Weird", leaked!!.category)

        val excluded = CategorySuggestionGate.buildCategoryModel(txs, excludeId = 99L)
        assertEquals(1L, excluded.categoryCounts["Weird"])
        assertEquals(leaky.totalExamples - 1, excluded.totalExamples)
        assertNull(CategorySuggestionGate.suggestFor(input, excluded, vis))
    }

    @Test fun amtOnlySuppressed() {
        val model = CategorySuggestionGate.buildCategoryModel(strongTxs())
        assertNull(CategorySuggestionGate.suggestFor(CategorySuggestionInput("ZZZZQ UNSEEN", 22000, false), model, visible))
    }

    @Test fun preselectTier() {
        assertEquals(0.6, CategorySuggestionGate.PRESELECT_CONFIDENCE, 0.0)
        assertEquals(3, CategorySuggestionGate.PRESELECT_MIN_EXAMPLES)
        val model = CategorySuggestionGate.buildCategoryModel(strongTxs())
        val s = CategorySuggestionGate.suggestFor(CategorySuggestionInput("SWIGGY BANGALORE", 22000, false), model, visible)
        assertNotNull(s)
        assertEquals("Food", s!!.category)
        assertEquals(CategorySuggestionTier.PRESELECT, s.tier)
        assertTrue(s.confidence >= CategorySuggestionGate.PRESELECT_CONFIDENCE)
        assertTrue(s.signals.examplesForCategory >= CategorySuggestionGate.PRESELECT_MIN_EXAMPLES)
        assertTrue(s.signals.matchedTokens.any { it.startsWith("m:") })
    }

    @Test fun preselectRequiresSpecificityDemotesToHint() {
        val txs = (1..80).map { tx(it.toLong(), "Fuel Point", "Transport", 150000) } +
            (81..90).map { tx(it.toLong(), "Coffee Point", "Coffee", 15000) }
        val model = CategorySuggestionGate.buildCategoryModel(txs)
        val s = CategorySuggestionGate.suggestFor(
            CategorySuggestionInput("Tea Point", 15000, false), model, listOf("Coffee", "Transport"),
        )
        assertNotNull(s)
        assertEquals("Coffee", s!!.category)
        assertTrue(s!!.confidence >= CategorySuggestionGate.PRESELECT_CONFIDENCE)
        assertTrue(s.signals.examplesForCategory >= CategorySuggestionGate.PRESELECT_MIN_EXAMPLES)
        assertEquals(listOf("point"), s.signals.matchedTokens.filter { !it.startsWith("amt:") })
        assertTrue(s.signals.matchedTokens.none { it.startsWith("m:") })
        assertEquals(CategorySuggestionTier.HINT, s.tier)
    }

    @Test fun hintTierBand() {
        assertEquals(0.45, CategorySuggestionGate.HINT_CONFIDENCE, 0.0)
        assertEquals(2, CategorySuggestionGate.HINT_MIN_EXAMPLES)
        val model = CategorySuggestionGate.buildCategoryModel(
            listOf(
                tx(1, "GAMMA ONE", "Food", 20000),
                tx(2, "GAMMA ONE", "Food", 20000),
                tx(3, "GAMMA ONE", "Food", 20000),
                tx(4, "DELTA TWO", "Shopping", 90000),
                tx(5, "EPSILON THREE", "Transport", 15000),
                tx(6, "ZETA FOUR", "Health", 30000),
            )
        )
        val s = CategorySuggestionGate.suggestFor(CategorySuggestionInput("GAMMA", 22000, false), model, visible)
        assertNotNull(s)
        assertEquals("Food", s!!.category)
        assertEquals(CategorySuggestionTier.HINT, s.tier)
        assertTrue(s.confidence >= CategorySuggestionGate.HINT_CONFIDENCE && s.confidence < CategorySuggestionGate.PRESELECT_CONFIDENCE)
    }

    @Test fun hintTierTooFewExamplesForPreselect() {
        val model = CategorySuggestionGate.buildCategoryModel(
            listOf(
                tx(1, "SWIGGY BANGALORE", "Food", 25000),
                tx(2, "SWIGGY INSTAMART", "Food", 18000),
                tx(3, "AMAZON PAY", "Shopping", 90000),
                tx(4, "FLIPKART", "Shopping", 120000),
                tx(5, "UBER TRIP", "Transport", 15000),
                tx(6, "OLA CAB", "Transport", 14000),
            )
        )
        val s = CategorySuggestionGate.suggestFor(CategorySuggestionInput("SWIGGY", 22000, false), model, visible)
        assertNotNull(s)
        assertEquals(CategorySuggestionTier.HINT, s!!.tier)
        assertTrue(s.signals.examplesForCategory >= CategorySuggestionGate.HINT_MIN_EXAMPLES)
        assertTrue(s.signals.examplesForCategory < CategorySuggestionGate.PRESELECT_MIN_EXAMPLES)
    }

    @Test fun belowHintThresholdsNull() {
        val model = CategorySuggestionGate.buildCategoryModel(
            listOf(
                tx(1, "ACME SHOP", "Food", 10000),
                tx(2, "ACME SHOP", "Food", 10000),
                tx(3, "ACME MART", "Shopping", 10000),
                tx(4, "ACME MART", "Shopping", 10000),
                tx(5, "ACME STORE", "Transport", 10000),
                tx(6, "ACME STORE", "Transport", 10000),
                tx(7, "OTHER THING", "Health", 10000),
            )
        )
        assertNull(CategorySuggestionGate.suggestFor(CategorySuggestionInput("ACME", 10000, false), model, visible))
    }

    @Test fun gatesIncomePlaceholderTinyModel() {
        val model = CategorySuggestionGate.buildCategoryModel(strongTxs())
        assertEquals(5, CategorySuggestionGate.MIN_TOTAL_EXAMPLES)
        assertNull(CategorySuggestionGate.suggestFor(CategorySuggestionInput("SWIGGY", 22000, true), model, visible))
        assertNull(CategorySuggestionGate.suggestFor(CategorySuggestionInput("UPI Payment", 22000, false), model, visible))
        val tiny = CategorySuggestionGate.buildCategoryModel(strongTxs().take(4))
        assertEquals(4, tiny.totalExamples)
        assertNull(CategorySuggestionGate.suggestFor(CategorySuggestionInput("SWIGGY", 22000, false), tiny, visible))
    }

    @Test fun gatesHiddenOrSpecial() {
        val model = CategorySuggestionGate.buildCategoryModel(strongTxs())
        assertNull(
            CategorySuggestionGate.suggestFor(
                CategorySuggestionInput("SWIGGY", 22000, false), model, listOf("Shopping", "Transport"),
            )
        )
        val special = CategorySuggestionGate.buildCategoryModel(
            listOf(
                tx(1, "SALARYCO PAY", "Income", 500000),
                tx(2, "SALARYCO PAY", "Income", 500000),
                tx(3, "SALARYCO PAY", "Income", 500000),
                tx(4, "AMAZON PAY", "Shopping", 90000),
                tx(5, "FLIPKART", "Shopping", 120000),
                tx(6, "UBER TRIP", "Transport", 15000),
            )
        )
        assertNull(
            CategorySuggestionGate.suggestFor(
                CategorySuggestionInput("SALARYCO", 500000, false), special, visible + "Income",
            )
        )
    }

    @Test fun emptyCorpusAndNoMatchNull() {
        val empty = CategorySuggestionGate.buildCategoryModel(emptyList())
        assertEquals(0, empty.totalExamples)
        assertNull(CategorySuggestionGate.suggestFor(CategorySuggestionInput("SWIGGY", 22000, false), empty, visible))
        val model = CategorySuggestionGate.buildCategoryModel(strongTxs())
        assertNull(CategorySuggestionGate.suggestFor(CategorySuggestionInput("NEVER SEEN ANYWHERE", 0, false), model, visible))
        assertNull(CategorySuggestionGate.suggestFor(CategorySuggestionInput("", 22000, false), model, visible))
    }

    @Test fun deterministicAndInputsUnchanged() {
        val txs = strongTxs()
        val snap = txs.toList()
        val model = CategorySuggestionGate.buildCategoryModel(txs)
        assertEquals(snap, txs)
        val input = CategorySuggestionInput("SWIGGY", 22000, false)
        val a = CategorySuggestionGate.suggestFor(input, model, visible)
        val b = CategorySuggestionGate.suggestFor(input, model, visible)
        assertEquals(a, b)
        assertNotNull(a)
        assertEquals(snap, txs)
    }
}

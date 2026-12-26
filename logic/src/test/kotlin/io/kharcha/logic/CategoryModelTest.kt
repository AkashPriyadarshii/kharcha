package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoryModelTest {
    private fun ex(merchant: String, category: String, amountPaise: Long = 10000L) =
        CategoryExample(merchant, amountPaise, category)

    @Test fun learnsSwiggyFood() {
        val model = CategoryModels.trainCategoryModel(
            listOf(
                ex("SWIGGY BANGALORE", "Food", 25000),
                ex("SWIGGY INSTAMART", "Food", 18000),
                ex("ZOMATO ORDER", "Food", 30000),
                ex("AMAZON PAY", "Shopping", 90000),
                ex("FLIPKART", "Shopping", 120000),
                ex("UBER TRIP", "Transport", 15000),
            )
        )
        val s = CategoryModels.suggestCategory(model, CategorySuggestInput("SWIGGY", 22000))
        assertNotNull(s)
        assertEquals("Food", s!!.category)
        assertTrue("confidence ${s.confidence}", s.confidence > 0.5)
        assertTrue(s.signals.examplesForCategory >= 2)
        assertTrue(s.signals.matchedTokens.contains("swiggy"))
    }

    @Test fun amountBucketBreaksTie() {
        val model = CategoryModels.trainCategoryModel(
            listOf(
                ex("PAYMENT MERCHANT", "Small", 500),
                ex("PAYMENT MERCHANT", "Small", 700),
                ex("PAYMENT MERCHANT", "Large", 500000),
                ex("PAYMENT MERCHANT", "Large", 700000),
            )
        )
        val small = CategoryModels.suggestCategory(model, CategorySuggestInput("PAYMENT MERCHANT", 600))
        val large = CategoryModels.suggestCategory(model, CategorySuggestInput("PAYMENT MERCHANT", 600000))
        assertNotNull(small); assertNotNull(large)
        assertEquals("Small", small!!.category)
        assertEquals("Large", large!!.category)
        assertTrue(small.signals.matchedTokens.contains("amt:2"))
        assertTrue(large.signals.matchedTokens.contains("amt:5"))
    }

    @Test fun unseenMerchantDeterministic() {
        val model = CategoryModels.trainCategoryModel(
            listOf(ex("SWIGGY", "Food", 25000), ex("AMAZON", "Shopping", 90000))
        )
        val a = CategoryModels.suggestCategory(model, CategorySuggestInput("ZZZZQ", 12345))
        val b = CategoryModels.suggestCategory(model, CategorySuggestInput("ZZZZQ", 12345))
        assertEquals(a, b)
        assertNotNull(a)
        val merchantLike = a!!.signals.matchedTokens.filter { !it.startsWith("amt:") }
        assertEquals(emptyList<String>(), merchantLike)
    }

    @Test fun emptyModelReturnsNull() {
        val model = CategoryModels.trainCategoryModel(emptyList())
        assertNull(CategoryModels.suggestCategory(model, CategorySuggestInput("SWIGGY", 1000)))
    }

    @Test fun blankMerchantAndNoValidAmountReturnsNull() {
        val model = CategoryModels.trainCategoryModel(listOf(ex("SWIGGY", "Food", 1000)))
        assertNull(CategoryModels.suggestCategory(model, CategorySuggestInput("   ", 0)))
        assertNull(CategoryModels.suggestCategory(model, CategorySuggestInput("!!!", -5)))
    }

    @Test fun invalidExamplesFiltered() {
        // JS fractional-amount row (1.5) excluded: unrepresentable in Long API.
        val model = CategoryModels.trainCategoryModel(
            listOf(
                ex("", "Food", 1000),
                ex("SWIGGY", "", 1000),
                ex("SWIGGY", "Food", 0),
                ex("SWIGGY", "Food", -1),
                ex("SWIGGY", "Food", 9007199254740992L),
                ex("OK", "Food", 1000),
            )
        )
        assertEquals(1, model.totalExamples)
        assertEquals(listOf("Food"), model.categories)
    }

    @Test fun tieBreakHigherCountThenName() {
        val model = CategoryModels.trainCategoryModel(
            listOf(
                ex("ACME SHOP", "Zeta", 1000),
                ex("ACME SHOP", "Zeta", 1000),
                ex("ACME SHOP", "Alpha", 1000),
            )
        )
        val s = CategoryModels.suggestCategory(model, CategorySuggestInput("ACME SHOP", 1000))
        assertNotNull(s)
        assertEquals("Zeta", s!!.category)
    }

    @Test fun tieBreakByNameWhenCountsEqual() {
        val model = CategoryModels.trainCategoryModel(
            listOf(
                ex("ACME SHOP", "Zeta", 1000),
                ex("ACME SHOP", "Alpha", 1000),
            )
        )
        val s = CategoryModels.suggestCategory(model, CategorySuggestInput("ACME SHOP", 1000))
        assertNotNull(s)
        assertEquals("Alpha", s!!.category)
    }

    @Test fun addExamplesImmutable() {
        val m1 = CategoryModels.trainCategoryModel(
            listOf(ex("SWIGGY", "Food", 1000), ex("AMAZON", "Shopping", 2000))
        )
        val snap = m1.copy()
        val m2 = CategoryModels.addExamples(m1, listOf(ex("UBER", "Transport", 500)))
        assertEquals(snap, m1)
        assertEquals(3, m2.totalExamples)
        assertEquals(2, m1.totalExamples)
    }

    @Test fun jsonRoundTripSameSuggestion() {
        // JS JSON round-trip: Kotlin copy() is the same field-for-field rebuild.
        val model = CategoryModels.trainCategoryModel(
            listOf(
                ex("SWIGGY", "Food", 25000),
                ex("AMAZON", "Shopping", 90000),
                ex("UBER", "Transport", 15000),
            )
        )
        val input = CategorySuggestInput("SWIGGY", 22000)
        val before = CategoryModels.suggestCategory(model, input)
        val rt = model.copy(
            categories = model.categories.toList(),
            tokenCounts = model.tokenCounts.mapValues { it.value.toMap() },
            categoryCounts = model.categoryCounts.toMap(),
            amountSums = model.amountSums.toMap(),
        )
        val after = CategoryModels.suggestCategory(rt, input)
        assertEquals(before, after)
    }

    @Test fun constructorTokenCounted() {
        val model = CategoryModels.trainCategoryModel(
            listOf(
                ex("CONSTRUCTOR SHOP", "Food", 10000),
                ex("CONSTRUCTOR DEPOT", "Food", 11000),
                ex("AMAZON PAY", "Shopping", 90000),
            )
        )
        assertEquals(2L, model.tokenCounts["Food"]?.get("constructor"))
        val s = CategoryModels.suggestCategory(model, CategorySuggestInput("CONSTRUCTOR SHOP", 10000))
        assertNotNull(s)
        assertEquals("Food", s!!.category)
        assertTrue(s.confidence.isFinite() && s.confidence > 0.5)
        assertEquals(2L, s.signals.examplesForCategory)
    }

    @Test fun inheritedNameCategories() {
        val model = CategoryModels.trainCategoryModel(
            listOf(
                ex("ALPHA MERCHANT", "constructor", 10000),
                ex("BRAVO MERCHANT", "toString", 20000),
                ex("CHARLIE MERCHANT", "__proto__", 30000),
                ex("SWIGGY", "Food", 25000),
            )
        )
        for (cat in listOf("constructor", "toString", "__proto__")) {
            assertTrue(model.categories.contains(cat))
            assertEquals(1L, model.categoryCounts[cat])
            assertNotNull(model.amountSums[cat])
            assertNotNull(model.tokenCounts[cat])
        }
        assertEquals(30000L, model.amountSums["__proto__"])
        assertEquals(1L, model.tokenCounts["__proto__"]?.get("charlie"))
        assertEquals(1L, model.tokenCounts["constructor"]?.get("alpha"))
        assertEquals(1L, model.tokenCounts["toString"]?.get("bravo"))

        val s = CategoryModels.suggestCategory(model, CategorySuggestInput("CHARLIE MERCHANT", 30000))
        assertNotNull(s)
        assertEquals("__proto__", s!!.category)
        assertEquals(1L, s.signals.examplesForCategory)
        assertTrue(s.confidence.isFinite() && s.confidence > 0)

        val grown = CategoryModels.addExamples(model, listOf(ex("CHARLIE SHOP", "__proto__", 31000)))
        assertEquals(2L, grown.categoryCounts["__proto__"])
        assertEquals(2L, grown.tokenCounts["__proto__"]?.get("charlie"))
    }

    @Test fun absentConstructorToken() {
        val model = CategoryModels.trainCategoryModel(
            listOf(ex("SWIGGY", "Food", 25000), ex("AMAZON", "Shopping", 90000))
        )
        val s = CategoryModels.suggestCategory(model, CategorySuggestInput("CONSTRUCTOR", 12345))
        assertNotNull(s)
        assertTrue(s!!.confidence.isFinite())
        assertTrue(s.confidence > 0)
        assertTrue(!s.signals.matchedTokens.contains("constructor"))
    }

    @Test fun amountSumsSaturate() {
        val max = JsCompat.MAX_SAFE_LONG
        val model = CategoryModels.trainCategoryModel(
            listOf(ex("BIG SPEND", "Food", max), ex("BIG SPEND", "Food", max))
        )
        assertEquals(max, model.amountSums["Food"])
        val grown = CategoryModels.addExamples(model, listOf(ex("BIG SPEND", "Food", max)))
        assertEquals(max, grown.amountSums["Food"])
        assertEquals(3L, grown.categoryCounts["Food"])
    }
}

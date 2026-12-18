package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class MerchantCategoryTest {
    @Test fun directionScoped() {
        val m = MerchantCategory.learnCategory(emptyMap(), "Zomato", "Food", false)
        assertEquals("Food", MerchantCategory.learnedCategoryFor(m, "zomato", false))
        assertNull(MerchantCategory.learnedCategoryFor(m, "Zomato", true))
    }

    @Test fun placeholdersTeachNothing() {
        assertEquals(emptyMap<String, String>(), MerchantCategory.learnCategory(emptyMap(), "UPI Payment", "Food", false))
        assertEquals(emptyMap<String, String>(), MerchantCategory.learnCategory(emptyMap(), "ATM", "Other", false))
        assertEquals(emptyMap<String, String>(), MerchantCategory.learnCategory(emptyMap(), "Zomato", "Other", false))
    }

    @Test fun overlayOnlyOtherNonEdited() {
        val m = MerchantCategory.learnCategory(emptyMap(), "Swiggy", "Food", false)
        val txs = listOf(
            MerchantTx("Swiggy", "Other", false),
            MerchantTx("Swiggy", "Travel", false),
            MerchantTx("Swiggy", "Other", false, userEdited = true),
            MerchantTx("Uber", "Other", false),
        )
        val out = MerchantCategory.applyLearnedCategories(txs, m)
        assertEquals("Food", out[0].category); assertEquals("Travel", out[1].category)
        assertEquals("Other", out[2].category); assertEquals("Other", out[3].category)
    }

    @Test fun clearOnOther() {
        assertTrue(MerchantCategory.isOtherCategory("Other"))
        assertTrue(MerchantCategory.isOtherCategory(" other ")); assertFalse(MerchantCategory.isOtherCategory("Food"))
        var m = MerchantCategory.learnCategory(emptyMap(), "Netflix", "Subscriptions", false)
        m = MerchantCategory.learnCategory(m, "Netflix", "Subscriptions", true)
        val cleared = MerchantCategory.clearLearnedCategory(m, "netflix", false)
        assertNull(MerchantCategory.learnedCategoryFor(cleared, "Netflix", false))
        assertEquals("Subscriptions", MerchantCategory.learnedCategoryFor(cleared, "Netflix", true))
        assertSame(cleared, MerchantCategory.clearLearnedCategory(cleared, "Netflix", false))
        assertSame(cleared, MerchantCategory.clearLearnedCategory(cleared, "Uber", false))
    }

    @Test fun overlaySiblings() {
        var m = emptyMap<String, String>()
        m = MerchantCategory.learnCategory(m, "Netflix", "Subscriptions", false)
        m = MerchantCategory.learnCategory(m, "Hulu", "Subscriptions", false)
        val txs = listOf(
            MerchantTx("Hulu", "Subscriptions", false, userEdited = true),
            MerchantTx("Netflix", "Other", false),
            MerchantTx("Hulu", "Other", false),
            MerchantTx("Hulu", "Other", false, userEdited = true),
        )
        val out = MerchantCategory.applyLearnedCategories(txs, m)
        assertEquals("Subscriptions", out[0].category); assertEquals("Subscriptions", out[1].category)
        assertEquals("Subscriptions", out[2].category); assertEquals("Other", out[3].category)
        val cleared = MerchantCategory.clearLearnedCategory(MerchantCategory.clearLearnedCategory(m, "Netflix", false), "Hulu", false)
        val again = MerchantCategory.applyLearnedCategories(txs, cleared)
        assertEquals("Other", again[1].category); assertEquals("Other", again[2].category)
    }

    @Test fun sanitize() {
        val clean = MerchantCategory.sanitizeMerchantCategoryMap(mapOf("e:a" to "Food", "e:b" to 42, "e:c" to "  ", "x" to "y"))
        assertEquals(mapOf("e:a" to "Food", "x" to "y"), clean)
        assertNull(MerchantCategory.sanitizeMerchantCategoryMap(null))
        assertNull(MerchantCategory.sanitizeMerchantCategoryMap(listOf(1, 2)))
    }
}

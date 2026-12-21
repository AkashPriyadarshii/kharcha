package io.kharcha.nativeapp.ui

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Route-level state for the learned-categories screen, driven through the
 * in-memory store fallback (no Android Context needed, same pattern as
 * [AccountStoreTest]). The pure row/prune helpers are covered by
 * [CategoriesScreenStateTest]; this file exercises the actual route pipeline:
 * read the map -> derive rows -> forget -> persist the pruned map -> re-read.
 */
class LearnedCategoriesStateTest {

    @Test
    fun storeStartsEmptyAndRendersTheEmptyState() = runBlocking {
        val store = CategoriesStore(settingsStore = null)
        val categories = store.merchantCategoriesFlow().first()
        assertTrue(categories.isEmpty())
        assertTrue(learnedCategoryRows(categories).isEmpty())
    }

    @Test
    fun persistedMapReplacesTheWholeLearnedSet() = runBlocking {
        val store = CategoriesStore(settingsStore = null)
        store.persistMerchantCategories(mapOf("e:swiggy" to "Food", "i:swiggy" to "Income"))
        assertEquals(2, store.merchantCategoriesFlow().first().size)

        // Persisting is a replace, not a merge: the old merchant is gone.
        store.persistMerchantCategories(mapOf("e:uber" to "Travel"))
        val categories = store.merchantCategoriesFlow().first()
        assertEquals(mapOf("e:uber" to "Travel"), categories)
        assertEquals(listOf("uber"), learnedCategoryRows(categories).map { it.merchant })
    }

    @Test
    fun forgettingARowPrunesOnlyThatKeyFromThePersistedMap() = runBlocking {
        val store = CategoriesStore(settingsStore = null)
        store.persistMerchantCategories(
            mapOf("e:swiggy" to "Food", "i:swiggy" to "Income", "e:uber" to "Travel"),
        )

        // Exactly what LearnedCategoriesRoute's onForget does for one card.
        val before = store.merchantCategoriesFlow().first()
        store.persistMerchantCategories(pruneLearnedCategory(before, "e:swiggy"))

        val after = store.merchantCategoriesFlow().first()
        assertEquals(mapOf("i:swiggy" to "Income", "e:uber" to "Travel"), after)
        assertFalse(learnedCategoryRows(after).any { it.key == "e:swiggy" })
        // The income half of the same merchant survives, sorted by merchant.
        assertEquals(
            listOf("swiggy" to "Income", "uber" to "Expense"),
            learnedCategoryRows(after).map { it.merchant to it.direction },
        )
    }

    @Test
    fun forgettingAMissingKeyLeavesTheMapUnchanged() = runBlocking {
        val store = CategoriesStore(settingsStore = null)
        store.persistMerchantCategories(mapOf("e:swiggy" to "Food"))
        val before = store.merchantCategoriesFlow().first()

        store.persistMerchantCategories(pruneLearnedCategory(before, "e:missing"))

        assertEquals(before, store.merchantCategoriesFlow().first())
    }

    @Test
    fun forgettingTheLastRowReturnsToTheEmptyState() = runBlocking {
        val store = CategoriesStore(settingsStore = null)
        store.persistMerchantCategories(mapOf("e:swiggy" to "Food"))

        val before = store.merchantCategoriesFlow().first()
        store.persistMerchantCategories(pruneLearnedCategory(before, "e:swiggy"))

        assertTrue(learnedCategoryRows(store.merchantCategoriesFlow().first()).isEmpty())
    }
}

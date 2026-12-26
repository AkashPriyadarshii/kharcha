package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** 1:1 port of `src/utils/categoryRegistry.test.mjs` (13 JS tests) plus one native-only key-order test. */
class CategoryRegistryTest {
    private fun entry(
        id: String,
        name: String,
        parentId: String? = null,
        system: Boolean = false,
        hidden: Boolean = false,
        sortOrder: Long = 0L,
    ) = CategoryEntry(id, name, parentId, system, hidden, sortOrder)

    @Test fun slugifyCategoryIdLowercaseTrimNonAlnumRunsToDashStripEdges() {
        assertEquals("food-dining", CategoryRegistry.slugifyCategoryId("Food & Dining"))
        assertEquals("groceries", CategoryRegistry.slugifyCategoryId("  Groceries  "))
        assertEquals("food", CategoryRegistry.slugifyCategoryId("Food"))
        assertEquals("other", CategoryRegistry.slugifyCategoryId("Other"))
        assertEquals("home-utilities", CategoryRegistry.slugifyCategoryId("Home -- Utilities!!"))
        assertEquals("a-b-c-d", CategoryRegistry.slugifyCategoryId("a/b_c d"))
        assertEquals("pets", CategoryRegistry.slugifyCategoryId("---Pets---"))
    }

    @Test fun slugifyCategoryIdEmptyOrPunctuationOnlyIsCategory() {
        assertEquals("category", CategoryRegistry.slugifyCategoryId(""))
        assertEquals("category", CategoryRegistry.slugifyCategoryId("   "))
        assertEquals("category", CategoryRegistry.slugifyCategoryId("!!!"))
    }

    @Test fun builtinCategoriesExactlyCategoryNamesStableUniqueIds() {
        assertEquals(9, Money.CATEGORIES.size)
        assertEquals(Money.CATEGORIES.size, CategoryRegistry.BUILTIN_CATEGORIES.size)
        assertEquals(
            Money.CATEGORIES,
            CategoryRegistry.BUILTIN_CATEGORIES.map { it.name },
        )
        val ids = CategoryRegistry.BUILTIN_CATEGORIES.map { it.id }
        assertEquals(ids.toSet().size, ids.size)
        assertEquals(Money.CATEGORIES.map { CategoryRegistry.slugifyCategoryId(it) }, ids)
        CategoryRegistry.BUILTIN_CATEGORIES.forEachIndexed { i, e ->
            assertEquals(true, e.system)
            assertEquals(false, e.hidden)
            assertNull(e.parentId)
            assertEquals(i.toLong(), e.sortOrder)
        }
        val other = CategoryRegistry.BUILTIN_CATEGORIES.find { it.name == "Other" }
        assertNotNull(other)
        assertEquals("other", other!!.id)
    }

    @Test fun idForCategoryNameCaseInsensitiveExactTrimElseSlugMatch() {
        assertEquals("food", CategoryRegistry.idForCategoryName(CategoryRegistry.BUILTIN_CATEGORIES, "Food"))
        assertEquals("food", CategoryRegistry.idForCategoryName(CategoryRegistry.BUILTIN_CATEGORIES, "  food  "))
        assertEquals("food", CategoryRegistry.idForCategoryName(CategoryRegistry.BUILTIN_CATEGORIES, "FOOD"))
        assertEquals("food", CategoryRegistry.idForCategoryName(CategoryRegistry.BUILTIN_CATEGORIES, "food"))
        assertEquals("groceries", CategoryRegistry.idForCategoryName(CategoryRegistry.BUILTIN_CATEGORIES, "Groceries"))
        assertNull(CategoryRegistry.idForCategoryName(CategoryRegistry.BUILTIN_CATEGORIES, "Nope"))
        assertNull(CategoryRegistry.idForCategoryName(CategoryRegistry.BUILTIN_CATEGORIES, ""))
        val custom = listOf(entry("food-dining", "Food & Dining"))
        assertEquals("food-dining", CategoryRegistry.idForCategoryName(custom, "food dining"))
        assertEquals("food-dining", CategoryRegistry.idForCategoryName(custom, "Food&Dining"))
    }

    @Test fun categoryNameForIdPlusRoundtrip() {
        for (e in CategoryRegistry.BUILTIN_CATEGORIES) {
            assertEquals(e.name, CategoryRegistry.categoryNameForId(CategoryRegistry.BUILTIN_CATEGORIES, e.id))
            assertEquals(e.id, CategoryRegistry.idForCategoryName(CategoryRegistry.BUILTIN_CATEGORIES, e.name))
        }
        assertNull(CategoryRegistry.categoryNameForId(CategoryRegistry.BUILTIN_CATEGORIES, "nope"))
        assertNull(CategoryRegistry.categoryNameForId(CategoryRegistry.BUILTIN_CATEGORIES, ""))
    }

    @Test fun migrateCategoryLimitsKnownNamesToIdValuesRoundedPositiveFinite() {
        val out = CategoryRegistry.migrateCategoryLimits(
            CategoryRegistry.BUILTIN_CATEGORIES,
            linkedMapOf("Food" to 100_000.0, "groceries" to 50_000.4, "Transport" to 10_000.6),
        )
        assertEquals(mapOf("food" to 100_000L, "groceries" to 50_000L, "transport" to 10_001L), out)
    }

    @Test fun migrateCategoryLimitsUnknownKeysPreservedUnderSlugifiedKey() {
        val out = CategoryRegistry.migrateCategoryLimits(
            CategoryRegistry.BUILTIN_CATEGORIES,
            linkedMapOf("Pet Care" to 1234.0, "My Custom!!" to 999.0, "Food" to 100.0),
        )
        assertEquals(mapOf("pet-care" to 1234L, "my-custom" to 999L, "food" to 100L), out)
    }

    @Test fun migrateCategoryLimitsNonPositiveNonFiniteValuesDropped() {
        val out = CategoryRegistry.migrateCategoryLimits(
            CategoryRegistry.BUILTIN_CATEGORIES,
            linkedMapOf(
                "Food" to 0.0,
                "Groceries" to -5.0,
                "Transport" to Double.NaN,
                "Travel" to Double.POSITIVE_INFINITY,
                "Bills" to 0.4,
                "Health" to 100.0,
            ),
        )
        assertEquals(mapOf("health" to 100L), out)
    }

    @Test fun migrateCategoryLimitsEmptyInputAndNoMutation() {
        val input = linkedMapOf("Food" to 100.0, "Pet Care" to 200.0)
        val out = CategoryRegistry.migrateCategoryLimits(CategoryRegistry.BUILTIN_CATEGORIES, input)
        assertEquals(mapOf("Food" to 100.0, "Pet Care" to 200.0), input)
        assertNotSame(input, out)
        assertEquals(emptyMap<String, Long>(), CategoryRegistry.migrateCategoryLimits(CategoryRegistry.BUILTIN_CATEGORIES, emptyMap()))
    }

    // Native-only (jsObjectOrder is not covered by the JS test file):
    // JS own-property order puts array-index keys first in ascending order, and
    // the later colliding entry wins. Golden recorded from the JS oracle:
    // Object.keys -> ["2","10","food"], food -> 4.
    @Test fun migrateCategoryLimitsJsObjectKeyOrderAndCollisionWinner() {
        val out = CategoryRegistry.migrateCategoryLimits(
            CategoryRegistry.BUILTIN_CATEGORIES,
            linkedMapOf("10" to 1.0, "2" to 2.0, "Food" to 3.0, "food" to 4.0),
        )
        assertEquals(listOf("2", "10", "food"), out.keys.toList())
        assertEquals(4L, out["food"])
    }

    @Test fun visibleCategoriesHiddenFilteredSortOrderThenNameInputUnmutated() {
        val entries = listOf(
            entry("b", "Beta", sortOrder = 1),
            entry("a", "Alpha", sortOrder = 1),
            entry("c", "Gamma", hidden = true, sortOrder = 0),
            entry("d", "Delta", sortOrder = 0),
        )
        assertEquals(listOf("d", "a", "b"), CategoryRegistry.visibleCategories(entries).map { it.id })
        assertEquals(listOf("b", "a", "c", "d"), entries.map { it.id })
        assertEquals(emptyList<CategoryEntry>(), CategoryRegistry.visibleCategories(emptyList()))
        assertEquals(Money.CATEGORIES.size, CategoryRegistry.visibleCategories(CategoryRegistry.BUILTIN_CATEGORIES).size)
    }

    @Test fun ensureCustomCategoryAppendsCustomNewListIdempotent() {
        val once = CategoryRegistry.ensureCustomCategory(CategoryRegistry.BUILTIN_CATEGORIES, "  Pets  ")
        assertNotSame(CategoryRegistry.BUILTIN_CATEGORIES, once)
        assertEquals(CategoryRegistry.BUILTIN_CATEGORIES.size + 1, once.size)
        val pets = once[once.size - 1]
        assertEquals(
            CategoryEntry("pets", "Pets", null, false, false, CategoryRegistry.BUILTIN_CATEGORIES.size.toLong()),
            pets,
        )
        // idempotent: case-insensitive existing name -> same list reference
        assertSame(once, CategoryRegistry.ensureCustomCategory(once, "pets"))
        assertSame(once, CategoryRegistry.ensureCustomCategory(once, "  PETS "))
        // existing builtin -> same list
        assertSame(CategoryRegistry.BUILTIN_CATEGORIES, CategoryRegistry.ensureCustomCategory(CategoryRegistry.BUILTIN_CATEGORIES, "food"))
        assertSame(CategoryRegistry.BUILTIN_CATEGORIES, CategoryRegistry.ensureCustomCategory(CategoryRegistry.BUILTIN_CATEGORIES, " Food "))
    }

    @Test fun ensureCustomCategoryEmptyNameReturnsSameList() {
        assertSame(CategoryRegistry.BUILTIN_CATEGORIES, CategoryRegistry.ensureCustomCategory(CategoryRegistry.BUILTIN_CATEGORIES, ""))
        assertSame(CategoryRegistry.BUILTIN_CATEGORIES, CategoryRegistry.ensureCustomCategory(CategoryRegistry.BUILTIN_CATEGORIES, "   "))
    }

    @Test fun ensureCustomCategorySlugCollisionWithDifferentNameKeepsIdsUnique() {
        val entries = listOf(entry("food-dining", "Food & Dining"))
        val out = CategoryRegistry.ensureCustomCategory(entries, "Food Dining")
        assertEquals(2, out.size)
        assertEquals(2, out.map { it.id }.toSet().size)
        assertEquals("food-dining", out[0].id)
        assertNotEquals("food-dining", out[1].id)
    }
}

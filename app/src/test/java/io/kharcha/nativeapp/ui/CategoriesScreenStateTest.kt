package io.kharcha.nativeapp.ui

import io.kharcha.logic.CategoryEntry
import io.kharcha.logic.CategoryRegistry
import io.kharcha.logic.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class CategoriesScreenStateTest {

    private fun entry(
        id: String,
        name: String,
        system: Boolean = false,
        hidden: Boolean = false,
        sortOrder: Long = 100,
        parentId: String? = null,
    ) = CategoryEntry(id, name, parentId, system, hidden, sortOrder)

    private val utc: ZoneId = ZoneId.of("UTC")

    // ---- mergeCategoryRegistry ----

    @Test
    fun merge_keepsBuiltinsFirstAndAppliesHiddenFlags() {
        val merged = mergeCategoryRegistry(
            custom = listOf(entry("pets", "Pets")),
            hiddenIds = setOf("subscriptions", "pets"),
        )
        assertEquals(CategoryRegistry.BUILTIN_CATEGORIES.size + 1, merged.size)
        assertEquals(CategoryRegistry.BUILTIN_CATEGORIES.map { it.id }, merged.dropLast(1).map { it.id })
        assertTrue(merged.first { it.id == "subscriptions" }.hidden)
        assertTrue(merged.last().hidden)
        assertEquals("Pets", merged.last().name)
        assertFalse(merged.last().system)
    }

    @Test
    fun merge_dedupesByIdAndCaseInsensitiveName() {
        val merged = mergeCategoryRegistry(
            custom = listOf(
                entry("food", "Foo"), // id collides with builtin Food
                entry("snacks", "FOOD"), // name collides with builtin Food
                entry("pets", "Pets"),
                entry("pets", "Pets again"), // duplicate id
                entry("animals", "pets "), // duplicate name, trimmed + case-insensitive
            ),
        )
        val customs = merged.filter { !it.system }
        assertEquals(listOf("Pets"), customs.map { it.name })
        assertEquals(listOf("pets"), customs.map { it.id })
    }

    @Test
    fun merge_dropsBlankOverlongSystemAndOverCapEntries() {
        val merged = mergeCategoryRegistry(
            custom = listOf(
                entry("blank", "   "),
                entry("long", "x".repeat(81)),
                entry("sys", "System-ish", system = true),
                entry("a", "Alpha"),
                entry("b", "Beta"),
                entry("c", "Gamma"),
            ),
            maxCustom = 2,
        )
        assertEquals(listOf("Alpha", "Beta"), merged.filter { !it.system }.map { it.name })
    }

    @Test
    fun merge_nullsDanglingAndSelfParentsAndLinksLaterParent() {
        val merged = mergeCategoryRegistry(
            custom = listOf(
                entry("a", "Alpha", parentId = "missing"),
                entry("b", "Beta", parentId = "b"),
                entry("c", "Gamma", parentId = "b"),
            ),
        )
        val byId = merged.associateBy { it.id }
        assertNull(byId.getValue("a").parentId)
        assertNull(byId.getValue("b").parentId)
        assertEquals("b", byId.getValue("c").parentId)
    }

    @Test
    fun merge_keepsExistingBuiltinParentId() {
        val merged = mergeCategoryRegistry(
            custom = listOf(entry("snacks", "Snacks", parentId = "food")),
        )
        assertEquals("food", merged.first { it.id == "snacks" }.parentId)
    }

    // ---- categorySections ----

    @Test
    fun sections_splitSystemAndCustomAndSortByOrderThenName() {
        val entries = CategoryRegistry.BUILTIN_CATEGORIES + listOf(
            entry("mango", "Mango", sortOrder = 10),
            entry("zebra", "Zebra", sortOrder = 50),
            entry("apple", "Apple", sortOrder = 50),
        )
        val sections = categorySections(entries)
        assertEquals(CategoryRegistry.BUILTIN_CATEGORIES.size, sections.system.size)
        assertTrue(sections.system.all { it.entry.system })
        assertEquals(listOf("Mango", "Apple", "Zebra"), sections.custom.map { it.entry.name })
        assertEquals(entries.size, sections.all.size)
    }

    @Test
    fun sections_attachLimitCountAndParentName() {
        val entries = listOf(
            entry("food", "Food", system = true, sortOrder = 0),
            entry("snacks", "Snacks", parentId = "food", sortOrder = 1),
        )
        val sections = categorySections(
            entries = entries,
            limitsPaise = mapOf("snacks" to 50_000L, "food" to 0L, "unknown" to 1_000L),
            counts = mapOf(categoryNameKey(" Snacks ") to 3),
        )
        val snacks = sections.custom.single()
        assertEquals(50_000L, snacks.limitPaise)
        assertEquals(3, snacks.countThisMonth)
        assertEquals("Food", snacks.parentName)
        assertNull(sections.system.single().limitPaise) // non-positive limit dropped
    }

    // ---- countTransactionsThisMonth ----

    @Test
    fun counts_skipDeletedAndOtherMonths() {
        val now = 1_767_000_000_000L // 2025-12-27T..Z
        val dec = now - 1_000L
        val nov = now - 31L * 24 * 60 * 60 * 1000
        val counts = countTransactionsThisMonth(
            transactions = listOf(
                CategoryTx("Food", dec),
                CategoryTx("Food", dec, isDeleted = true),
                CategoryTx("Food", nov),
                CategoryTx("Groceries", dec),
            ),
            nowMs = now,
            zone = utc,
        )
        assertEquals(1, counts["food"])
        assertEquals(1, counts["groceries"])
    }

    @Test
    fun counts_normalizeCaseAndWhitespace() {
        val now = 1_767_000_000_000L
        val counts = countTransactionsThisMonth(
            listOf(CategoryTx(" Food ", now), CategoryTx("food", now - 1), CategoryTx("FOOD", now - 2)),
            nowMs = now,
            zone = utc,
        )
        assertEquals(3, counts["food"])
    }

    // ---- formatting ----

    @Test
    fun monthlyCount_isSingularOnlyForOne() {
        assertEquals("0 this month", formatMonthlyCount(0))
        assertEquals("1 this month", formatMonthlyCount(1))
        assertEquals("2 this month", formatMonthlyCount(2))
    }

    @Test
    fun limitLabel_formatsOnlyPositiveValues() {
        assertNull(formatLimitLabel(null))
        assertNull(formatLimitLabel(0L))
        assertNull(formatLimitLabel(-500L))
        assertEquals("Limit ₹1,000", formatLimitLabel(100_000L))
        assertEquals("Limit ₹1,234.56", formatLimitLabel(123_456L))
        assertEquals("Limit ${Money.formatPaise(123_456L)}", formatLimitLabel(123_456L))
    }

    @Test
    fun rowSubtitle_joinsCountHiddenParentAndLimit() {
        val row = CategoryRow(
            entry = entry("snacks", "Snacks", hidden = true),
            limitPaise = 100_000L,
            countThisMonth = 1,
            parentName = "Food",
        )
        assertEquals("1 this month · Hidden · under Food · limit ₹1,000", categoryRowSubtitle(row))
    }

    @Test
    fun rowSubtitle_omitsOptionalParts() {
        val row = CategoryRow(entry("food", "Food"), limitPaise = null, countThisMonth = 0, parentName = null)
        assertEquals("0 this month", categoryRowSubtitle(row))
    }

    // ---- learned categories ----

    @Test
    fun learnedMerchant_stripsDirectionPrefixAndFallsBackToKey() {
        assertEquals("swiggy ltd", learnedMerchantOf("e:swiggy ltd"))
        assertEquals("salary", learnedMerchantOf("i:salary"))
        assertEquals("swiggy", learnedMerchantOf("swiggy"))
        assertEquals("i:", learnedMerchantOf("i:"))
    }

    @Test
    fun learnedDirection_incomeOnlyForIPrefix() {
        assertEquals("Income", learnedDirectionOf("i:salary"))
        assertEquals("Expense", learnedDirectionOf("e:swiggy"))
        assertEquals("Expense", learnedDirectionOf("swiggy"))
    }

    @Test
    fun learnedRows_sortByMerchantThenDirection() {
        val rows = learnedCategoryRows(
            mapOf(
                "e:zomato" to "Food",
                "i:zomato" to "Income",
                "e:amazon" to "Shopping",
            ),
        )
        assertEquals(
            listOf("amazon" to "Expense", "zomato" to "Expense", "zomato" to "Income"),
            rows.map { it.merchant to it.direction },
        )
        assertEquals(listOf("Shopping", "Food", "Income"), rows.map { it.category })
    }

    @Test
    fun prune_removesOnlyTheGivenKey() {
        val map = linkedMapOf("e:a" to "Food", "i:a" to "Income")
        val pruned = pruneLearnedCategory(map, "e:a")
        assertEquals(mapOf("i:a" to "Income"), pruned)
        assertSame(map, pruneLearnedCategory(map, "missing"))
        assertEquals(2, map.size) // input untouched
    }
}

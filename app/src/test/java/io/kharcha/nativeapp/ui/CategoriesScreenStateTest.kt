package io.kharcha.nativeapp.ui

import io.kharcha.data.BudgetKind
import io.kharcha.data.BudgetRow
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

    // ---- category rename propagation ----

    private fun budget(
        id: String,
        category: String,
        kind: BudgetKind = BudgetKind.LIMIT,
        base: Long = 50_000L,
    ) = BudgetRow(
        id = id,
        category = category,
        kind = kind,
        basePaise = base,
        rolloverEnabled = false,
        cycleStartDay = 1L,
        createdAtMs = 0L,
        active = true,
    )

    private fun planOf(
        custom: List<CategoryEntry>,
        id: String,
        name: String,
        limits: Map<String, Long> = emptyMap(),
        merchantCategories: Map<String, String> = emptyMap(),
        budgets: List<BudgetRow> = emptyList(),
        transactions: List<RenameTx> = emptyList(),
    ): CategoryRenamePlan {
        val entries = CategoryRegistry.BUILTIN_CATEGORIES + custom
        val result = planCategoryRename(
            entries = entries,
            registry = CategoryRegistryState(custom, emptySet(), limits),
            merchantCategories = merchantCategories,
            budgets = budgets,
            transactions = transactions,
            id = id,
            rawName = name,
        )
        return (result as CategoryRenameResult.Ready).plan
    }

    private fun rejectionOf(custom: List<CategoryEntry>, id: String, name: String): CategoryRenameRejection {
        val entries = CategoryRegistry.BUILTIN_CATEGORIES + custom
        val result = planCategoryRename(
            entries = entries,
            registry = CategoryRegistryState(custom = custom),
            merchantCategories = emptyMap(),
            budgets = emptyList(),
            transactions = emptyList(),
            id = id,
            rawName = name,
        )
        return (result as CategoryRenameResult.Invalid).reason
    }

    @Test
    fun rename_normalizesTrimCollapseAndCapsAt60() {
        assertEquals("Pets", normalizeCategoryRename("  Pets  "))
        assertEquals("Pet supplies", normalizeCategoryRename("Pet   supplies"))
        assertEquals("", normalizeCategoryRename("   "))
        assertEquals(60, normalizeCategoryRename("x".repeat(80)).length)
    }

    @Test
    fun rename_rejectsUnknownSystemEmptyUnchangedAndDuplicate() {
        val custom = listOf(entry("pets", "Pets"), entry("snacks", "Snacks"))
        val builtin = CategoryRegistry.BUILTIN_CATEGORIES.first()
        assertEquals(CategoryRenameRejection.UNKNOWN, rejectionOf(custom, "missing", "X"))
        assertEquals(CategoryRenameRejection.SYSTEM, rejectionOf(custom, builtin.id, "X"))
        assertEquals(CategoryRenameRejection.EMPTY, rejectionOf(custom, "pets", "   "))
        assertEquals(CategoryRenameRejection.UNCHANGED, rejectionOf(custom, "pets", "Pets"))
        assertEquals(CategoryRenameRejection.DUPLICATE, rejectionOf(custom, "pets", " snacks "))
        assertEquals(CategoryRenameRejection.DUPLICATE, rejectionOf(custom, "pets", builtin.name.uppercase()))
    }

    @Test
    fun rename_keepsEntryIdAndParentLinks() {
        val parent = entry("pets", "Pets", sortOrder = 100)
        val child = entry("petfood", "Pet Food", parentId = "pets", sortOrder = 101)
        val plan = planOf(listOf(parent, child), "pets", "Animals")
        assertEquals("pets", plan.entryId)
        assertEquals("Animals", plan.nextCustom.first { it.id == "pets" }.name)
        assertEquals("pets", plan.nextCustom.first { it.id == "petfood" }.parentId)
    }

    @Test
    fun rename_movesLegacyNameLimitAndKeepsIdLimit() {
        val pets = entry("pets", "Pets")
        val plan = planOf(
            listOf(pets),
            "pets",
            "Animals",
            limits = linkedMapOf("pets" to 10_000L, "Pets" to 20_000L, "Other" to 5L),
        )
        assertEquals(10_000L, plan.limitsPaise["pets"])
        assertEquals(20_000L, plan.limitsPaise["Animals"])
        assertFalse(plan.limitsPaise.containsKey("Pets"))
        assertEquals(5L, plan.limitsPaise["Other"])
        assertEquals(1, plan.limitsMoved)
    }

    @Test
    fun rename_dropsOldLimitWhenNewNameLimitAlreadyExists() {
        val pets = entry("pets", "Pets")
        val plan = planOf(
            listOf(pets),
            "pets",
            "Animals",
            limits = linkedMapOf("Pets" to 1_000L, "Animals" to 2_000L),
        )
        assertEquals(2_000L, plan.limitsPaise["Animals"]) // never summed
        assertFalse(plan.limitsPaise.containsKey("Pets"))
        assertEquals(0, plan.limitsMoved)
    }

    @Test
    fun remapLimitKeys_movesInOrderAndDropsTargetCollisions() {
        val res = remapLimitKeys(linkedMapOf("a" to 1L, "b" to 2L), listOf("a" to "b", "b" to "c"))
        // a is dropped (b already holds 2), then b moves on to c.
        assertEquals(mapOf("c" to 2L), res.limitsPaise)
        assertEquals(1, res.moved)
    }

    @Test
    fun rename_renamesBudgetRowsPreservingFields() {
        val pets = entry("pets", "Pets")
        val row = budget("b1", "Pets", base = 99_000L)
        val plan = planOf(listOf(pets), "pets", "Animals", budgets = listOf(row))
        assertEquals(listOf(row.copy(category = "Animals")), plan.budgetSaves)
        assertTrue(plan.budgetDeletes.isEmpty())
    }

    @Test
    fun rename_dropsOldBudgetWhenNewNameRowExists() {
        val pets = entry("pets", "Pets")
        val plan = planOf(
            listOf(pets),
            "pets",
            "Animals",
            budgets = listOf(budget("b1", "Pets"), budget("b2", "Animals")),
        )
        assertTrue(plan.budgetSaves.isEmpty())
        assertEquals(listOf("b1"), plan.budgetDeletes)
    }

    @Test
    fun rename_rewritesLearnedCategoryValuesAndCounts() {
        val pets = entry("pets", "Pets")
        val learned = linkedMapOf("e:vet" to "Pets", "i:salary" to "Income", "e:shop" to "Pets")
        val plan = planOf(listOf(pets), "pets", "Animals", merchantCategories = learned)
        assertEquals(
            linkedMapOf("e:vet" to "Animals", "i:salary" to "Income", "e:shop" to "Animals"),
            plan.merchantCategories,
        )
        assertEquals(2, plan.aliasesRenamed)
    }

    @Test
    fun rename_selectsOnlyExactTransactionCategoryMatches() {
        val pets = entry("pets", "Pets")
        val plan = planOf(
            listOf(pets),
            "pets",
            "Animals",
            transactions = listOf(
                RenameTx(1L, "Pets"),
                RenameTx(2L, "pets"),
                RenameTx(3L, "Pets"),
                RenameTx(4L, "Pet Food"),
            ),
        )
        assertEquals(listOf(1L, 3L), plan.transactionIds)
    }

    @Test
    fun outcome_formatsCountsAndHonestExtras() {
        assertEquals(
            "Renamed 2 transactions, 1 budget, 3 aliases, 0 rules",
            formatCategoryRenameOutcome(
                CategoryRenameOutcome(transactionsRenamed = 2, budgetsRenamed = 1, aliasesRenamed = 3),
            ),
        )
        val partial = formatCategoryRenameOutcome(
            CategoryRenameOutcome(
                transactionsRenamed = 1,
                transactionFailures = listOf(7L),
                budgetsDropped = 1,
                persistErrors = listOf("Category registry not saved: boom"),
            ),
        )
        assertTrue(partial.startsWith("Renamed 1 transaction, 0 budgets, 0 aliases, 0 rules"))
        assertTrue(partial.contains("dropped 1 duplicate budget row"))
        assertTrue(partial.contains("1 transaction failed (ids 7)"))
        assertTrue(partial.contains("Category registry not saved: boom"))
        assertTrue(CategoryRenameOutcome(transactionFailures = listOf(1L)).hasFailures)
        assertTrue(CategoryRenameOutcome(persistErrors = listOf("x")).hasFailures)
        assertFalse(CategoryRenameOutcome(transactionsRenamed = 2).hasFailures)
    }

    @Test
    fun outcome_reportsRulesCountSingularAndTheirFailure() {
        assertEquals(
            "Renamed 0 transactions, 0 budgets, 0 aliases, 1 rule",
            formatCategoryRenameOutcome(CategoryRenameOutcome(rulesRenamed = 1)),
        )
        val failed = formatCategoryRenameOutcome(
            CategoryRenameOutcome(
                rulesRenamed = 2,
                persistErrors = listOf("Smart rules not saved: boom"),
            ),
        )
        assertEquals(
            "Renamed 0 transactions, 0 budgets, 0 aliases, 2 rules · Smart rules not saved: boom",
            failed,
        )
        assertTrue(CategoryRenameOutcome(persistErrors = listOf("Smart rules not saved: boom")).hasFailures)
    }
}

package io.kharcha.nativeapp.ui

import io.kharcha.data.BudgetRow
import io.kharcha.logic.CategoryEntry
import io.kharcha.logic.CategoryRegistry
import io.kharcha.logic.MerchantCategory
import io.kharcha.logic.Money
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** Same 200-custom cap as the JS store and the backup sanitizer. */
const val MAX_CUSTOM_CATEGORIES = 200

/** One transaction-shaped row, decoupled from the repository type for pure tests. */
data class CategoryTx(
    val category: String,
    val timestampMs: Long,
    val isDeleted: Boolean = false,
)

data class CategoryRow(
    val entry: CategoryEntry,
    val limitPaise: Long?,
    val countThisMonth: Int,
    val parentName: String?,
)

/** System/custom split of the merged registry, each list already display-sorted. */
data class CategorySections(
    val system: List<CategoryRow>,
    val custom: List<CategoryRow>,
) {
    val all: List<CategoryRow> get() = system + custom
}

/** Learned merchant row: `e:`/`i:` prefixed key split into display parts. */
data class LearnedCategoryRow(
    val key: String,
    val merchant: String,
    val direction: String,
    val category: String,
)

/** JS `String.prototype.trim` for our ASCII/Unicode-space inputs. */
private fun jsTrim(s: String): String = s.trim()

/** JS `trim().replace(/\s+/g, " ")`. */
private fun jsCollapse(s: String): String = jsTrim(s).replace(Regex("\\s+"), " ")

/** Locale-independent stand-in for JS `localeCompare`: case-insensitive, then exact. */
private fun nameCompare(a: String, b: String): Int {
    val ignoreCase = a.compareTo(b, ignoreCase = true)
    return if (ignoreCase != 0) ignoreCase else a.compareTo(b)
}

/** Category name -> count key: trimmed, lowercased (JS `trim().toLowerCase()`). */
fun categoryNameKey(name: String): String = jsTrim(name).lowercase(Locale.ROOT)

/**
 * Rebuilds the registry from builtins + customs with hidden flags applied:
 * builtins first in their canonical order, then accepted customs in input
 * order. A custom entry is dropped when its id or case-insensitive name
 * collides with an already-accepted entry (first wins), when it is marked
 * system, when its name is blank/over 80 chars, or beyond the 200 cap.
 * Dangling/self parentIds are nulled in a second pass so a parent declared
 * later in the list still links.
 */
fun mergeCategoryRegistry(
    custom: List<CategoryEntry>,
    hiddenIds: Set<String> = emptySet(),
    maxCustom: Int = MAX_CUSTOM_CATEGORIES,
): List<CategoryEntry> {
    val takenIds = CategoryRegistry.BUILTIN_CATEGORIES.mapTo(HashSet()) { it.id }
    val takenNames = CategoryRegistry.BUILTIN_CATEGORIES.mapTo(HashSet()) { categoryNameKey(it.name) }
    val accepted = mutableListOf<CategoryEntry>()
    for (entry in custom) {
        if (accepted.size >= maxCustom) break
        if (entry.system) continue
        val name = jsCollapse(jsTrim(entry.name))
        if (name.isEmpty() || name.length > 80) continue
        val nameKey = categoryNameKey(name)
        if (nameKey in takenNames) continue
        val id = jsTrim(entry.id).ifEmpty { CategoryRegistry.slugifyCategoryId(name) }
        if (id in takenIds) continue
        takenIds += id
        takenNames += nameKey
        accepted += entry.copy(
            id = id,
            name = name,
            system = false,
            hidden = id in hiddenIds,
            parentId = jsTrim(entry.parentId.orEmpty()).ifEmpty { null },
        )
    }
    val knownIds = takenIds
    val customs = accepted.map { entry ->
        entry.copy(parentId = entry.parentId?.takeIf { it in knownIds && it != entry.id })
    }
    val builtins = CategoryRegistry.BUILTIN_CATEGORIES.map { it.copy(hidden = it.id in hiddenIds) }
    return builtins + customs
}

private fun displayOrder(a: CategoryEntry, b: CategoryEntry): Int {
    val byOrder = a.sortOrder.compareTo(b.sortOrder)
    return if (byOrder != 0) byOrder else nameCompare(a.name, b.name)
}

/**
 * Builds display rows for the full registry: `limitsPaise` is keyed by entry id,
 * `counts` by [categoryNameKey]. Rows carry the parent's display name and are
 * split into system/custom sections (each sorted by sortOrder then name).
 */
fun categorySections(
    entries: List<CategoryEntry>,
    limitsPaise: Map<String, Long> = emptyMap(),
    counts: Map<String, Int> = emptyMap(),
): CategorySections {
    val byId = entries.associateBy { it.id }
    val rows = entries.sortedWith(::displayOrder).map { entry ->
        CategoryRow(
            entry = entry,
            limitPaise = limitsPaise[entry.id]?.takeIf { it > 0 },
            countThisMonth = counts[categoryNameKey(entry.name)] ?: 0,
            parentName = entry.parentId?.let { byId[it]?.name },
        )
    }
    return CategorySections(
        system = rows.filter { it.entry.system },
        custom = rows.filter { !it.entry.system },
    )
}

/**
 * Non-deleted transaction counts for the calendar month containing [nowMs], in
 * [zone] (the JS screen uses the device's local year/month).
 */
fun countTransactionsThisMonth(
    transactions: List<CategoryTx>,
    nowMs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): Map<String, Int> {
    val now = Instant.ofEpochMilli(nowMs).atZone(zone)
    val counts = LinkedHashMap<String, Int>()
    for (tx in transactions) {
        if (tx.isDeleted) continue
        val at = Instant.ofEpochMilli(tx.timestampMs).atZone(zone)
        if (at.year != now.year || at.monthValue != now.monthValue) continue
        val key = categoryNameKey(tx.category)
        counts[key] = (counts[key] ?: 0) + 1
    }
    return counts
}

/** JS parity: "1 this month" / "n this month". */
fun formatMonthlyCount(count: Int): String = if (count == 1) "1 this month" else "$count this month"

/** "Limit ₹1,000" for a positive paise value; null when absent or non-positive. */
fun formatLimitLabel(limitPaise: Long?): String? =
    limitPaise?.takeIf { it > 0 }?.let { "Limit ${Money.formatPaise(it)}" }

/** Row subtitle: count · Hidden · under parent · limit. */
fun categoryRowSubtitle(row: CategoryRow): String {
    val parts = mutableListOf(formatMonthlyCount(row.countThisMonth))
    if (row.entry.hidden) parts += "Hidden"
    row.parentName?.let { parts += "under $it" }
    formatLimitLabel(row.limitPaise)?.let { parts += it.lowercase(Locale.ROOT) }
    return parts.joinToString(" · ")
}

/** Merchant part of an `e:merchant` / `i:merchant` learned key. */
fun learnedMerchantOf(key: String): String {
    val idx = key.indexOf(':')
    val merchant = (if (idx >= 0) key.substring(idx + 1) else key).trim()
    return merchant.ifEmpty { key }
}

/** `i:` keys are income, everything else is expense (JS `startsWith('i:')`). */
fun learnedDirectionOf(key: String): String = if (key.startsWith("i:")) "Income" else "Expense"

/** Learned rows sorted by merchant, then direction. */
fun learnedCategoryRows(map: Map<String, String>): List<LearnedCategoryRow> =
    map.entries
        .map { (key, category) ->
            LearnedCategoryRow(
                key = key,
                merchant = learnedMerchantOf(key),
                direction = learnedDirectionOf(key),
                category = category,
            )
        }
        .sortedWith(compareBy({ it.merchant }, { it.direction }))

/** Forgets one learned key; returns the same map when the key is absent. */
fun pruneLearnedCategory(map: Map<String, String>, key: String): Map<String, String> {
    if (!map.containsKey(key)) return map
    val next = LinkedHashMap(map)
    next.remove(key)
    return next
}

// ---- Category rename propagation ----

/** JS `normalizeCategoryRename`: trim, collapse whitespace runs, cap 60, trim again. */
fun normalizeCategoryRename(raw: String): String = jsCollapse(raw).take(60).trim()

/** Why a rename was rejected; null-equivalent when [CategoryRenameResult.Ready]. */
enum class CategoryRenameRejection { UNKNOWN, SYSTEM, EMPTY, UNCHANGED, DUPLICATE }

fun categoryRenameRejectionMessage(reason: CategoryRenameRejection): String = when (reason) {
    CategoryRenameRejection.UNKNOWN -> "Category not found"
    CategoryRenameRejection.SYSTEM -> "Built-in categories cannot be renamed"
    CategoryRenameRejection.EMPTY -> "Enter a category name"
    CategoryRenameRejection.UNCHANGED -> "Enter a different name"
    CategoryRenameRejection.DUPLICATE -> "That category already exists"
}

/** Minimal transaction shape needed to plan a rename (id + exact category). */
data class RenameTx(val id: Long, val category: String)

/** Result of moving limit entries from old id/name keys onto the new ones. */
data class LimitKeyRemap(val limitsPaise: Map<String, Long>, val moved: Int)

/**
 * Moves map values along `remaps` in order (from -> to). A value whose target
 * key already exists is dropped, never summed, matching the JS rename's
 * "existing newName value wins" rule. The id remap is identity for a rename
 * (the entry id is preserved), so only legacy name-keyed entries move.
 */
fun remapLimitKeys(limitsPaise: Map<String, Long>, remaps: List<Pair<String, String>>): LimitKeyRemap {
    val out = LinkedHashMap(limitsPaise)
    var moved = 0
    for ((from, to) in remaps) {
        if (from == to) continue
        val value = out[from] ?: continue
        out.remove(from)
        if (!out.containsKey(to)) {
            out[to] = value
            moved += 1
        }
    }
    return LimitKeyRemap(out, moved)
}

/**
 * Everything a category rename changes, computed purely: the renamed custom
 * registry row (same id, so parent links stay intact), remapped limits, budget
 * rows to save or drop, rewritten learned merchant categories and the ids of
 * live transactions whose category equals the old name exactly.
 */
data class CategoryRenamePlan(
    val entryId: String,
    val oldName: String,
    val newName: String,
    val nextCustom: List<CategoryEntry>,
    val limitsPaise: Map<String, Long>,
    val limitsMoved: Int,
    val budgetSaves: List<BudgetRow>,
    val budgetDeletes: List<String>,
    val merchantCategories: Map<String, String>,
    val aliasesRenamed: Int,
    val transactionIds: List<Long>,
)

sealed interface CategoryRenameResult {
    data class Invalid(val reason: CategoryRenameRejection) : CategoryRenameResult
    data class Ready(val plan: CategoryRenamePlan) : CategoryRenameResult
}

/**
 * Plans a custom-category rename. Builtins are never renameable and a name
 * colliding with any other registry entry (case-insensitive, hidden included)
 * is rejected. Budgets: rename every row of the old category, or drop them
 * when a row of the new name already exists. Learned aliases: values equal to
 * the old name are rewritten and run through the persistence sanitizer.
 */
fun planCategoryRename(
    entries: List<CategoryEntry>,
    registry: CategoryRegistryState,
    merchantCategories: Map<String, String>,
    budgets: List<BudgetRow>,
    transactions: List<RenameTx>,
    id: String,
    rawName: String,
): CategoryRenameResult {
    val entry = entries.firstOrNull { it.id == id }
        ?: return CategoryRenameResult.Invalid(CategoryRenameRejection.UNKNOWN)
    if (entry.system) return CategoryRenameResult.Invalid(CategoryRenameRejection.SYSTEM)
    if (registry.custom.none { it.id == id }) {
        return CategoryRenameResult.Invalid(CategoryRenameRejection.UNKNOWN)
    }
    val oldName = entry.name
    val newName = normalizeCategoryRename(rawName)
    if (newName.isEmpty()) return CategoryRenameResult.Invalid(CategoryRenameRejection.EMPTY)
    if (newName == oldName) return CategoryRenameResult.Invalid(CategoryRenameRejection.UNCHANGED)
    val newKey = categoryNameKey(newName)
    if (entries.any { it.id != id && categoryNameKey(it.name) == newKey }) {
        return CategoryRenameResult.Invalid(CategoryRenameRejection.DUPLICATE)
    }

    val nextCustom = registry.custom.map { if (it.id == id) it.copy(name = newName) else it }
    val limits = remapLimitKeys(registry.limitsPaise, listOf(id to id, oldName to newName))

    val affectedBudgets = budgets.filter { it.category == oldName }
    val hasNewBudgetRow = budgets.any { it.category == newName }
    val budgetSaves = if (hasNewBudgetRow) emptyList() else affectedBudgets.map { it.copy(category = newName) }
    val budgetDeletes = if (hasNewBudgetRow) affectedBudgets.map { it.id } else emptyList()

    val merchantNext = if (merchantCategories.values.any { it == oldName }) {
        val rewritten = LinkedHashMap<String, String>()
        for ((key, value) in merchantCategories) rewritten[key] = if (value == oldName) newName else value
        MerchantCategory.sanitizeMerchantCategoryMap(rewritten) ?: emptyMap()
    } else {
        merchantCategories
    }
    // A rewritten value over the sanitizer's 40-char cap is dropped on reload
    // exactly like the JS persistence boundary, so it is not counted as renamed.
    val aliasesRenamed = merchantCategories.keys.count {
        merchantCategories[it] == oldName && merchantNext[it] == newName
    }

    return CategoryRenameResult.Ready(
        CategoryRenamePlan(
            entryId = id,
            oldName = oldName,
            newName = newName,
            nextCustom = nextCustom,
            limitsPaise = limits.limitsPaise,
            limitsMoved = limits.moved,
            budgetSaves = budgetSaves,
            budgetDeletes = budgetDeletes,
            merchantCategories = merchantNext,
            aliasesRenamed = aliasesRenamed,
            transactionIds = transactions.filter { it.category == oldName }.map { it.id },
        ),
    )
}

/** What the rename actually wrote, including anything that failed. */
data class CategoryRenameOutcome(
    val transactionsRenamed: Int = 0,
    val transactionFailures: List<Long> = emptyList(),
    val budgetsRenamed: Int = 0,
    val budgetsDropped: Int = 0,
    val aliasesRenamed: Int = 0,
    val rulesRenamed: Int = 0,
    val persistErrors: List<String> = emptyList(),
) {
    val hasFailures: Boolean
        get() = transactionFailures.isNotEmpty() || persistErrors.isNotEmpty()
}

/** Banner text: "Renamed N transactions, M budgets, K aliases, R rules" plus honest extras. */
fun formatCategoryRenameOutcome(outcome: CategoryRenameOutcome): String {
    val head = "Renamed " + listOf(
        countLabel(outcome.transactionsRenamed, "transaction"),
        countLabel(outcome.budgetsRenamed, "budget"),
        countLabel(outcome.aliasesRenamed, "alias", "aliases"),
        countLabel(outcome.rulesRenamed, "rule"),
    ).joinToString(", ")
    val extras = mutableListOf<String>()
    if (outcome.budgetsDropped > 0) {
        extras += "dropped ${countLabel(outcome.budgetsDropped, "duplicate budget row")}"
    }
    if (outcome.transactionFailures.isNotEmpty()) {
        extras += "${countLabel(outcome.transactionFailures.size, "transaction")} failed " +
            "(ids ${outcome.transactionFailures.joinToString(", ")})"
    }
    extras += outcome.persistErrors
    return if (extras.isEmpty()) head else "$head · ${extras.joinToString(" · ")}"
}

private fun countLabel(n: Int, singular: String, plural: String = "${singular}s"): String =
    "$n ${if (n == 1) singular else plural}"

/** One-shot banner state for the categories screen. */
data class CategoryRenameFeedback(val message: String, val isError: Boolean = false)

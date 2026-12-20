package io.kharcha.nativeapp.ui

import io.kharcha.logic.CategoryEntry
import io.kharcha.logic.CategoryRegistry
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

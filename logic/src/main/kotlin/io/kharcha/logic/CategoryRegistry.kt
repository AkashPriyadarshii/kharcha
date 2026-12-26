package io.kharcha.logic

import java.util.Locale

/**
 * Port of `src/utils/categoryRegistry.ts`.
 *
 * [CategoryEntry] field order mirrors the JS object literal (id, name, parentId,
 * system, hidden, sortOrder) so serialized JSON keeps the same key order.
 * `sortOrder` is a JS safe integer -> Long (PORTING_RULES §4). `Record` inputs
 * and outputs are Maps iterated in JS own-property order.
 */
data class CategoryEntry(
    val id: String,
    val name: String,
    val parentId: String?,
    val system: Boolean,
    val hidden: Boolean,
    val sortOrder: Long,
)

object CategoryRegistry {
    private val NON_ALNUM = Regex("[^a-z0-9]+")

    // JS `$` without the m flag is end of input; Java `$` also matches before a
    // final line terminator, so anchor the trailing strip with \z.
    private val EDGE_DASHES = Regex("^-+|-+\\z")

    /** Lowercase, trim, collapse non-alphanumeric runs to '-', strip edge dashes; empty -> 'category'. */
    fun slugifyCategoryId(name: String): String {
        val slug = JsCompat.trimJs(name)
            .lowercase(Locale.ROOT)
            .replace(NON_ALNUM, "-")
            .replace(EDGE_DASHES, "")
        return if (slug.isEmpty()) "category" else slug
    }

    val BUILTIN_CATEGORIES: List<CategoryEntry> = Money.CATEGORIES.mapIndexed { i, name ->
        CategoryEntry(slugifyCategoryId(name), name, null, true, false, i.toLong())
    }

    /** Case-insensitive exact name match (trimmed), else slug match on id or name. */
    fun idForCategoryName(entries: List<CategoryEntry>, name: String): String? {
        val trimmed = JsCompat.trimJs(name)
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase(Locale.ROOT)
        val exact = entries.firstOrNull { JsCompat.trimJs(it.name).lowercase(Locale.ROOT) == lower }
        if (exact != null) return exact.id
        val slug = slugifyCategoryId(trimmed)
        val bySlug = entries.firstOrNull { it.id == slug || slugifyCategoryId(it.name) == slug }
        return bySlug?.id
    }

    fun categoryNameForId(entries: List<CategoryEntry>, id: String): String? {
        if (id.isEmpty()) return null
        return entries.firstOrNull { it.id == id }?.name
    }

    /**
     * Re-keys string-keyed limits (e.g. categoryLimitsPaise) by category id.
     * Known names map to their entry id; unknown keys are preserved under their
     * slugified key so user data is never silently lost. Values must be positive
     * finite numbers (rounded); others are dropped. On key collision the later
     * entry wins.
     *
     * Values are Double because the JS contract takes arbitrary numbers and the
     * oracle tests exercise fractional/NaN/Infinity inputs. The rounded result is
     * Long paise. Rounded values beyond the safe-integer cap are dropped:
     * JS would keep the rounded double, but `Math.round` saturates at
     * Long.MAX_VALUE here, so keeping it would silently store a wrong limit
     * (same reject rule as `Money.parseRupeesToPaise`).
     *
     * Callers must pass an insertion-ordered map (e.g. LinkedHashMap): JS
     * own-property order only reorders array-index keys, so a HashMap's
     * arbitrary iteration order would change the collision winner.
     */
    fun migrateCategoryLimits(
        entries: List<CategoryEntry>,
        limitsPaise: Map<String, Double>,
    ): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        for ((key, value) in jsObjectOrder(limitsPaise)) {
            if (!value.isFinite() || value <= 0.0) continue
            val rounded = java.lang.Math.round(value)
            if (rounded <= 0L || rounded > JsCompat.MAX_SAFE_LONG) continue
            val id = idForCategoryName(entries, key) ?: slugifyCategoryId(key)
            out[id] = rounded
        }
        return jsObjectOrder(out)
    }

    /** Non-hidden entries sorted by sortOrder ascending, then name. Does not mutate input. */
    fun visibleCategories(entries: List<CategoryEntry>): List<CategoryEntry> =
        entries.filter { !it.hidden }.sortedWith { a, b ->
            val byOrder = a.sortOrder.compareTo(b.sortOrder)
            if (byOrder != 0) byOrder else JsCompat.localeCompare(a.name, b.name)
        }

    /**
     * Returns a new list with a custom entry appended when `name` (trimmed) is
     * not already present (case-insensitive); returns the same list when it
     * exists or the name is empty. A slug colliding with an existing id gets a
     * numeric suffix so ids stay unique.
     */
    fun ensureCustomCategory(entries: List<CategoryEntry>, name: String): List<CategoryEntry> {
        val trimmed = JsCompat.trimJs(name)
        if (trimmed.isEmpty()) return entries
        val lower = trimmed.lowercase(Locale.ROOT)
        if (entries.any { JsCompat.trimJs(it.name).lowercase(Locale.ROOT) == lower }) return entries
        val base = slugifyCategoryId(trimmed)
        val taken = entries.mapTo(HashSet()) { it.id }
        var id = base
        var n = 2
        while (id in taken) {
            id = "$base-$n"
            n += 1
        }
        // JS: Math.max(...) + 1 gives 2^53 at the cap (finite but unsafe). Stay
        // inside the safe-integer domain instead of wrapping at Long.MAX_VALUE.
        val sortOrder = if (entries.isEmpty()) {
            0L
        } else {
            val maxOrder = entries.maxOf { it.sortOrder }
            if (maxOrder >= JsCompat.MAX_SAFE_LONG) JsCompat.MAX_SAFE_LONG else maxOrder + 1L
        }
        return entries + CategoryEntry(id, trimmed, null, false, false, sortOrder)
    }

    /**
     * JS own-property order: canonical array-index keys ascending first, then
     * every other key in insertion order. Matters for `Object.entries` iteration
     * (collision winner) and for the JSON key order of the returned Record.
     */
    private fun <V> jsObjectOrder(map: Map<String, V>): LinkedHashMap<String, V> {
        val ordered = LinkedHashMap<String, V>()
        for (key in map.keys.filter { isJsArrayIndex(it) }.sortedBy { it.toLong() }) {
            ordered[key] = map.getValue(key)
        }
        for ((key, value) in map) if (!isJsArrayIndex(key)) ordered[key] = value
        return ordered
    }

    /** JS array-index key: canonical integer string in [0, 2^32-2]. */
    private fun isJsArrayIndex(key: String): Boolean {
        if (key.isEmpty()) return false
        if (key == "0") return true
        if (key[0] !in '1'..'9') return false
        if (key.any { it !in '0'..'9' }) return false
        return key.length < 10 || (key.length == 10 && key <= "4294967294")
    }
}

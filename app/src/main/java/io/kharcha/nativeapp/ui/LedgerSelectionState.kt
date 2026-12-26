package io.kharcha.nativeapp.ui

/**
 * Pure selection rules for the ledger's bulk-action mode.
 *
 * The selection is an ordered id set: Kotlin's `Set` operations return a
 * `LinkedHashSet`, so the order the user picked rows in survives. Delete and
 * export use that order deliberately but differently:
 * - [deleteOrder] follows the visible list so the delete/undo report is
 *   deterministic no matter how the user picked the rows;
 * - [exportRows] follows the selection so the CSV matches what was picked.
 */
object LedgerSelection {

    /** Adds [id] when absent, removes it when present. */
    fun toggle(selected: Set<Long>, id: Long): Set<Long> =
        if (id in selected) selected - id else selected + id

    /** Adds [id]; an already-selected id keeps the same ordered set. */
    fun add(selected: Set<Long>, id: Long): Set<Long> =
        if (id in selected) selected else selected + id

    /** Removes [id]; a missing id is a no-op. */
    fun remove(selected: Set<Long>, id: Long): Set<Long> = selected - id

    fun clear(): Set<Long> = emptySet()

    /** True only when there is something visible and every visible id is selected. */
    fun allVisibleSelected(selected: Set<Long>, visibleIds: List<Long>): Boolean =
        visibleIds.isNotEmpty() && visibleIds.all { it in selected }

    /** Selected ids in visible-list order (stable batch + undo report order). */
    fun deleteOrder(selected: Set<Long>, visibleIds: List<Long>): List<Long> =
        visibleIds.filter { it in selected }

    /**
     * Rows for the selected ids in selection order, skipping ids that are no
     * longer present (a row deleted or filtered out between pick and export).
     */
    fun <T> exportRows(selected: Set<Long>, rowsById: Map<Long, T>): List<T> =
        selected.mapNotNull { rowsById[it] }

    /** Toolbar count label, singular-aware. */
    fun countLabel(count: Int): String =
        "$count transaction${if (count == 1) "" else "s"} selected"
}

/** Honest per-id outcome of a bulk category change. */
data class BatchCategoryResult(val updated: Int, val failed: Int)

/** Human summary of a bulk category change, never rounded up. */
fun batchCategoryMessage(result: BatchCategoryResult): String {
    fun count(n: Int) = "$n transaction${if (n == 1) "" else "s"}"
    return when {
        result.updated == 0 && result.failed == 0 -> "No categories changed."
        result.failed == 0 -> "Updated ${count(result.updated)}."
        result.updated == 0 -> "Couldn't update ${count(result.failed)}."
        else -> "Updated ${result.updated} · ${result.failed} failed."
    }
}

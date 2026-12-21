package io.kharcha.nativeapp.ui

import io.kharcha.logic.FilterableTransaction

/**
 * Pure state helpers for the categorize walk (JS `UnsortedWalk`).
 *
 * The walk keeps a `doneIds` set instead of removing rows, so a row handled in
 * this session is never shown twice while a row that left the queue in the
 * meantime (categorized elsewhere) still counts toward progress. No Compose
 * imports: every rule here is JVM-unit-testable.
 */

/** Queue rows not handled yet, order preserved. */
fun remainingUnsorted(
    queue: List<FilterableTransaction>,
    doneIds: Set<Long>,
): List<FilterableTransaction> = queue.filter { it.id !in doneIds }

/**
 * Handled ids that are no longer in the queue. They were processed outside
 * this walk, so the total still credits them (JS `processedOutside`).
 */
fun processedOutsideQueue(queue: List<FilterableTransaction>, doneIds: Set<Long>): Int {
    val queuedIds = queue.mapTo(HashSet(queue.size)) { it.id }
    return doneIds.count { it !in queuedIds }
}

/** Progress denominator: queued rows plus rows handled outside the queue. */
fun unsortedTotal(queue: List<FilterableTransaction>, doneIds: Set<Long>): Int =
    queue.size + processedOutsideQueue(queue, doneIds)

/**
 * "n of total" for the card on screen, or null at the end state. Mirrors the
 * JS expression `total - remaining.length + 1` exactly.
 */
fun unsortedProgressLabel(
    current: FilterableTransaction?,
    queue: List<FilterableTransaction>,
    doneIds: Set<Long>,
): String? {
    if (current == null) return null
    val total = unsortedTotal(queue, doneIds)
    val remaining = remainingUnsorted(queue, doneIds).size
    return "${total - remaining + 1} of $total"
}

/**
 * Category chips: the visible names in order, plus the current row's category
 * when it is hidden or unknown so the walk never loses the row's own value.
 */
fun unsortedPickerCategories(visibleNames: List<String>, currentCategory: String?): List<String> {
    val picker = visibleNames.toMutableList()
    if (!currentCategory.isNullOrEmpty() && currentCategory !in picker) picker += currentCategory
    return picker
}

/** Marks one row handled; an already-present id returns the same set. */
fun markUnsortedDone(doneIds: Set<Long>, id: Long): Set<Long> =
    if (id in doneIds) doneIds else doneIds + id

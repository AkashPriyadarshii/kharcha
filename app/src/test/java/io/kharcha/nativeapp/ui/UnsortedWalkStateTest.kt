package io.kharcha.nativeapp.ui

import io.kharcha.logic.FilterableTransaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class UnsortedWalkStateTest {
    private fun tx(id: Long, category: String = "Other") = FilterableTransaction(
        id = id,
        merchant = "Store $id",
        category = category,
        amountPaise = 10000L,
        isIncome = false,
        timestampMs = id * 1000L,
    )

    private val queue = listOf(tx(1), tx(2), tx(3))

    @Test
    fun remainingDropsHandledIdsAndKeepsOrder() {
        assertEquals(listOf(1L, 2L, 3L), remainingUnsorted(queue, emptySet()).map { it.id })
        assertEquals(listOf(2L, 3L), remainingUnsorted(queue, setOf(1L)).map { it.id })
        assertEquals(emptyList<FilterableTransaction>(), remainingUnsorted(queue, setOf(1L, 2L, 3L)))
    }

    @Test
    fun processedOutsideCountsHandledIdsMissingFromTheQueue() {
        assertEquals(0, processedOutsideQueue(queue, emptySet()))
        assertEquals(0, processedOutsideQueue(queue, setOf(1L, 2L)))
        // 99 was handled in a previous snapshot and is no longer queued.
        assertEquals(1, processedOutsideQueue(queue, setOf(1L, 99L)))
        assertEquals(2, processedOutsideQueue(emptyList(), setOf(7L, 99L)))
    }

    @Test
    fun totalCreditsQueuePlusOutsideWork() {
        assertEquals(3, unsortedTotal(queue, emptySet()))
        assertEquals(3, unsortedTotal(queue, setOf(1L)))
        assertEquals(4, unsortedTotal(queue, setOf(1L, 99L)))
    }

    @Test
    fun progressLabelMatchesTheJsExpression() {
        assertNull(unsortedProgressLabel(null, queue, emptySet()))
        assertEquals("1 of 3", unsortedProgressLabel(queue[0], queue, emptySet()))
        assertEquals("2 of 3", unsortedProgressLabel(queue[1], queue, setOf(1L)))
        assertEquals("3 of 3", unsortedProgressLabel(queue[2], queue, setOf(1L, 2L)))
        // An outside row raises the total without changing the remaining count.
        assertEquals("3 of 4", unsortedProgressLabel(queue[1], queue, setOf(1L, 99L)))
    }

    @Test
    fun pickerKeepsVisibleOrderAndAppendsTheCurrentCategory() {
        assertEquals(listOf("Food", "Transport"), unsortedPickerCategories(listOf("Food", "Transport"), "Food"))
        assertEquals(listOf("Food", "Transport", "Hidden"), unsortedPickerCategories(listOf("Food", "Transport"), "Hidden"))
        assertEquals(listOf("Food"), unsortedPickerCategories(listOf("Food"), "Food"))
        assertEquals(listOf("Food"), unsortedPickerCategories(listOf("Food"), null))
        assertEquals(listOf("Food"), unsortedPickerCategories(listOf("Food"), ""))
        assertEquals(emptyList<String>(), unsortedPickerCategories(emptyList(), null))
    }

    @Test
    fun markDoneIsIdempotent() {
        val once = markUnsortedDone(emptySet(), 5L)
        assertEquals(setOf(5L), once)
        assertSame(once, markUnsortedDone(once, 5L))
        assertEquals(setOf(5L, 6L), markUnsortedDone(once, 6L))
    }
}

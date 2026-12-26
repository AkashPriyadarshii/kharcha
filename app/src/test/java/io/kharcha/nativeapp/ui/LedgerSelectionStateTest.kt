package io.kharcha.nativeapp.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LedgerSelectionStateTest {

    @Test
    fun `toggle adds then removes one id`() {
        assertEquals(setOf(1L), LedgerSelection.toggle(emptySet(), 1L))
        assertEquals(setOf(1L, 2L), LedgerSelection.toggle(setOf(1L), 2L))
        assertEquals(setOf(2L), LedgerSelection.toggle(setOf(1L, 2L), 1L))
        assertEquals(emptySet<Long>(), LedgerSelection.toggle(setOf(1L), 1L))
    }

    @Test
    fun `add is idempotent and remove ignores a missing id`() {
        assertEquals(setOf(1L), LedgerSelection.add(emptySet(), 1L))
        assertEquals(setOf(1L), LedgerSelection.add(setOf(1L), 1L))
        assertEquals(setOf(1L, 2L), LedgerSelection.add(setOf(1L), 2L))
        assertEquals(setOf(1L), LedgerSelection.remove(setOf(1L, 2L), 2L))
        assertEquals(setOf(1L), LedgerSelection.remove(setOf(1L), 99L))
    }

    @Test
    fun `clear drops every id`() {
        assertEquals(emptySet<Long>(), LedgerSelection.clear())
    }

    @Test
    fun `all visible selected needs a non-empty visible set`() {
        assertTrue(LedgerSelection.allVisibleSelected(setOf(1L, 2L), listOf(1L, 2L)))
        assertTrue(LedgerSelection.allVisibleSelected(setOf(2L, 1L, 3L), listOf(1L, 2L)))
        assertFalse(LedgerSelection.allVisibleSelected(setOf(1L), listOf(1L, 2L)))
        // An empty filtered list is never "all selected" (select-all stays off).
        assertFalse(LedgerSelection.allVisibleSelected(emptySet(), emptyList()))
    }

    @Test
    fun `delete order follows the visible list not the pick order`() {
        val picked = linkedSetOf(3L, 1L)
        assertEquals(listOf(1L, 3L), LedgerSelection.deleteOrder(picked, listOf(1L, 2L, 3L)))
        // Ids no longer visible are dropped rather than deleted blind.
        assertEquals(listOf(3L), LedgerSelection.deleteOrder(setOf(3L, 9L), listOf(3L)))
    }

    @Test
    fun `export rows keep selection order and skip missing ids`() {
        val selected = linkedSetOf(3L, 1L, 7L)
        val byId = mapOf(1L to "one", 3L to "three")
        assertEquals(listOf("three", "one"), LedgerSelection.exportRows(selected, byId))
        assertEquals(emptyList<String>(), LedgerSelection.exportRows(emptySet(), byId))
    }

    @Test
    fun `count label pluralizes`() {
        assertEquals("0 transactions selected", LedgerSelection.countLabel(0))
        assertEquals("1 transaction selected", LedgerSelection.countLabel(1))
        assertEquals("2 transactions selected", LedgerSelection.countLabel(2))
    }

    @Test
    fun `batch category message reports honest counts`() {
        assertEquals("Updated 2 transactions.", batchCategoryMessage(BatchCategoryResult(2, 0)))
        assertEquals("Updated 1 transaction.", batchCategoryMessage(BatchCategoryResult(1, 0)))
        assertEquals("Updated 2 · 1 failed.", batchCategoryMessage(BatchCategoryResult(2, 1)))
        assertEquals("Couldn't update 3 transactions.", batchCategoryMessage(BatchCategoryResult(0, 3)))
        assertEquals("No categories changed.", batchCategoryMessage(BatchCategoryResult(0, 0)))
    }
}

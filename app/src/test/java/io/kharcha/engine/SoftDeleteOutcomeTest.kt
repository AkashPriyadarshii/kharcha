package io.kharcha.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure aggregation behind `KharchaDb.softDeleteAll` (audit #8: a no-op must
 * not count as success). Lives in :app because :engine has no test source set
 * or test dependencies (build files are locked for this change), while :app
 * already has JUnit and depends on :engine. The SQL itself cannot run on the
 * JVM (Android SQLiteOpenHelper), so this pins the counting policy only.
 */
class SoftDeleteOutcomeTest {

    @Test
    fun onlyPositiveCountsAreDeletedIds() {
        val outcome = softDeleteOutcome(linkedMapOf(7L to 1, 8L to 0, 9L to 1))
        assertEquals(listOf(7L, 9L), outcome.deletedIds)
        assertEquals(listOf(8L), outcome.unchangedIds)
        assertEquals(2, outcome.changedCount)
        assertEquals(1, outcome.unchangedCount)
    }

    @Test
    fun aNoOpBatchIsNotSuccess() {
        val outcome = softDeleteOutcome(linkedMapOf(1L to 0, 2L to 0))
        assertEquals(0, outcome.changedCount)
        assertEquals(listOf(1L, 2L), outcome.unchangedIds)
    }

    @Test
    fun aRepeatedIdCannotInflateTheCount() {
        // KharchaDb sums per-id updates; the second update of a row pinned to
        // is_deleted = 0 is 0, so the id is one changed row, not two.
        val outcome = softDeleteOutcome(linkedMapOf(5L to 1 + 0))
        assertEquals(1, outcome.changedCount)
        assertEquals(listOf(5L), outcome.deletedIds)
    }

    @Test
    fun emptyBatchHasNoOutcome() {
        val outcome = softDeleteOutcome(emptyMap())
        assertTrue(outcome.deletedIds.isEmpty())
        assertTrue(outcome.unchangedIds.isEmpty())
        assertEquals(0, outcome.changedCount)
    }
}

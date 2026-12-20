package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

// Merge-by-id union at hydrate set time: a wholesale set must not clobber
// local mutations made while the native read was in flight. Native rows
// win for ids still present locally; rows deleted during flight drop out
// of the native list; rows added during flight survive, appended in
// local order after the native rows (native order preserved).
//
// Port of kharcha `src/utils/transactionMerge.test.mjs`, 1:1. `assert.deepEqual`
// maps to JUnit `assertEquals` on a data class (structural equality, like JS deep
// equality); reference assertions use `assertSame`/`assertNotSame` for JS `equal`/
// `notEqual` on objects. `Object.freeze` has no Kotlin equivalent; rows are immutable
// data classes, so the snapshot assertions cover the observable non-mutation.
class TransactionMergeTest {
    private data class Row(
        override val id: Long,
        val merchant: String,
        val amountPaise: Long = 0,
    ) : MergeRow

    private fun row(id: Long, merchant: String): Row = Row(id, merchant)

    @Test
    fun unchangedLocalNativeWins() {
        val nativeRows = listOf(row(1, "native-1"), row(2, "native-2"))
        val localStartIds = setOf(1L, 2L)
        val localNowRows = listOf(row(1, "local-1"), row(2, "local-2"))
        val merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows)
        assertEquals(listOf(row(1, "native-1"), row(2, "native-2")), merged)
    }

    @Test
    fun addedDuringFlightPreservedAppendedAfterNativeRowsInLocalOrder() {
        val nativeRows = listOf(row(1, "native-1"), row(2, "native-2"))
        val localStartIds = setOf(1L, 2L)
        val localNowRows = listOf(row(1, "local-1"), row(9, "added-9"), row(2, "local-2"), row(7, "added-7"))
        val merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows)
        assertEquals(
            listOf(
                row(1, "native-1"),
                row(2, "native-2"),
                row(9, "added-9"),
                row(7, "added-7"),
            ),
            merged,
        )
    }

    @Test
    fun deletedDuringFlightDroppedFromNativeRows() {
        val nativeRows = listOf(row(1, "native-1"), row(2, "native-2"), row(3, "native-3"))
        val localStartIds = setOf(1L, 2L, 3L)
        // id 2 was present at pass start and is gone now.
        val localNowRows = listOf(row(1, "local-1"), row(3, "local-3"))
        val merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows)
        assertEquals(listOf(row(1, "native-1"), row(3, "native-3")), merged)
    }

    @Test
    fun rowPresentInBothStartedLocallyStillPresentNativeVersionNotDuplicated() {
        val nativeRows = listOf(row(1, "native-1"))
        val localStartIds = setOf(1L)
        val localNowRows = listOf(row(1, "local-edited-1"))
        val merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows)
        assertEquals(listOf(row(1, "native-1")), merged)
    }

    @Test
    fun rowPresentInBothButNotAtPassStartNativeVersionInNativePositionNotDuplicated() {
        val nativeRows = listOf(row(5, "native-5"), row(1, "native-1"))
        val localStartIds = setOf(1L)
        val localNowRows = listOf(row(1, "local-1"), row(5, "local-5"))
        val merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows)
        assertEquals(listOf(row(5, "native-5"), row(1, "native-1")), merged)
    }

    @Test
    fun nativeRowAbsentAtPassStartAndAbsentLocallyKept() {
        val nativeRows = listOf(row(1, "native-1"), row(8, "native-arrived-8"))
        val localStartIds = setOf(1L)
        val localNowRows = listOf(row(1, "local-1"))
        val merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows)
        assertEquals(listOf(row(1, "native-1"), row(8, "native-arrived-8")), merged)
    }

    @Test
    fun emptyNativePlusAddedDuringFlightLocalAddedRowsSurvive() {
        val merged = mergeHydratedTransactions(emptyList(), setOf(1L), listOf(row(1, "local-1"), row(4, "added-4")))
        assertEquals(listOf(row(4, "added-4")), merged)
    }

    @Test
    fun emptyEverythingEmptyResult() {
        assertEquals(emptyList<Row>(), mergeHydratedTransactions(emptyList(), emptySet(), emptyList()))
    }

    @Test
    fun addedThenDeletedDuringFlightAbsentFromLocalNowNotResurrected() {
        val nativeRows = listOf(row(1, "native-1"))
        val localStartIds = setOf(1L)
        // id 6 was added and removed again before the set; it is in neither
        // localNowRows nor nativeRows, so nothing to resurrect.
        val localNowRows = listOf(row(1, "local-1"))
        val merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows)
        assertEquals(listOf(row(1, "native-1")), merged)
    }

    @Test
    fun editedDuringFlightLocalNowWinsAtNativePositionWhenStartRowsReferenceChanged() {
        val start1 = row(1, "local-1")
        val start2 = row(2, "local-2")
        val edited1 = Row(1, "local-edited-1", 999)
        // Native order is 2,1; local order is 1,2. The edited row must stay at
        // its native position (index 1), not move to its local position.
        val nativeRows = listOf(row(2, "native-2"), row(1, "native-1"))
        val localStartIds = setOf(1L, 2L)
        val localStartRows = mapOf(1L to start1, 2L to start2)
        val localNowRows = listOf(edited1, start2)
        val merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows, localStartRows)
        assertEquals(listOf(row(2, "native-2"), edited1), merged)
        assertSame(edited1, merged[1])
    }

    @Test
    fun editedDuringFlightNewObjectWithSameContentAsStartRowStillWins() {
        // Oracle: JS returns the new localNow object, not the start row and not native.
        val start1 = row(1, "local-1")
        val localNow = row(1, "local-1")
        val nativeRows = listOf(row(1, "native-1"))
        val merged = mergeHydratedTransactions(nativeRows, setOf(1L), listOf(localNow), mapOf(1L to start1))
        assertEquals(listOf(row(1, "local-1")), merged)
        assertSame(localNow, merged[0])
    }

    @Test
    fun untouchedDuringFlightWhenLocalNowIsTheNativeObjectNativeWins() {
        // Oracle: the `localNow === nativeRow` short-circuit keeps that exact object.
        val shared = row(1, "same")
        val start1 = row(1, "local-1")
        val merged = mergeHydratedTransactions(listOf(shared), setOf(1L), listOf(shared), mapOf(1L to start1))
        assertEquals(listOf(row(1, "same")), merged)
        assertSame(shared, merged[0])
    }

    @Test
    fun duplicateLocalNowIdsLastOneWinsForEditLookup() {
        // Oracle: `new Map(localNowRows.map(...))` keeps the last duplicate id,
        // so both native positions resolve to the last localNow object.
        val start = row(1, "local-1")
        val localA = row(1, "l-a")
        val localB = row(1, "l-b")
        val nativeRows = listOf(row(1, "n-a"), row(1, "n-b"))
        val merged = mergeHydratedTransactions(nativeRows, setOf(1L), listOf(localA, localB), mapOf(1L to start))
        assertEquals(listOf(row(1, "l-b"), row(1, "l-b")), merged)
        assertEquals(2, merged.size)
        assertSame(localB, merged[0])
        assertSame(localB, merged[1])
        assertSame(merged[0], merged[1])
    }

    @Test
    fun untouchedDuringFlightSameReferenceAsStartRowsNativeWins() {
        val start1 = row(1, "local-1")
        val start2 = row(2, "local-2")
        val nativeRows = listOf(row(1, "native-1"), row(2, "native-2"))
        val localStartIds = setOf(1L, 2L)
        val localStartRows = mapOf(1L to start1, 2L to start2)
        val localNowRows = listOf(start1, start2)
        val merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows, localStartRows)
        assertEquals(listOf(row(1, "native-1"), row(2, "native-2")), merged)
    }

    @Test
    fun editedRowDeletedDuringFlightStillDropped() {
        val start1 = row(1, "local-1")
        val start2 = row(2, "local-2")
        val start3 = row(3, "local-3")
        // id 2 was edited during flight and then deleted before the set: a new
        // object was created but it is absent from localNowRows, so the native
        // row must drop out rather than being preferred or resurrected.
        @Suppress("UNUSED_VARIABLE")
        val edited2 = Row(2, "local-edited-2", 555)
        val nativeRows = listOf(row(1, "native-1"), row(2, "native-2"), row(3, "native-3"))
        val localStartIds = setOf(1L, 2L, 3L)
        val localStartRows = mapOf(1L to start1, 2L to start2, 3L to start3)
        val localNowRows = listOf(start1, start3)
        val merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows, localStartRows)
        assertEquals(listOf(row(1, "native-1"), row(3, "native-3")), merged)
    }

    @Test
    fun startRowsOmittedCurrentBehaviorUnchanged() {
        val nativeRows = listOf(row(1, "native-1"), row(2, "native-2"))
        val localStartIds = setOf(1L, 2L)
        val localNowRows = listOf(Row(1, "local-edited-1", 999), row(2, "local-2"))
        assertEquals(
            listOf(row(1, "native-1"), row(2, "native-2")),
            mergeHydratedTransactions(nativeRows, localStartIds, localNowRows),
        )
        assertEquals(
            listOf(row(1, "native-1"), row(2, "native-2")),
            mergeHydratedTransactions(nativeRows, localStartIds, localNowRows, null),
        )
    }

    @Test
    fun idAbsentFromStartRowsAddedDuringFlightAlsoInNativeNativeWins() {
        val start1 = row(1, "local-1")
        val nativeRows = listOf(row(5, "native-5"), row(1, "native-1"))
        val localStartIds = setOf(1L)
        val localStartRows = mapOf(1L to start1)
        val localNowRows = listOf(start1, row(5, "local-5"))
        val merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows, localStartRows)
        assertEquals(listOf(row(5, "native-5"), row(1, "native-1")), merged)
    }

    @Test
    fun inputsAreNotMutated() {
        val nativeRows = listOf(row(1, "native-1"), row(2, "native-2"))
        val localNowRows = listOf(row(1, "local-1"), row(9, "added-9"))
        val localStartIds = setOf(1L, 2L)
        val nativeSnapshot = nativeRows.toList()
        val localSnapshot = localNowRows.toList()
        val merged = mergeHydratedTransactions(nativeRows, localStartIds, localNowRows)
        // id 2 deleted during flight -> dropped; id 9 added -> appended.
        assertEquals(listOf(row(1, "native-1"), row(9, "added-9")), merged)
        assertEquals(nativeSnapshot, nativeRows)
        assertEquals(localSnapshot, localNowRows)
        assertEquals(listOf(1L, 2L), localStartIds.sorted())
        assertNotSame(nativeRows, merged)
    }
}

package io.kharcha.nativeapp.ui

import io.kharcha.data.GoalRow
import io.kharcha.logic.BillCadence
import io.kharcha.logic.TrackedBill
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/**
 * [PlanStore] over an in-memory [PlanBackend]. The production codec is
 * `org.json`, an android.jar stub in JVM unit tests (the same limit
 * AccountStoreTest documents), so these tests inject a plain codec and pin
 * what matters here: ONE backend write per mutation (the atomic plan write),
 * every list inside that write, and write failures propagating.
 */
class PlanStoreTest {

    private class FakeBackend : PlanBackend {
        val values = MutableStateFlow<Map<String, String?>>(emptyMap())
        val writes = mutableListOf<Pair<String, String?>>()
        var failNextWrite = false

        override fun stringFlow(key: String): Flow<String?> = values.map { it[key] }

        override suspend fun setString(key: String, value: String?) {
            if (failNextWrite) {
                failNextWrite = false
                throw IllegalStateException("disk full")
            }
            writes += key to value
            values.value = values.value + (key to value)
        }
    }

    /** JSON-free stand-in for the org.json codec, which JVM tests cannot run. */
    private class MapCodec {
        private val decoded = mutableMapOf<String, PlanData>()
        val encoded = mutableListOf<PlanData>()

        fun encode(data: PlanData): String {
            encoded += data
            return "payload-${encoded.size - 1}"
        }

        fun decode(raw: String?): PlanData? = raw?.let { decoded[it] }

        fun preload(data: PlanData): String =
            "pre-${decoded.size}".also { decoded[it] = data }
    }

    private fun store(backend: FakeBackend, codec: MapCodec): PlanStore =
        PlanStore.withBackend(backend, codec::encode, codec::decode)

    private fun bill(id: String = "b1") = TrackedBill(
        id = id,
        merchant = "Electricity",
        amountPaise = 50_000L,
        cadence = BillCadence.MONTHLY,
        nextDueMs = 1_700_000_000_000L,
        paymentsMade = 0L,
        active = true,
    )

    private fun goal(id: String = "g1") = GoalRow(
        id = id,
        name = "Trip",
        targetPaise = 100_000L,
        targetDateMs = null,
        createdAtMs = 0L,
        linkedTxIds = emptyList(),
        active = true,
    )

    @Test
    fun oneMutationIsOneBackendWrite() = runBlocking {
        val backend = FakeBackend()
        val codec = MapCodec()
        store(backend, codec).saveBill(bill())
        assertEquals(1, backend.writes.size)
        assertEquals(PLAN_STATE_KEY, backend.writes.single().first)
    }

    @Test
    fun aWriteCarriesEveryListInOneValue() = runBlocking {
        val backend = FakeBackend()
        val codec = MapCodec()
        backend.values.value = mapOf(PLAN_STATE_KEY to codec.preload(PlanData(goals = listOf(goal("g1")))))
        store(backend, codec).saveBill(bill("b1"))
        assertEquals(1, backend.writes.size)
        val written = codec.encoded.single()
        assertEquals(listOf("b1"), written.trackedBills.map { it.id })
        assertEquals(listOf("g1"), written.goals.map { it.id })
    }

    @Test
    fun writeFailurePropagatesAndLeavesStateUntouched() = runBlocking {
        val backend = FakeBackend()
        val codec = MapCodec()
        val store = store(backend, codec)
        backend.failNextWrite = true
        try {
            store.saveBill(bill())
            fail("expected the write failure to propagate")
        } catch (expected: IllegalStateException) {
            assertEquals("disk full", expected.message)
        }
        assertEquals(0, backend.writes.size)
        assertEquals(emptyMap<String, String?>(), backend.values.value)
    }

    @Test
    fun memoryFallbackRoundTripsWithoutABackend() = runBlocking {
        val store = PlanStore(settingsStore = null)
        store.saveBill(bill())
        store.saveGoal(goal())
        val data = store.dataFlow().first()
        assertEquals(listOf("b1"), data.trackedBills.map { it.id })
        assertEquals(listOf("g1"), data.goals.map { it.id })
    }
}

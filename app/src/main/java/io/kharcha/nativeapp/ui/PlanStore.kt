package io.kharcha.nativeapp.ui

import io.kharcha.data.BudgetRow
import io.kharcha.data.ChallengeRow
import io.kharcha.data.GoalRow
import io.kharcha.data.SettingsStore
import io.kharcha.data.sanitizeBudgets
import io.kharcha.data.sanitizeChallenges
import io.kharcha.data.sanitizeGoals
import io.kharcha.data.sanitizeTrackedBills
import io.kharcha.logic.TrackedBill
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

/**
 * Legacy per-list SettingsStore keys (JSON arrays, JS wire field names).
 * Still read for data written by earlier builds; new writes go to [PLAN_STATE_KEY].
 */
const val PLAN_TRACKED_BILLS_KEY = "plan.trackedBills.v1"
const val PLAN_GOALS_KEY = "plan.goals.v1"
const val PLAN_CHALLENGES_KEY = "plan.challenges.v1"
const val PLAN_BUDGETS_KEY = "plan.budgets.v1"

/**
 * Single preferences value holding all four plan lists as one JSON object.
 * A plan write is one DataStore edit on this key, so it lands whole or not at
 * all; the four keys above stay readable for data written by earlier builds.
 */
const val PLAN_STATE_KEY = "plan.state.v1"

data class PlanData(
    val trackedBills: List<TrackedBill> = emptyList(),
    val goals: List<GoalRow> = emptyList(),
    val challenges: List<ChallengeRow> = emptyList(),
    val budgets: List<BudgetRow> = emptyList(),
)

/** Persistence surface [PlanStore] needs; [SettingsStore] backs it in production. */
internal interface PlanBackend {
    fun stringFlow(key: String): Flow<String?>
    suspend fun setString(key: String, value: String?)
}

private class SettingsPlanBackend(private val store: SettingsStore) : PlanBackend {
    override fun stringFlow(key: String): Flow<String?> = store.stringFlow(key)
    override suspend fun setString(key: String, value: String?) = store.setString(key, value)
}

/**
 * Plan persistence for the native app.
 *
 * The `KharchaRepository` seam has no bill/budget/goal/challenge CRUD (they
 * lived in AsyncStorage on the JS side), so this mirrors [CategoriesStore] and
 * [RulesStore]: [SettingsStore] when wired, otherwise an in-memory fallback
 * for previews/tests. Rows are encoded with the JS wire field names and every
 * read goes back through the ported sanitizers, so corrupt persisted data is
 * dropped exactly like the JS boundary.
 *
 * Writes are ONE DataStore edit: all four lists live in [PLAN_STATE_KEY] as a
 * single JSON object, so a failure cannot leave half a plan persisted. Write
 * exceptions are deliberately not caught - a plan that did not land must never
 * look saved. Reads prefer the packed value and fall back to the four legacy
 * keys for data written by earlier builds. (SettingsStore is the only storage
 * seam available here and has no multi-key edit, hence the packed value.)
 */
class PlanStore private constructor(
    private val backend: PlanBackend?,
    private val encodePlan: (PlanData) -> String,
    private val decodePlan: (String?) -> PlanData?,
) {
    constructor(settingsStore: SettingsStore?) : this(
        backend = settingsStore?.let { SettingsPlanBackend(it) },
        encodePlan = ::encodePlanJson,
        decodePlan = ::decodePlanJson,
    )

    private val memory = MutableStateFlow(PlanData())

    fun dataFlow(): Flow<PlanData> {
        val backend = backend ?: return memory
        val legacy = combine(
            backend.stringFlow(PLAN_TRACKED_BILLS_KEY),
            backend.stringFlow(PLAN_GOALS_KEY),
            backend.stringFlow(PLAN_CHALLENGES_KEY),
            backend.stringFlow(PLAN_BUDGETS_KEY),
        ) { bills, goals, challenges, budgets ->
            PlanData(
                trackedBills = sanitizeTrackedBills(decodeRows(bills)),
                goals = sanitizeGoals(decodeRows(goals)),
                challenges = sanitizeChallenges(decodeRows(challenges)),
                budgets = sanitizeBudgets(decodeRows(budgets)),
            )
        }
        return combine(backend.stringFlow(PLAN_STATE_KEY), legacy) { packed, legacyData ->
            decodePlan(packed) ?: legacyData
        }
    }

    private suspend fun current(): PlanData = dataFlow().first()

    private suspend fun mutate(transform: (PlanData) -> PlanData) {
        persist(transform(current()))
    }

    private suspend fun persist(data: PlanData) {
        // Same boundary as JS persistSettings: invalid rows never reach storage.
        val clean = PlanData(
            trackedBills = sanitizeTrackedBills(data.trackedBills),
            goals = sanitizeGoals(data.goals),
            challenges = sanitizeChallenges(data.challenges),
            budgets = sanitizeBudgets(data.budgets),
        )
        val backend = backend
        if (backend == null) {
            memory.value = clean
            return
        }
        // ONE edit: every list shares PLAN_STATE_KEY. No runCatching here on
        // purpose - the caller must see a write that did not land.
        backend.setString(PLAN_STATE_KEY, encodePlan(clean))
    }

    companion object {
        /**
         * Test seam: `org.json` is an android.jar stub in JVM unit tests (the
         * same limit AccountStoreTest documents), so a test supplies its own
         * codec and inspects the single backend write.
         */
        internal fun withBackend(
            backend: PlanBackend,
            encodePlan: (PlanData) -> String = ::encodePlanJson,
            decodePlan: (String?) -> PlanData? = ::decodePlanJson,
        ): PlanStore = PlanStore(backend, encodePlan, decodePlan)
    }

    suspend fun saveBill(bill: TrackedBill) = mutate { data ->
        val exists = data.trackedBills.any { it.id == bill.id }
        data.copy(
            trackedBills = if (exists) {
                data.trackedBills.map { if (it.id == bill.id) bill else it }
            } else {
                data.trackedBills + bill
            },
        )
    }

    suspend fun deleteBill(id: String) = mutate { data ->
        data.copy(trackedBills = data.trackedBills.filterNot { it.id == id })
    }

    suspend fun markBillPaid(id: String, paidMs: Long) = mutate { data ->
        val bill = data.trackedBills.firstOrNull { it.id == id } ?: return@mutate data
        val updated = markBillPaidUpdate(bill, paidMs) ?: return@mutate data
        data.copy(trackedBills = data.trackedBills.map { if (it.id == id) updated else it })
    }

    suspend fun skipBillOccurrence(id: String) = mutate { data ->
        val bill = data.trackedBills.firstOrNull { it.id == id } ?: return@mutate data
        val updated = skipBillOccurrenceUpdate(bill) ?: return@mutate data
        data.copy(trackedBills = data.trackedBills.map { if (it.id == id) updated else it })
    }

    suspend fun saveGoal(goal: GoalRow) = mutate { data ->
        val exists = data.goals.any { it.id == goal.id }
        data.copy(
            goals = if (exists) data.goals.map { if (it.id == goal.id) goal else it } else data.goals + goal,
        )
    }

    suspend fun deleteGoal(id: String) = mutate { data ->
        data.copy(goals = data.goals.filterNot { it.id == id })
    }

    suspend fun saveChallenge(challenge: ChallengeRow) = mutate { data ->
        val exists = data.challenges.any { it.id == challenge.id }
        data.copy(
            challenges = if (exists) {
                data.challenges.map { if (it.id == challenge.id) challenge else it }
            } else {
                data.challenges + challenge
            },
        )
    }

    suspend fun deleteChallenge(id: String) = mutate { data ->
        data.copy(challenges = data.challenges.filterNot { it.id == id })
    }

    suspend fun saveBudget(budget: BudgetRow) = mutate { data ->
        val exists = data.budgets.any { it.id == budget.id }
        data.copy(
            budgets = if (exists) data.budgets.map { if (it.id == budget.id) budget else it } else data.budgets + budget,
        )
    }

    suspend fun deleteBudget(id: String) = mutate { data ->
        data.copy(budgets = data.budgets.filterNot { it.id == id })
    }
}

// ---- JSON codec: JS wire field names, decoded through the ported sanitizers ----

private fun jsonValueToAny(value: Any?): Any? = when (value) {
    null, JSONObject.NULL -> null
    is JSONObject -> LinkedHashMap<String, Any?>().apply {
        for (key in value.keys()) put(key, jsonValueToAny(value.opt(key)))
    }
    is JSONArray -> (0 until value.length()).map { jsonValueToAny(value.opt(it)) }
    else -> value
}

private fun decodeRows(raw: String?): List<Any?> {
    if (raw.isNullOrBlank()) return emptyList()
    return try {
        val arr = JSONArray(raw)
        (0 until arr.length()).map { jsonValueToAny(arr.opt(it)) }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun jsonRows(array: JSONArray?): List<Any?> =
    if (array == null) emptyList() else (0 until array.length()).map { jsonValueToAny(array.opt(it)) }

/**
 * [PLAN_STATE_KEY] value -> PlanData. Null when absent or unreadable, so the
 * caller falls back to the legacy keys; a corrupt value never crashes a read.
 */
private fun decodePlanJson(raw: String?): PlanData? {
    if (raw.isNullOrBlank()) return null
    return try {
        val obj = JSONObject(raw)
        PlanData(
            trackedBills = sanitizeTrackedBills(jsonRows(obj.optJSONArray("trackedBills"))),
            goals = sanitizeGoals(jsonRows(obj.optJSONArray("goals"))),
            challenges = sanitizeChallenges(jsonRows(obj.optJSONArray("challenges"))),
            budgets = sanitizeBudgets(jsonRows(obj.optJSONArray("budgets"))),
        )
    } catch (_: Exception) {
        null
    }
}

/** PlanData -> the one JSON object written per save (single preferences value). */
private fun encodePlanJson(data: PlanData): String = JSONObject().apply {
    put("trackedBills", JSONArray(encodeBills(data.trackedBills)))
    put("goals", JSONArray(encodeGoals(data.goals)))
    put("challenges", JSONArray(encodeChallenges(data.challenges)))
    put("budgets", JSONArray(encodeBudgets(data.budgets)))
}.toString()

private fun encodeBills(rows: List<TrackedBill>): String = JSONArray().apply {
    for (b in rows) {
        put(JSONObject().apply {
            put("id", b.id)
            put("merchant", b.merchant)
            put("amountPaise", b.amountPaise)
            put("cadence", b.cadence.wire)
            put("nextDueMs", b.nextDueMs)
            b.anchorMs?.let { put("anchorMs", it) }
            b.lastPaidMs?.let { put("lastPaidMs", it) }
            put("paymentsMade", b.paymentsMade)
            b.totalPayments?.let { put("totalPayments", it) }
            b.fundingAccountKey?.let { put("fundingAccountKey", it) }
            put("active", b.active)
            b.note?.let { put("note", it) }
        })
    }
}.toString()

private fun encodeGoals(rows: List<GoalRow>): String = JSONArray().apply {
    for (g in rows) {
        put(JSONObject().apply {
            put("id", g.id)
            put("name", g.name)
            put("targetPaise", g.targetPaise)
            g.targetDateMs?.let { put("targetDateMs", it) }
            put("createdAtMs", g.createdAtMs)
            put("linkedTxIds", JSONArray(g.linkedTxIds))
            put("active", g.active)
        })
    }
}.toString()

private fun encodeChallenges(rows: List<ChallengeRow>): String = JSONArray().apply {
    for (c in rows) {
        put(JSONObject().apply {
            put("id", c.id)
            put("name", c.name)
            put("dailyLimitPaise", c.dailyLimitPaise)
            put("graceDaysAllowed", c.graceDaysAllowed)
            put("startMs", c.startMs)
            put("endMs", c.endMs)
            put("createdAtMs", c.createdAtMs)
            put("active", c.active)
        })
    }
}.toString()

private fun encodeBudgets(rows: List<BudgetRow>): String = JSONArray().apply {
    for (b in rows) {
        put(JSONObject().apply {
            put("id", b.id)
            put("category", b.category)
            put("kind", b.kind.wire)
            put("basePaise", b.basePaise)
            put("rolloverEnabled", b.rolloverEnabled)
            put("cycleStartDay", b.cycleStartDay)
            put("createdAtMs", b.createdAtMs)
            put("active", b.active)
        })
    }
}.toString()

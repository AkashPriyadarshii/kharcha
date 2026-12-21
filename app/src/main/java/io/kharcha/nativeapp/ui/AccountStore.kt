package io.kharcha.nativeapp.ui

import io.kharcha.data.AccountRow
import io.kharcha.data.SettingsStore
import io.kharcha.logic.AccountMergeTarget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

/** SettingsStore key for the typed account slice (JSON array, JS wire field names). */
const val ACCOUNTS_SETTINGS_KEY = "accounts.v1"

/**
 * Persistence for the account slice the JS store kept in AsyncStorage.
 *
 * The `KharchaRepository` seam has no account-row CRUD, so this mirrors
 * [CategoriesStore]/[PlanStore]: [SettingsStore] when wired, otherwise an
 * in-memory fallback for previews and tests. Every read runs the stored JSON
 * through [accountsFromWire] (the ported sanitizer), so corrupt or
 * hand-edited data falls back exactly like the JS boundary instead of
 * crashing. Row mutations are the pure helpers in `AccountScreenState.kt`.
 */
class AccountStore(private val settingsStore: SettingsStore?) {
    private val memory = MutableStateFlow<List<AccountRow>>(emptyList())

    fun accountsFlow(): Flow<List<AccountRow>> =
        settingsStore?.stringFlow(ACCOUNTS_SETTINGS_KEY)?.map(::decodeAccounts) ?: memory

    private suspend fun current(): List<AccountRow> =
        if (settingsStore == null) memory.value else accountsFlow().first()

    /** Add or edit one row; returns the persisted list. */
    suspend fun upsert(input: AccountUpsert, nowMs: Long = System.currentTimeMillis()): List<AccountRow> {
        val next = upsertAccountRow(current(), input, nowMs)
        persist(next)
        return next
    }

    suspend fun setActive(key: String, active: Boolean): List<AccountRow> =
        upsert(AccountUpsert(key = key, active = active))

    suspend fun remove(key: String): List<AccountRow> {
        val next = removeAccountRow(current(), key)
        persist(next)
        return next
    }

    /** Reconcile stored rows for a merge; returns the number of rows changed. */
    suspend fun merge(
        fromKey: String,
        to: AccountMergeTarget,
        nowMs: Long = System.currentTimeMillis(),
    ): Int {
        val result = mergeAccountRows(current(), fromKey, to, nowMs)
        if (result.changedCount > 0) persist(result.rows)
        return result.changedCount
    }

    private suspend fun persist(rows: List<AccountRow>) {
        // Same boundary as JS persistSettings: invalid rows never reach storage.
        val clean = accountsFromWire(rows.map { accountToWire(it) })
        if (settingsStore != null) {
            settingsStore.setString(ACCOUNTS_SETTINGS_KEY, encodeAccounts(clean))
        } else {
            memory.value = clean
        }
    }
}

private fun jsonValueToAny(value: Any?): Any? = when (value) {
    null, JSONObject.NULL -> null
    is JSONObject -> LinkedHashMap<String, Any?>().apply {
        for (key in value.keys()) put(key, jsonValueToAny(value.opt(key)))
    }
    is JSONArray -> (0 until value.length()).map { jsonValueToAny(value.opt(it)) }
    else -> value
}

private fun decodeAccounts(raw: String?): List<AccountRow> {
    if (raw.isNullOrBlank()) return emptyList()
    return try {
        val arr = JSONArray(raw)
        val rows = ArrayList<Any?>(arr.length())
        for (i in 0 until arr.length()) rows.add(jsonValueToAny(arr.opt(i)))
        accountsFromWire(rows)
    } catch (_: Exception) {
        emptyList()
    }
}

private fun encodeAccounts(rows: List<AccountRow>): String = JSONArray().apply {
    for (row in rows) {
        put(JSONObject().apply {
            for ((key, value) in accountToWire(row)) put(key, value ?: JSONObject.NULL)
        })
    }
}.toString()

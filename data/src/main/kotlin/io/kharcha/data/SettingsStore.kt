package io.kharcha.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** Single DataStore instance per process (preferencesDataStore delegate rule). */
private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "kharcha_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * DataStore Preferences replacement for the AsyncStorage
 * `kharcha.settings.v1` JSON payload (PORT_PLAN §4). Typed accessors for the
 * common scalar shapes, plus first-class sanitized flows for the ported
 * [ConsciencePrefs] / [CorrectionEventCounters] settings — every read and
 * write passes through the same sanitizers as the JS boundary
 * (`storeHelpers.ts`), so corrupt persisted values fall back field-by-field
 * instead of crashing or propagating.
 *
 * Keys use dotted names (not the JS JSON field names) because DataStore keys
 * are flat; the backup-payload compatibility shape is a logic-layer concern
 * (PORT_PLAN §5.4), not this store's on-disk layout.
 */
class SettingsStore(context: Context) {

    private val dataStore: DataStore<Preferences> = context.applicationContext.settingsDataStore

    private val safeData: Flow<Preferences> = dataStore.data.catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
    }

    // ---- Generic scalar accessors ----

    fun stringFlow(key: String): Flow<String?> =
        safeData.map { it[stringPreferencesKey(key)] }

    fun booleanFlow(key: String, default: Boolean = false): Flow<Boolean> =
        safeData.map { it[booleanPreferencesKey(key)] ?: default }

    fun intFlow(key: String, default: Int = 0): Flow<Int> =
        safeData.map { it[intPreferencesKey(key)] ?: default }

    fun longFlow(key: String, default: Long = 0L): Flow<Long> =
        safeData.map { it[longPreferencesKey(key)] ?: default }

    suspend fun setString(key: String, value: String?) {
        dataStore.edit { prefs ->
            if (value == null) prefs.remove(stringPreferencesKey(key))
            else prefs[stringPreferencesKey(key)] = value
        }
    }

    suspend fun setBoolean(key: String, value: Boolean) {
        dataStore.edit { it[booleanPreferencesKey(key)] = value }
    }

    suspend fun setInt(key: String, value: Int) {
        dataStore.edit { it[intPreferencesKey(key)] = value }
    }

    suspend fun setLong(key: String, value: Long) {
        dataStore.edit { it[longPreferencesKey(key)] = value }
    }

    suspend fun remove(key: String) {
        dataStore.edit { it.remove(stringPreferencesKey(key)) }
    }

    // ---- Sanitized settings (ported storeHelpers sanitizers) ----

    val consciencePrefs: Flow<ConsciencePrefs> = safeData.map { prefs ->
        sanitizeConsciencePrefs(
            burst = prefs[Keys.CONSCIENCE_BURST],
            lateNight = prefs[Keys.CONSCIENCE_LATE_NIGHT],
            weeklySpike = prefs[Keys.CONSCIENCE_WEEKLY_SPIKE],
        )
    }

    suspend fun setConsciencePrefs(prefs: ConsciencePrefs) {
        val clean = sanitizeConsciencePrefs(prefs.burst, prefs.lateNight, prefs.weeklySpike)
        dataStore.edit { editing ->
            editing[Keys.CONSCIENCE_BURST] = clean.burst
            editing[Keys.CONSCIENCE_LATE_NIGHT] = clean.lateNight
            editing[Keys.CONSCIENCE_WEEKLY_SPIKE] = clean.weeklySpike
        }
    }

    val correctionEventCounters: Flow<CorrectionEventCounters> = safeData.map { prefs ->
        sanitizeCorrectionEventCounters(
            approveAsIs = prefs[Keys.CORRECTION_APPROVE_AS_IS],
            fixFields = prefs[Keys.CORRECTION_FIX_FIELDS],
            editNeverReviewed = prefs[Keys.CORRECTION_EDIT_NEVER_REVIEWED],
        )
    }

    /**
     * Atomically increments one persisted correction counter: the
     * read-modify-write happens inside the single DataStore edit (edits
     * serialize), so concurrent increments cannot lose updates the way a
     * read-Flow-then-set round trip could. The base is sanitized first,
     * mirroring JS `applyCorrectionEvent` at the persistence boundary.
     */
    suspend fun incrementCorrectionEvent(kind: CorrectionEventKind) {
        dataStore.edit { prefs ->
            val current = sanitizeCorrectionEventCounters(
                approveAsIs = prefs[Keys.CORRECTION_APPROVE_AS_IS],
                fixFields = prefs[Keys.CORRECTION_FIX_FIELDS],
                editNeverReviewed = prefs[Keys.CORRECTION_EDIT_NEVER_REVIEWED],
            )
            val next = applyCorrectionEvent(current, kind)
            prefs[Keys.CORRECTION_APPROVE_AS_IS] = next.approveAsIs
            prefs[Keys.CORRECTION_FIX_FIELDS] = next.fixFields
            prefs[Keys.CORRECTION_EDIT_NEVER_REVIEWED] = next.editNeverReviewed
        }
    }

    suspend fun setCorrectionEventCounters(counters: CorrectionEventCounters) {
        val clean = sanitizeCorrectionEventCounters(
            counters.approveAsIs, counters.fixFields, counters.editNeverReviewed
        )
        dataStore.edit { editing ->
            editing[Keys.CORRECTION_APPROVE_AS_IS] = clean.approveAsIs
            editing[Keys.CORRECTION_FIX_FIELDS] = clean.fixFields
            editing[Keys.CORRECTION_EDIT_NEVER_REVIEWED] = clean.editNeverReviewed
        }
    }

    object Keys {
        val CONSCIENCE_BURST = booleanPreferencesKey("conscience.burst")
        val CONSCIENCE_LATE_NIGHT = booleanPreferencesKey("conscience.lateNight")
        val CONSCIENCE_WEEKLY_SPIKE = booleanPreferencesKey("conscience.weeklySpike")

        val CORRECTION_APPROVE_AS_IS = longPreferencesKey("correction.approveAsIs")
        val CORRECTION_FIX_FIELDS = longPreferencesKey("correction.fixFields")
        val CORRECTION_EDIT_NEVER_REVIEWED = longPreferencesKey("correction.editNeverReviewed")
    }
}

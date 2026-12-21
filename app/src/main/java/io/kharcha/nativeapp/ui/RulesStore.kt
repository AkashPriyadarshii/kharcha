package io.kharcha.nativeapp.ui

import android.content.Context
import io.kharcha.data.SettingsStore
import io.kharcha.engine.KharchaCapturePipeline
import io.kharcha.logic.RuleApplyPast
import io.kharcha.logic.RuleEngine
import io.kharcha.logic.SmartRule
import io.kharcha.logic.ValidateRuleResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

/**
 * Rules persistence for the native app.
 *
 * The `KharchaRepository` seam has no rule CRUD (rules lived in AsyncStorage on
 * the JS side, not SQLite), so this store uses the two native equivalents:
 * [SettingsStore] for the validated rule list and
 * [KharchaCapturePipeline.setNativeRulesJson] for the enabled subset the SMS
 * capture engine evaluates. Serialization/validation is the ported
 * [RuleApplyPast] import/export contract, so the JSON stays backup-compatible.
 */
const val RULES_SETTINGS_KEY = "smartRules.v1"

/** What a category rename did to the saved smart rules. */
data class RuleRenameReport(
    val changed: Int = 0,
    val error: String? = null,
)

class RulesStore(
    private val settingsStore: SettingsStore?,
    private val context: Context,
) {
    private val memory = MutableStateFlow<List<SmartRule>>(emptyList())

    /** Null until the first persisted value arrives (editor seeding). */
    fun rulesFlow(): Flow<List<SmartRule>?> =
        settingsStore?.stringFlow(RULES_SETTINGS_KEY)?.map { decode(it) }
            ?: memory.map { it as List<SmartRule>? }

    fun usage(): Map<String, Long> = KharchaCapturePipeline.getLiveRuleUsage(context)

    suspend fun persist(rules: List<SmartRule>) {
        val clean = rules.mapNotNull { (RuleEngine.validateRule(it) as? ValidateRuleResult.Ok)?.rule }
        if (settingsStore != null) {
            settingsStore.setString(RULES_SETTINGS_KEY, RuleApplyPast.serializeRulesExport(clean))
        } else {
            memory.value = clean
        }
        syncNative(clean)
    }

    /**
     * Follows a category rename through every saved rule: category conditions
     * and setCategory actions holding [oldName] are rewritten to [newName],
     * then the list is persisted with the existing serializer and re-synced to
     * the native capture engine. Returns how many rules changed; a failed
     * persist reports zero changed plus the error (never claims a rename it
     * could not save).
     */
    suspend fun renameCategory(oldName: String, newName: String): RuleRenameReport {
        if (oldName == newName) return RuleRenameReport()
        val current = rulesFlow().first() ?: emptyList()
        val next = current.map { RuleEngine.renameCategoryInRule(it, oldName, newName) }
        val changed = current.indices.count { next[it] !== current[it] }
        if (changed == 0) return RuleRenameReport()
        return try {
            persist(next)
            RuleRenameReport(changed = changed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RuleRenameReport(
                error = "Smart rules not saved: " +
                    (e.message?.takeIf { it.isNotBlank() } ?: e::class.simpleName ?: "unknown error"),
            )
        }
    }

    private fun syncNative(rules: List<SmartRule>) {
        val enabled = rules.filter { it.enabled }
        val envelope = RuleApplyPast.serializeRulesExport(enabled)
        val arrayJson = try {
            JSONObject(envelope).getJSONArray("rules").toString()
        } catch (_: Exception) {
            "[]"
        }
        KharchaCapturePipeline.setNativeRulesJson(context, arrayJson)
    }

    private fun decode(raw: String?): List<SmartRule> {
        if (raw.isNullOrBlank()) return emptyList()
        return RuleApplyPast.parseRulesImport(raw).rules
    }
}

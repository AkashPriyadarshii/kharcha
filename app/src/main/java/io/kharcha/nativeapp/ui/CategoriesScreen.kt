package io.kharcha.nativeapp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.kharcha.data.SettingsStore
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.CategoryEntry
import io.kharcha.logic.CategoryRegistry
import io.kharcha.logic.MerchantCategory
import io.kharcha.logic.Money
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaEmptyState
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import io.kharcha.nativeapp.ui.icons.CategoryBadge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** SettingsStore key for the custom/hidden/limit registry (JSON, see [CategoryRegistryState]). */
const val CATEGORY_REGISTRY_KEY = "categories.registry.v1"

/** SettingsStore key for learned merchant -> category entries (JSON object, backup field name). */
const val MERCHANT_CATEGORIES_KEY = "merchantCategories.v1"

/** Persisted registry pieces; entries are rebuilt with [mergeCategoryRegistry]. */
data class CategoryRegistryState(
    val custom: List<CategoryEntry> = emptyList(),
    val hiddenIds: Set<String> = emptySet(),
    val limitsPaise: Map<String, Long> = emptyMap(),
)

/**
 * Categories persistence for the native app.
 *
 * The `KharchaRepository` seam has no category CRUD (categories lived in
 * AsyncStorage on the JS side), so this mirrors [RulesStore]: [SettingsStore]
 * when wired, otherwise an in-memory fallback for previews/tests.
 */
class CategoriesStore(private val settingsStore: SettingsStore?) {
    private val memoryRegistry = MutableStateFlow(CategoryRegistryState())
    private val memoryMerchantCategories = MutableStateFlow<Map<String, String>>(emptyMap())

    fun registryFlow(): Flow<CategoryRegistryState> =
        settingsStore?.stringFlow(CATEGORY_REGISTRY_KEY)?.map(::decodeCategoryRegistry) ?: memoryRegistry

    fun merchantCategoriesFlow(): Flow<Map<String, String>> =
        settingsStore?.stringFlow(MERCHANT_CATEGORIES_KEY)?.map(::decodeMerchantCategories)
            ?: memoryMerchantCategories

    suspend fun persistRegistry(next: CategoryRegistryState) {
        if (settingsStore != null) {
            settingsStore.setString(CATEGORY_REGISTRY_KEY, encodeCategoryRegistry(next))
        } else {
            memoryRegistry.value = next
        }
    }

    suspend fun persistMerchantCategories(next: Map<String, String>) {
        if (settingsStore != null) {
            settingsStore.setString(MERCHANT_CATEGORIES_KEY, encodeMerchantCategories(next))
        } else {
            memoryMerchantCategories.value = next
        }
    }
}

private fun decodeCategoryRegistry(raw: String?): CategoryRegistryState {
    if (raw.isNullOrBlank()) return CategoryRegistryState()
    return try {
        val obj = JSONObject(raw)
        val custom = mutableListOf<CategoryEntry>()
        obj.optJSONArray("custom")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val name = item.optString("name", "")
                if (name.isBlank()) continue
                custom += CategoryEntry(
                    id = item.optString("id", ""),
                    name = name,
                    parentId = item.optString("parentId", "").ifEmpty { null },
                    system = false,
                    hidden = false,
                    sortOrder = item.optLong("sortOrder", custom.size.toLong()),
                )
            }
        }
        val hidden = linkedSetOf<String>()
        obj.optJSONArray("hidden")?.let { arr ->
            for (i in 0 until arr.length()) {
                val id = arr.optString(i, "")
                if (id.isNotEmpty()) hidden += id
            }
        }
        val limits = LinkedHashMap<String, Long>()
        obj.optJSONObject("limits")?.let { o ->
            val maxLong = java.math.BigDecimal.valueOf(Long.MAX_VALUE)
            val half = java.math.BigDecimal("0.5")
            val maxBigInt = java.math.BigInteger.valueOf(Long.MAX_VALUE)
            for (key in o.keys()) {
                val rounded = when (val raw = o.opt(key)) {
                    is Long -> raw
                    is Int -> raw.toLong()
                    is Short -> raw.toLong()
                    is Byte -> raw.toLong()
                    is java.math.BigInteger -> if (raw.signum() > 0 && raw <= maxBigInt) raw.toLong() else continue
                    is java.math.BigDecimal -> {
                        if (raw < half || raw > maxLong) continue
                        raw.setScale(0, java.math.RoundingMode.HALF_UP).toLong()
                    }
                    is Double -> {
                        if (!raw.isFinite() || raw <= 0.0) continue
                        val bd = java.math.BigDecimal.valueOf(raw)
                        if (bd < half || bd > maxLong) continue
                        bd.setScale(0, java.math.RoundingMode.HALF_UP).toLong()
                    }
                    is Float -> {
                        if (!raw.isFinite() || raw <= 0f) continue
                        val bd = raw.toString().toBigDecimalOrNull() ?: continue
                        if (bd < half || bd > maxLong) continue
                        bd.setScale(0, java.math.RoundingMode.HALF_UP).toLong()
                    }
                    is String -> {
                        val bd = raw.trim().toBigDecimalOrNull() ?: continue
                        if (bd < half || bd > maxLong) continue
                        bd.setScale(0, java.math.RoundingMode.HALF_UP).toLong()
                    }
                    else -> continue
                }
                if (rounded > 0L) limits[key] = rounded
            }
        }
        CategoryRegistryState(custom = custom, hiddenIds = hidden, limitsPaise = limits)
    } catch (_: Exception) {
        CategoryRegistryState()
    }
}

private fun encodeCategoryRegistry(state: CategoryRegistryState): String {
    val obj = JSONObject()
    val custom = JSONArray()
    for (entry in state.custom) {
        val item = JSONObject()
        item.put("id", entry.id)
        item.put("name", entry.name)
        if (entry.parentId != null) item.put("parentId", entry.parentId)
        item.put("sortOrder", entry.sortOrder)
        custom.put(item)
    }
    obj.put("custom", custom)
    obj.put("hidden", JSONArray(state.hiddenIds.sorted()))
    obj.put("limits", JSONObject(state.limitsPaise))
    return obj.toString()
}

private fun decodeMerchantCategories(raw: String?): Map<String, String> {
    if (raw.isNullOrBlank()) return emptyMap()
    return try {
        val obj = JSONObject(raw)
        val untyped = LinkedHashMap<String, Any?>()
        for (key in obj.keys()) untyped[key] = if (obj.isNull(key)) null else obj.opt(key)
        MerchantCategory.sanitizeMerchantCategoryMap(untyped) ?: emptyMap()
    } catch (_: Exception) {
        emptyMap()
    }
}

private fun encodeMerchantCategories(map: Map<String, String>): String = JSONObject(map).toString()

/** Rs text seed for the limit field: "1000" or "1000.50", empty when absent. */
private fun rupeesText(paise: Long?): String {
    if (paise == null || paise <= 0L) return ""
    val rupees = paise / 100
    val rem = (paise % 100).toInt()
    return if (rem == 0) "$rupees" else "$rupees.${rem.toString().padStart(2, '0')}"
}

/** Digits and a single decimal point only. */
private fun sanitizeRupeeInput(raw: String): String {
    val filtered = raw.filter { it.isDigit() || it == '.' }
    val dot = filtered.indexOf('.')
    if (dot < 0) return filtered
    return filtered.substring(0, dot + 1) + filtered.substring(dot + 1).replace(".", "")
}

@Composable
fun CategoriesRoute(
    settingsStore: SettingsStore?,
    repository: KharchaRepository,
    onBack: () -> Unit,
) {
    val store = remember(settingsStore) { CategoriesStore(settingsStore) }
    val planStore = remember(settingsStore) { PlanStore(settingsStore) }
    val context = LocalContext.current
    val rulesStore = remember(settingsStore, context) { RulesStore(settingsStore, context) }
    val registry by remember(store) { store.registryFlow() }
        .collectAsStateWithLifecycle(initialValue = CategoryRegistryState())
    val merchantCategories by remember(store) { store.merchantCategoriesFlow() }
        .collectAsStateWithLifecycle(initialValue = emptyMap<String, String>())
    val planData by remember(planStore) { planStore.dataFlow() }
        .collectAsStateWithLifecycle(initialValue = PlanData())
    var liveTransactions by remember(repository) { mutableStateOf(emptyList<StoredTransaction>()) }
    var transactionsReload by remember { mutableStateOf(0) }
    LaunchedEffect(repository, transactionsReload) {
        liveTransactions = withContext(Dispatchers.IO) { repository.liveTransactions() }
    }
    val transactionRows = remember(liveTransactions) {
        liveTransactions.map { CategoryTx(it.category, it.timestampMs, it.isDeleted) }
    }
    val scope = rememberCoroutineScope()
    var createVisible by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var editFeedback by remember { mutableStateOf<String?>(null) }
    var renameStatus by remember { mutableStateOf<CategoryRenameFeedback?>(null) }

    val entries = remember(registry) { mergeCategoryRegistry(registry.custom, registry.hiddenIds) }
    val editingEntry = editingId?.let { id -> entries.firstOrNull { it.id == id } }
    val sections = remember(entries, registry.limitsPaise, transactionRows) {
        categorySections(
            entries = entries,
            limitsPaise = registry.limitsPaise,
            counts = countTransactionsThisMonth(transactionRows, System.currentTimeMillis()),
        )
    }

    CategoriesScreen(
        sections = sections,
        status = renameStatus,
        onBack = onBack,
        onCreate = {
            editFeedback = null
            createVisible = true
        },
        onRename = { entry ->
            editFeedback = null
            editingId = entry.id
        },
        onToggleHidden = { entry ->
            scope.launch {
                val hidden = if (entry.id in registry.hiddenIds) {
                    registry.hiddenIds - entry.id
                } else {
                    registry.hiddenIds + entry.id
                }
                store.persistRegistry(registry.copy(hiddenIds = hidden))
            }
        },
    )

    if (createVisible || editingEntry != null) {
        CategoryEditDialog(
            entry = editingEntry,
            entries = entries,
            currentLimitPaise = editingEntry?.let { registry.limitsPaise[it.id] },
            feedback = editFeedback,
            onDismiss = {
                createVisible = false
                editingId = null
                editFeedback = null
            },
            onSave = { name, limitPaise ->
                val currentEdit = editingEntry
                if (currentEdit == null) {
                    val nextCustom = CategoryRegistry.ensureCustomCategory(registry.custom, name)
                    val savedId = CategoryRegistry.idForCategoryName(nextCustom, name)
                    val limits = LinkedHashMap(registry.limitsPaise)
                    if (savedId != null) {
                        if (limitPaise != null) limits[savedId] = limitPaise else limits.remove(savedId)
                    }
                    scope.launch {
                        store.persistRegistry(registry.copy(custom = nextCustom, limitsPaise = limits))
                    }
                    createVisible = false
                } else if (currentEdit.system) {
                    val limits = LinkedHashMap(registry.limitsPaise)
                    if (limitPaise != null) limits[currentEdit.id] = limitPaise else limits.remove(currentEdit.id)
                    scope.launch {
                        store.persistRegistry(registry.copy(limitsPaise = limits))
                    }
                    renameStatus = CategoryRenameFeedback(
                        message = if (limitPaise != null) {
                            "Updated limit for ${currentEdit.name}."
                        } else {
                            "Cleared limit for ${currentEdit.name}."
                        },
                        isError = false,
                    )
                    editFeedback = null
                    editingId = null
                } else {
                    scope.launch {
                        val result = planCategoryRename(
                            entries = entries,
                            registry = registry,
                            merchantCategories = merchantCategories,
                            budgets = planData.budgets,
                            transactions = liveTransactions.map { RenameTx(it.id, it.category) },
                            id = currentEdit.id,
                            rawName = name,
                        )
                        when (result) {
                            is CategoryRenameResult.Invalid -> {
                                editFeedback = categoryRenameRejectionMessage(result.reason)
                            }
                            is CategoryRenameResult.Ready -> {
                                val limits = LinkedHashMap(result.plan.limitsPaise)
                                if (limitPaise != null) limits[currentEdit.id] = limitPaise
                                else limits.remove(currentEdit.id)
                                val outcome = applyCategoryRename(
                                    plan = result.plan.copy(limitsPaise = limits),
                                    hiddenIds = registry.hiddenIds,
                                    repository = repository,
                                    categoriesStore = store,
                                    planStore = planStore,
                                    rulesStore = rulesStore,
                                )
                                renameStatus = CategoryRenameFeedback(
                                    message = formatCategoryRenameOutcome(outcome),
                                    isError = outcome.hasFailures,
                                )
                                editFeedback = null
                                createVisible = false
                                editingId = null
                                transactionsReload += 1
                            }
                        }
                    }
                }
            },
        )
    }
}

@Composable
fun CategoriesScreen(
    sections: CategorySections,
    onBack: () -> Unit,
    onCreate: () -> Unit,
    onRename: (CategoryEntry) -> Unit,
    onToggleHidden: (CategoryEntry) -> Unit,
    status: CategoryRenameFeedback? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                Text("Back")
            }
            Text(
                text = "Categories",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = onCreate, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                Text("New category")
            }
        }

        if (status != null) {
            Text(
                text = status.message,
                style = MaterialTheme.typography.bodyMedium,
                color = if (status.isError) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { KharchaSectionHeader(title = "System") }
            items(sections.system, key = { it.entry.id }) { row ->
                CategoryCard(row = row, onRename = onRename, onToggleHidden = onToggleHidden)
            }
            item { KharchaSectionHeader(title = "Custom") }
            if (sections.custom.isEmpty()) {
                item {
                    KharchaEmptyState(
                        title = "No custom categories yet.",
                        subtitle = "Tap New category to add one.",
                    )
                }
            } else {
                items(sections.custom, key = { it.entry.id }) { row ->
                    CategoryCard(row = row, onRename = onRename, onToggleHidden = onToggleHidden)
                }
            }
        }
    }
}

/**
 * Applies a planned rename. Transaction rows update first on IO, one id at a
 * time; every failed write is collected, never silently dropped. The registry,
 * learned categories and budgets persist best-effort afterwards, each error
 * reported in the outcome.
 */
private suspend fun applyCategoryRename(
    plan: CategoryRenamePlan,
    hiddenIds: Set<String>,
    repository: KharchaRepository,
    categoriesStore: CategoriesStore,
    planStore: PlanStore,
    rulesStore: RulesStore,
): CategoryRenameOutcome {
    val live = withContext(Dispatchers.IO) { repository.liveTransactions() }.associateBy { it.id }
    var transactionsRenamed = 0
    val transactionFailures = mutableListOf<Long>()
    for (id in plan.transactionIds) {
        val tx = live[id]
        if (tx == null) {
            transactionFailures += id
            continue
        }
        val updated = withContext(Dispatchers.IO) {
            repository.updateTransactionPreservingReview(id, tx.merchant, plan.newName, tx.note, tx.isIncome)
        }
        if (updated) transactionsRenamed += 1 else transactionFailures += id
    }

    val errors = mutableListOf<String>()
    var budgetsRenamed = 0
    var budgetsDropped = 0
    var aliasesRenamed = 0
    var rulesRenamed = 0

    runCatching {
        categoriesStore.persistRegistry(
            CategoryRegistryState(
                custom = plan.nextCustom,
                hiddenIds = hiddenIds,
                limitsPaise = plan.limitsPaise,
            ),
        )
    }.onFailure { errors += "Category registry not saved: ${it.reason()}" }

    runCatching { categoriesStore.persistMerchantCategories(plan.merchantCategories) }
        .onSuccess { aliasesRenamed = plan.aliasesRenamed }
        .onFailure { errors += "Learned categories not saved: ${it.reason()}" }

    for (row in plan.budgetSaves) {
        runCatching { planStore.saveBudget(row) }
            .onSuccess { budgetsRenamed += 1 }
            .onFailure { errors += "Budget ${row.category} not saved: ${it.reason()}" }
    }
    for (id in plan.budgetDeletes) {
        runCatching { planStore.deleteBudget(id) }
            .onSuccess { budgetsDropped += 1 }
            .onFailure { errors += "Duplicate budget $id not removed: ${it.reason()}" }
    }

    runCatching { rulesStore.renameCategory(plan.oldName, plan.newName) }
        .onSuccess { report ->
            rulesRenamed = report.changed
            report.error?.let { errors += it }
        }
        .onFailure { errors += "Smart rules not saved: ${it.reason()}" }

    return CategoryRenameOutcome(
        transactionsRenamed = transactionsRenamed,
        transactionFailures = transactionFailures,
        budgetsRenamed = budgetsRenamed,
        budgetsDropped = budgetsDropped,
        aliasesRenamed = aliasesRenamed,
        rulesRenamed = rulesRenamed,
        persistErrors = errors,
    )
}

private fun Throwable.reason(): String =
    message?.takeIf { it.isNotBlank() } ?: this::class.simpleName ?: "unknown error"

@Composable
private fun CategoryCard(
    row: CategoryRow,
    onRename: (CategoryEntry) -> Unit,
    onToggleHidden: (CategoryEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val entry = row.entry
    KharchaCard(
        modifier = modifier.then(if (entry.hidden) Modifier.alpha(0.55f) else Modifier),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CategoryBadge(category = entry.name, size = 40.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = categoryRowSubtitle(row),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = { onRename(entry) },
                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                ) {
                    Text(if (entry.system) "Limit" else "Rename")
                }
                TextButton(
                    onClick = { onToggleHidden(entry) },
                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                ) {
                    Text(if (entry.hidden) "Show" else "Hide")
                }
            }
        }
    }
}

@Composable
private fun CategoryEditDialog(
    entry: CategoryEntry?,
    entries: List<CategoryEntry>,
    currentLimitPaise: Long?,
    feedback: String?,
    onDismiss: () -> Unit,
    onSave: (name: String, limitPaise: Long?) -> Unit,
) {
    var name by remember(entry?.id) { mutableStateOf(entry?.name ?: "") }
    var limitText by remember(entry?.id) { mutableStateOf(rupeesText(currentLimitPaise)) }

    val isSystem = entry?.system == true
    val trimmed = name.trim()
    val isDuplicate = !isSystem && trimmed.isNotEmpty() && entries.any {
        it.id != entry?.id && categoryNameKey(it.name) == categoryNameKey(trimmed)
    }
    val parsedLimit = if (limitText.isBlank()) null else Money.parseRupeesToPaise(limitText)
    val limitInvalid = limitText.isNotBlank() && parsedLimit == null
    val canSave = (isSystem || (trimmed.isNotEmpty() && !isDuplicate)) && !limitInvalid

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when {
                    entry == null -> "New category"
                    isSystem -> "Monthly limit"
                    else -> "Rename category"
                },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (!isSystem) name = it.take(80) },
                    label = { Text("Category name") },
                    placeholder = { Text("e.g. Pets") },
                    singleLine = true,
                    enabled = !isSystem,
                    isError = isDuplicate,
                    supportingText = {
                        when {
                            isSystem -> Text("Built-in category name can't be changed")
                            isDuplicate -> Text("That category already exists")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = limitText,
                    onValueChange = { limitText = sanitizeRupeeInput(it) },
                    label = { Text("Monthly limit (₹)") },
                    placeholder = { Text("Optional") },
                    singleLine = true,
                    isError = limitInvalid,
                    supportingText = {
                        when {
                            limitInvalid -> Text("Enter a number like 1000 or 1000.50")
                            parsedLimit != null && parsedLimit > 0L ->
                                Text("Saves as ${Money.formatPaise(parsedLimit)}")
                            else -> Text("Leave empty for no limit")
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (feedback != null) {
                    Text(
                        text = feedback,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val current = entry
                    if (canSave) onSave(if (current != null && current.system) current.name else trimmed, parsedLimit?.takeIf { it > 0L })
                },
                enabled = canSave,
            ) {
                Text(if (entry == null) "Create" else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

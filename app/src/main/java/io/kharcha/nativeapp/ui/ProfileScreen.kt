package io.kharcha.nativeapp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.data.CorrectionEventCounters
import io.kharcha.data.SettingsStore
import io.kharcha.data.correctionFixRate
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.icons.AccountBadge
import io.kharcha.nativeapp.ui.icons.AccountChip
import io.kharcha.nativeapp.ui.icons.AccountKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** SettingsStore key for the explicit theme choice ("dark" / "light" / absent = system). */
const val THEME_MODE_KEY = "appearance.themeMode"

internal fun resolveDarkTheme(themeMode: String?, systemDark: Boolean): Boolean = when (themeMode) {
    "dark" -> true
    "light" -> false
    else -> systemDark
}

data class ProfileUiState(
    val isLoading: Boolean = true,
    val listenerBound: Boolean = false,
    val transactionCount: Int = 0,
    val needsReviewCount: Int = 0,
    // null counters = unavailable (no store wired) or not yet emitted first value.
    val counters: CorrectionEventCounters? = null,
    val themePersisted: Boolean = false,
    val darkResolved: Boolean = false,
    val accounts: List<AccountChip> = emptyList(),
    val error: String? = null,
)

private data class ProfileSnapshot(
    val transactionCount: Int,
    val needsReviewCount: Int,
    val listenerBound: Boolean,
    val accounts: List<AccountChip>,
)

class ProfileViewModel(
    private val repository: KharchaRepository,
    private val settingsStore: SettingsStore?,
    private val systemDark: Boolean,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _uiState = MutableStateFlow(
        ProfileUiState(themePersisted = settingsStore != null, darkResolved = systemDark),
    )
    val uiState: StateFlow<ProfileUiState> = _uiState.asStateFlow()

    // In-memory fallback only when no SettingsStore is wired (not the app path).
    private var inMemoryDark: Boolean? = null

    init {
        refreshRepoCounts()
        if (settingsStore != null) {
            viewModelScope.launch {
                settingsStore.correctionEventCounters.collect { counters ->
                    _uiState.update { it.copy(counters = counters, isLoading = false) }
                }
            }
            viewModelScope.launch {
                settingsStore.stringFlow(THEME_MODE_KEY).collect { mode ->
                    _uiState.update { it.copy(darkResolved = resolveDarkTheme(mode, systemDark)) }
                }
            }
        }
    }

    fun refreshRepoCounts() {
        viewModelScope.launch {
            try {
                val snapshot = withContext(ioDispatcher) {
                    ProfileSnapshot(
                        transactionCount = repository.transactionCount(),
                        needsReviewCount = repository.needsReviewCount(),
                        listenerBound = repository.isNotificationListenerBound(),
                        // Card bills are the only account-shaped rows the repository exposes today.
                        accounts = repository.cardBills(limit = 8).map { bill ->
                            AccountChip(
                                kind = AccountKind.CARD,
                                label = bill.bankName ?: bill.sender,
                                mask = bill.accountMask,
                            )
                        },
                    )
                }
                _uiState.update {
                    it.copy(
                        transactionCount = snapshot.transactionCount,
                        needsReviewCount = snapshot.needsReviewCount,
                        listenerBound = snapshot.listenerBound,
                        accounts = snapshot.accounts,
                        error = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(error = "Couldn't load profile counts.") }
            }
        }
    }

    // Theme toggle persisted via SettingsStore generic key when wired (the
    // app path in MainActivity); in-memory only as a no-store fallback.
    fun onDarkThemeChange(dark: Boolean) {
        val store = settingsStore
        if (store == null) {
            inMemoryDark = dark
            _uiState.update { it.copy(darkResolved = dark) }
            return
        }
        viewModelScope.launch {
            store.setString(THEME_MODE_KEY, if (dark) "dark" else "light")
        }
    }
}

fun profileViewModelFactory(
    repository: KharchaRepository,
    settingsStore: SettingsStore?,
    systemDark: Boolean,
): ViewModelProvider.Factory =
    kharchaViewModelFactory { ProfileViewModel(repository, settingsStore, systemDark) }

@Composable
fun ProfileRoute(
    repository: KharchaRepository,
    settingsStore: SettingsStore?,
    systemDark: Boolean,
    onOpenReview: () -> Unit,
    onOpenUnrecognized: () -> Unit,
    onOpenCaptureStatus: () -> Unit,
    onOpenSmsCheckup: () -> Unit,
    onOpenRules: () -> Unit,
    onOpenCategories: () -> Unit,
    onOpenLearnedCategories: () -> Unit,
    onOpenPlan: () -> Unit,
    onOpenAchievements: () -> Unit,
    onOpenCalendar: () -> Unit,
    onOpenReviews: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenNetWorth: () -> Unit,
    onOpenImportStatement: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val viewModel: ProfileViewModel = viewModel(
        factory = profileViewModelFactory(repository, settingsStore, systemDark),
    )
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    ProfileScreen(
        uiState = uiState,
        onDarkThemeChange = viewModel::onDarkThemeChange,
        onOpenReview = onOpenReview,
        onOpenUnrecognized = onOpenUnrecognized,
        onOpenCaptureStatus = onOpenCaptureStatus,
        onOpenSmsCheckup = onOpenSmsCheckup,
        onOpenRules = onOpenRules,
        onOpenCategories = onOpenCategories,
        onOpenLearnedCategories = onOpenLearnedCategories,
        onOpenPlan = onOpenPlan,
        onOpenAchievements = onOpenAchievements,
        onOpenCalendar = onOpenCalendar,
        onOpenReviews = onOpenReviews,
        onOpenAccounts = onOpenAccounts,
        onOpenNetWorth = onOpenNetWorth,
        onOpenImportStatement = onOpenImportStatement,
        onBack = onBack,
        modifier = modifier,
    )
}

@Composable
fun ProfileScreen(
    uiState: ProfileUiState,
    onDarkThemeChange: (Boolean) -> Unit,
    onOpenReview: () -> Unit,
    onOpenUnrecognized: () -> Unit,
    onOpenCaptureStatus: () -> Unit,
    onOpenSmsCheckup: () -> Unit,
    onOpenRules: () -> Unit,
    onOpenCategories: () -> Unit,
    onOpenLearnedCategories: () -> Unit,
    onOpenPlan: () -> Unit,
    onOpenAchievements: () -> Unit,
    onOpenCalendar: () -> Unit,
    onOpenReviews: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenNetWorth: () -> Unit,
    onOpenImportStatement: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extra = LocalKharchaExtraColors.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TextButton(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
            Text(text = "Back")
        }
        Text(text = "Profile", style = MaterialTheme.typography.headlineMedium)

        if (uiState.accounts.isNotEmpty()) {
            Text(
                text = "Accounts",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
            uiState.accounts.forEach { account -> AccountRow(account = account) }
            HorizontalDivider(color = extra.hairline, modifier = Modifier.padding(vertical = 8.dp))
        }

        ProfileLine(
            label = "Notification listener",
            value = if (uiState.listenerBound) "Active" else "Reconnecting…",
        )
        ProfileLine(
            label = "Transactions",
            value = "${uiState.transactionCount}",
            tnum = true,
        )
        OutlinedButton(
            onClick = onOpenReview,
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        ) {
            Text(
                text = "Review inbox (${uiState.needsReviewCount})",
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
            )
        }
        OutlinedButton(
            onClick = onOpenUnrecognized,
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        ) {
            Text(text = "Unrecognized messages", style = MaterialTheme.typography.labelLarge)
        }
        OutlinedButton(
            onClick = onOpenCaptureStatus,
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        ) {
            Text(text = "Capture status", style = MaterialTheme.typography.labelLarge)
        }
        OutlinedButton(
            onClick = onOpenSmsCheckup,
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        ) {
            Text(text = "SMS check-up", style = MaterialTheme.typography.labelLarge)
        }
        OutlinedButton(
            onClick = onOpenRules,
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        ) {
            Text(text = "Smart rules", style = MaterialTheme.typography.labelLarge)
        }
        OutlinedButton(
            onClick = onOpenCategories,
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        ) {
            Text(text = "Categories", style = MaterialTheme.typography.labelLarge)
        }
        OutlinedButton(
            onClick = onOpenLearnedCategories,
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        ) {
            Text(text = "Learned categories", style = MaterialTheme.typography.labelLarge)
        }
        OutlinedButton(
            onClick = onOpenPlan,
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        ) {
            Text(text = "Plan", style = MaterialTheme.typography.labelLarge)
        }
        OutlinedButton(
            onClick = onOpenAchievements,
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        ) {
            Text(text = "Achievements", style = MaterialTheme.typography.labelLarge)
        }
        OutlinedButton(
            onClick = onOpenCalendar,
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        ) {
            Text(text = "Spending calendar", style = MaterialTheme.typography.labelLarge)
        }
        OutlinedButton(
            onClick = onOpenReviews,
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        ) {
            Text(text = "Reviews", style = MaterialTheme.typography.labelLarge)
        }
        OutlinedButton(
            onClick = onOpenAccounts,
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        ) {
            Text(text = "Accounts", style = MaterialTheme.typography.labelLarge)
        }
        OutlinedButton(
            onClick = onOpenNetWorth,
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        ) {
            Text(text = "Net worth", style = MaterialTheme.typography.labelLarge)
        }
        OutlinedButton(
            onClick = onOpenImportStatement,
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        ) {
            Text(text = "Import statement", style = MaterialTheme.typography.labelLarge)
        }

        uiState.counters?.takeIf { it.approveAsIs > 0 || it.fixFields > 0 || it.editNeverReviewed > 0 }?.let { counters ->
            Text(
                text = "Correction counters",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
            if (counters.approveAsIs > 0) ProfileLine(label = "Approved as-is", value = "${counters.approveAsIs}", tnum = true)
            if (counters.fixFields > 0) ProfileLine(label = "Fixed fields", value = "${counters.fixFields}", tnum = true)
            if (counters.editNeverReviewed > 0) ProfileLine(label = "Edited, never reviewed", value = "${counters.editNeverReviewed}", tnum = true)
            val fixRate = correctionFixRate(counters)
            val rate = fixRate.rate
            if (fixRate.reviewedEvents >= 5 && rate != null) Text(
                text = if (true) {
                    // JS Math.round is half-up; Kotlin roundToInt is ties-to-even.
                    "${kotlin.math.floor(rate * 100 + 0.5).toInt()}% of reviewed transactions were fixed."
                } else {
                    "No reviewed transactions yet."
                },
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } ?: Text(
            // Honest placeholder only on the no-store path; app path wires SettingsStore.
            text = "Correction counters aren't available yet.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )

        HorizontalDivider(color = extra.hairline, modifier = Modifier.padding(vertical = 8.dp))

        Row(
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = "Dark theme", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = if (uiState.themePersisted) "Saved on this device." else "Kept for this session only.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = uiState.darkResolved,
                onCheckedChange = onDarkThemeChange,
                modifier = Modifier.sizeIn(minHeight = 48.dp, minWidth = 48.dp)
                    .semantics { contentDescription = "Dark theme" },
            )
        }
        if (uiState.error != null) {
            Text(
                text = uiState.error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun AccountRow(account: AccountChip, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AccountBadge(kind = account.kind, label = account.label)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = account.label.ifBlank { "Account" },
                style = MaterialTheme.typography.titleMedium,
            )
            account.mask?.takeIf { it.isNotBlank() }?.let { mask ->
                Text(
                    text = mask,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ProfileLine(label: String, value: String, tnum: Boolean = false, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(
                fontFeatureSettings = if (tnum) "tnum" else null,
            ),
        )
    }
}

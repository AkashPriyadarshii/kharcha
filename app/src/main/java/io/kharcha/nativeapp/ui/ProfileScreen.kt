package io.kharcha.nativeapp.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import io.kharcha.logic.Money
import io.kharcha.logic.NumberGrouping
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.data.CorrectionEventCounters
import io.kharcha.data.SettingsStore
import io.kharcha.data.correctionFixRate
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.Diagnostics
import io.kharcha.logic.DiagnosticsInput
import io.kharcha.logic.SettingsAction
import io.kharcha.logic.SettingsEntry
import io.kharcha.logic.SupportLinks
import io.kharcha.nativeapp.BuildConfig
import io.kharcha.nativeapp.R
import io.kharcha.nativeapp.theme.KharchaAccent
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.theme.dynamicColorAvailable
import io.kharcha.nativeapp.theme.resolveDynamicColor
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaEmptyState
import io.kharcha.nativeapp.ui.design.KharchaInitialTile
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaProgressBar
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import io.kharcha.nativeapp.ui.design.pressScale
import io.kharcha.nativeapp.ui.icons.AccountBadge
import io.kharcha.nativeapp.ui.icons.AccountChip
import io.kharcha.nativeapp.ui.icons.AccountKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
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

const val SHAKE_TO_HIDE_SETTINGS_KEY = "prefs.shakeToHide"

data class ProfileUiState(
    val isLoading: Boolean = true,
    val listenerBound: Boolean = false,
    val transactionCount: Int = 0,
    val needsReviewCount: Int = 0,
    /** Capped at the inbox listing limit; feeds the diagnostics report only. */
    val unrecognizedCount: Int = 0,
    // null counters = unavailable (no store wired) or not yet emitted first value.
    val counters: CorrectionEventCounters? = null,
    val themePersisted: Boolean = false,
    val darkResolved: Boolean = false,
    val accent: KharchaAccent = KharchaAccent.Emerald,
    val amoled: Boolean = false,
    /** Wallpaper colors; only honoured on API 31+ (see [resolveDynamicColor]). */
    val dynamicColor: Boolean = false,
    /** Avatar glyph from [PROFILE_GLYPHS]; unknown values already sanitized. */
    val profileGlyph: String = DEFAULT_PROFILE_GLYPH,
    val stealth: Boolean = false,
    val shakeToHide: Boolean = false,
    val numberFormat: String = "in",
    val appLockEnabled: Boolean = false,
    val appLockTimeoutMs: Long = DEFAULT_LOCK_TIMEOUT_MS,
    val accounts: List<AccountChip> = emptyList(),
    val error: String? = null,
)

private data class ProfileSnapshot(
    val transactionCount: Int,
    val needsReviewCount: Int,
    val unrecognizedCount: Int,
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

    private val appLockStore = AppLockStore(settingsStore)
    private val themeVariantStore = ThemeVariantStore(settingsStore)

    // In-memory fallback only when no SettingsStore is wired (not the app path).
    private var inMemoryDark: Boolean? = null

    init {
        refreshRepoCounts()
        viewModelScope.launch {
            repository.transactionRevisions.drop(1).collect { refreshRepoCounts() }
        }
        viewModelScope.launch {
            repository.cardBillRevisions.drop(1).collect { refreshRepoCounts() }
        }
        viewModelScope.launch {
            appLockStore.enabledFlow().collect { enabled ->
                _uiState.update { it.copy(appLockEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            appLockStore.timeoutFlow().collect { timeoutMs ->
                _uiState.update { it.copy(appLockTimeoutMs = timeoutMs) }
            }
        }
        viewModelScope.launch {
            themeVariantStore.accentFlow().collect { accent ->
                _uiState.update { it.copy(accent = accent) }
            }
        }
        viewModelScope.launch {
            themeVariantStore.amoledFlow().collect { amoled ->
                _uiState.update { it.copy(amoled = amoled) }
            }
        }
        viewModelScope.launch {
            themeVariantStore.dynamicColorFlow().collect { dynamic ->
                _uiState.update { it.copy(dynamicColor = dynamic) }
            }
        }
        viewModelScope.launch {
            themeVariantStore.profileGlyphFlow().collect { glyph ->
                _uiState.update { it.copy(profileGlyph = glyph) }
            }
        }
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
            viewModelScope.launch {
                settingsStore.booleanFlow(STEALTH_SETTINGS_KEY, false).collect { hide ->
                    _uiState.update { it.copy(stealth = hide) }
                }
            }
            viewModelScope.launch {
                settingsStore.booleanFlow(SHAKE_TO_HIDE_SETTINGS_KEY, false).collect { enabled ->
                    _uiState.update { it.copy(shakeToHide = enabled) }
                }
            }
            viewModelScope.launch {
                settingsStore.stringFlow(NUMBER_FORMAT_SETTINGS_KEY).collect { fmt ->
                    val normalized = if (fmt == "intl") "intl" else "in"
                    Money.setNumberGroupingConfig(normalized)
                    _uiState.update { it.copy(numberFormat = normalized) }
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
                        // No exact unrecognized count on the repository API;
                        // the inbox listing is capped at 200 rows.
                        unrecognizedCount = repository.unrecognizedInbox(limit = 200).size,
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
                        unrecognizedCount = snapshot.unrecognizedCount,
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

    /** Accent choice persisted under `appearance.accent`; applied app-wide by MainActivity. */
    fun onAccentChange(accent: KharchaAccent) {
        viewModelScope.launch { themeVariantStore.setAccent(accent) }
    }

    /** AMOLED flag persisted under `appearance.amoled`; only affects dark mode. */
    fun onAmoledChange(enabled: Boolean) {
        viewModelScope.launch { themeVariantStore.setAmoled(enabled) }
    }

    /** Dynamic color persisted under `appearance.dynamicColor`; applied by MainActivity on API 31+. */
    fun onDynamicColorChange(enabled: Boolean) {
        viewModelScope.launch { themeVariantStore.setDynamicColor(enabled) }
    }

    /** Avatar glyph persisted under `profile.glyph`; sanitized by the store. */
    fun onProfileGlyphChange(glyph: String) {
        viewModelScope.launch { themeVariantStore.setProfileGlyph(glyph) }
    }

    /** Privacy mode: masks every amount routed through the stealth boundary. */
    fun onStealthChange(hideAmounts: Boolean) {
        val store = settingsStore
        if (store == null) {
            _uiState.update { it.copy(stealth = hideAmounts) }
            return
        }
        viewModelScope.launch {
            store.setBoolean(STEALTH_SETTINGS_KEY, hideAmounts)
        }
    }

    /** Opt-in accelerometer toggle for privacy mode. */
    fun onShakeToHideChange(enabled: Boolean) {
        val store = settingsStore
        if (store == null) {
            _uiState.update { it.copy(shakeToHide = enabled) }
            return
        }
        viewModelScope.launch {
            store.setBoolean(SHAKE_TO_HIDE_SETTINGS_KEY, enabled)
        }
    }

    /** Number grouping preference: "in" (lakh-crore) or "intl" (thousands). */
    fun onNumberFormatChange(format: String) {
        val normalized = if (format == "intl") "intl" else "in"
        Money.setNumberGroupingConfig(normalized)
        val store = settingsStore
        if (store == null) {
            _uiState.update { it.copy(numberFormat = normalized) }
            return
        }
        viewModelScope.launch {
            store.setString(NUMBER_FORMAT_SETTINGS_KEY, normalized)
        }
    }

    /** App lock: persisted gate flag, read by AppLockGate at the activity root. */
    fun onAppLockChange(enabled: Boolean) {
        viewModelScope.launch { appLockStore.setEnabled(enabled) }
    }

    fun onAppLockTimeoutChange(timeoutMs: Long) {
        viewModelScope.launch { appLockStore.setTimeout(timeoutMs) }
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
    onOpenShareCard: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenNetWorth: () -> Unit,
    onOpenImportStatement: () -> Unit,
    onOpenBackup: () -> Unit,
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
        onAccentChange = viewModel::onAccentChange,
        onAmoledChange = viewModel::onAmoledChange,
        onDynamicColorChange = viewModel::onDynamicColorChange,
        onProfileGlyphChange = viewModel::onProfileGlyphChange,
        onStealthChange = viewModel::onStealthChange,
        onShakeToHideChange = viewModel::onShakeToHideChange,
        onNumberFormatChange = viewModel::onNumberFormatChange,
        onAppLockChange = viewModel::onAppLockChange,
        onAppLockTimeoutChange = viewModel::onAppLockTimeoutChange,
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
        onOpenShareCard = onOpenShareCard,
        onOpenAccounts = onOpenAccounts,
        onOpenNetWorth = onOpenNetWorth,
        onOpenImportStatement = onOpenImportStatement,
        onOpenBackup = onOpenBackup,
        onBack = onBack,
        settingsStore = settingsStore,
        modifier = modifier,
    )
}

@Composable
fun ProfileScreen(
    uiState: ProfileUiState,
    onDarkThemeChange: (Boolean) -> Unit,
    onAccentChange: (KharchaAccent) -> Unit,
    onAmoledChange: (Boolean) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    onProfileGlyphChange: (String) -> Unit,
    onStealthChange: (Boolean) -> Unit,
    onAppLockChange: (Boolean) -> Unit,
    onAppLockTimeoutChange: (Long) -> Unit,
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
    onOpenShareCard: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenNetWorth: () -> Unit,
    onOpenImportStatement: () -> Unit,
    onOpenBackup: () -> Unit,
    onBack: () -> Unit,
    settingsStore: SettingsStore? = null,
    modifier: Modifier = Modifier,
    onShakeToHideChange: (Boolean) -> Unit = {},
    onNumberFormatChange: (String) -> Unit = {},
) {
    val extra = LocalKharchaExtraColors.current
    // Exchange rates is a settings sub-screen hosted in place: the Profile hub
    // owns the back behavior, so no shell/nav route is needed. System back
    // closes the sub-screen instead of leaving the Profile tab.
    var exchangeRatesOpen by rememberSaveable { mutableStateOf(false) }
    var reimbursementsOpen by rememberSaveable { mutableStateOf(false) }
    var loansOpen by rememberSaveable { mutableStateOf(false) }
    if (exchangeRatesOpen) {
        BackHandler { exchangeRatesOpen = false }
        ExchangeRatesRoute(
            settingsStore = settingsStore,
            onBack = { exchangeRatesOpen = false },
            modifier = modifier,
        )
        return
    }
    if (reimbursementsOpen) {
        BackHandler { reimbursementsOpen = false }
        ReimbursementsRoute(
            settingsStore = settingsStore,
            stealth = uiState.stealth,
            onBack = { reimbursementsOpen = false },
            modifier = modifier,
        )
        return
    }
    if (loansOpen) {
        BackHandler { loansOpen = false }
        LoansRoute(
            settingsStore = settingsStore,
            stealth = uiState.stealth,
            onBack = { loansOpen = false },
            modifier = modifier,
        )
        return
    }
    val context = LocalContext.current
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    val deviceSecure = rememberDeviceSecure()
    var query by rememberSaveable { mutableStateOf("") }
    var pendingSection by remember { mutableStateOf<String?>(null) }
    var diagnosticsCopied by remember { mutableStateOf(false) }
    val appearanceRequester = remember { BringIntoViewRequester() }
    val aboutRequester = remember { BringIntoViewRequester() }

    val versionLabel = "Kharcha ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

    // Built on press only, like the JS section: permission state and inbox
    // counts are read at that moment, never during render.
    fun buildDiagnostics(): String = Diagnostics.formatDiagnostics(
        DiagnosticsInput(
            version = BuildConfig.VERSION_NAME,
            build = BuildConfig.VERSION_CODE.toString(),
            os = "Android ${Build.VERSION.RELEASE ?: "unknown"}",
            arch = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
            deviceModel = Build.MODEL?.takeIf { it.isNotBlank() },
            // Native profile state exposes the bound flag only.
            listenerEnabled = uiState.listenerBound,
            listenerBound = uiState.listenerBound,
            smsAccess = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_SMS,
            ) == PackageManager.PERMISSION_GRANTED,
            smsRealtimeAccess = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECEIVE_SMS,
            ) == PackageManager.PERMISSION_GRANTED,
            transactionCount = uiState.transactionCount.toLong(),
            unrecognizedCount = uiState.unrecognizedCount.toLong(),
        ),
    )

    fun openExternal(buildUrl: () -> String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(buildUrl()))
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "No app on this device can open that link.", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(context, "No app on this device can open that link.", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(diagnosticsCopied) {
        if (diagnosticsCopied) {
            delay(3000)
            diagnosticsCopied = false
        }
    }

    // A toggle or About hit has nowhere to navigate: clear the search, then
    // scroll the matching card into view once the grouped screen is composed
    // again.
    LaunchedEffect(pendingSection, query) {
        val section = pendingSection
        if (section != null && query.isBlank()) {
            when (section) {
                APPEARANCE_SECTION_ID -> appearanceRequester.bringIntoView()
                ABOUT_SECTION_ID -> aboutRequester.bringIntoView()
            }
            pendingSection = null
        }
    }

    fun openDestination(destination: ProfileDestination) {
        when (destination) {
            ProfileDestination.REVIEW -> onOpenReview()
            ProfileDestination.UNRECOGNIZED -> onOpenUnrecognized()
            ProfileDestination.CAPTURE_STATUS -> onOpenCaptureStatus()
            ProfileDestination.SMS_CHECKUP -> onOpenSmsCheckup()
            ProfileDestination.RULES -> onOpenRules()
            ProfileDestination.CATEGORIES -> onOpenCategories()
            ProfileDestination.LEARNED_CATEGORIES -> onOpenLearnedCategories()
            ProfileDestination.PLAN -> onOpenPlan()
            ProfileDestination.ACHIEVEMENTS -> onOpenAchievements()
            ProfileDestination.CALENDAR -> onOpenCalendar()
            ProfileDestination.REVIEWS -> onOpenReviews()
            ProfileDestination.SHARE_CARD -> onOpenShareCard()
            ProfileDestination.ACCOUNTS -> onOpenAccounts()
            ProfileDestination.NET_WORTH -> onOpenNetWorth()
            ProfileDestination.IMPORT_STATEMENT -> onOpenImportStatement()
            // In-place sub-screens: same toggles the Money rows flip.
            ProfileDestination.EXCHANGE_RATES -> exchangeRatesOpen = true
            ProfileDestination.REIMBURSEMENTS -> reimbursementsOpen = true
            ProfileDestination.LOANS -> loansOpen = true
        }
    }

    val onSearchEntryClick: (SettingsEntry) -> Unit = { entry ->
        when (val action = entry.action) {
            is SettingsAction.Route ->
                profileDestinationForRoute(action.route)?.let { openDestination(it) }
            is SettingsAction.OpenSettingsSection -> {
                query = ""
                pendingSection = action.sectionId
            }
            SettingsAction.None -> Unit
        }
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                onClick = onBack,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, extra.hairline),
                modifier = Modifier.size(48.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = ProfileBackIcon,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Text(
                text = "Profile",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f),
            )
        }

        ProfileSearchField(query = query, onQueryChange = { query = it })
        if (query.isNotBlank()) {
            ProfileSearchResults(
                results = profileSearchResults(query),
                onEntryClick = onSearchEntryClick,
            )
            return@Column
        }

        var glyphPickerOpen by rememberSaveable { mutableStateOf(false) }
        KharchaCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .sizeIn(minHeight = 56.dp)
                        .clip(MaterialTheme.shapes.small)
                        .clickable { glyphPickerOpen = true }
                        .semantics {
                            contentDescription =
                                "Profile icon, ${profileGlyphLabel(uiState.profileGlyph)}. Change icon"
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    KharchaInitialTile(text = profileGlyphDisplay(uiState.profileGlyph), size = 56.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = "Your profile", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (uiState.listenerBound) "Auto-capture on" else "Auto-capture paused",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (uiState.listenerBound) extra.income else extra.warn,
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = extra.accentTint,
                            modifier = Modifier.padding(top = 6.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_lock),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(12.dp).clearAndSetSemantics { },
                                )
                                Text(
                                    text = "Local-only · On this device",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
                KharchaPill(
                    text = "Back up",
                    selected = true,
                    onClick = onOpenBackup,
                )
            }
        }
        if (glyphPickerOpen) {
            AlertDialog(
                onDismissRequest = { glyphPickerOpen = false },
                shape = MaterialTheme.shapes.medium,
                title = { Text(text = "Profile icon") },
                text = {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PROFILE_GLYPHS.forEach { option ->
                            val selected = uiState.profileGlyph == option.glyph
                            KharchaPill(
                                text = profileGlyphDisplay(option.glyph),
                                selected = selected,
                                selectable = true,
                                onClick = {
                                    onProfileGlyphChange(option.glyph)
                                    glyphPickerOpen = false
                                },
                                modifier = Modifier.semantics {
                                    contentDescription = profileGlyphDescription(option.glyph, selected)
                                },
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { glyphPickerOpen = false }) { Text(text = "Done") }
                },
            )
        }

        if (uiState.accounts.isNotEmpty()) {
            KharchaSectionHeader(title = "Accounts", count = uiState.accounts.size)
            KharchaCard {
                uiState.accounts.forEachIndexed { index, account ->
                    if (index > 0) HorizontalDivider(color = extra.hairline)
                    AccountRow(account = account)
                }
            }
        }

        KharchaSectionHeader(title = "Status")
        KharchaCard {
            ProfileLine(
                label = "Transactions",
                value = formatIndianCount(uiState.transactionCount),
                tnum = true,
            )
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ProfileBentoTile(
                    label = "Accounts",
                    icon = ProfileIconWallet,
                    onClick = onOpenAccounts,
                    modifier = Modifier.weight(1f),
                )
                ProfileBentoTile(
                    label = "Smart rules",
                    icon = ProfileIconSliders,
                    onClick = onOpenRules,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ProfileBentoTile(
                    label = "Categories",
                    icon = ProfileIconGrid,
                    onClick = onOpenCategories,
                    modifier = Modifier.weight(1f),
                )
                ProfileBentoTile(
                    label = "Import statement",
                    icon = ProfileIconUpload,
                    onClick = onOpenImportStatement,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        KharchaSectionHeader(title = "Money")
        KharchaCard {
            ProfileActionRow(
                label = "Review inbox (${uiState.needsReviewCount})",
                onClick = onOpenReview,
                leadingIcon = ProfileIconInbox,
            )
            HorizontalDivider(color = extra.hairline)
            ProfileActionRow(
                label = "Plan",
                onClick = onOpenPlan,
                leadingIcon = ProfileIconPlan,
            )
            HorizontalDivider(color = extra.hairline)
            ProfileActionRow(
                label = "Spending calendar",
                onClick = onOpenCalendar,
                leadingIcon = ProfileIconCalendar,
            )
            HorizontalDivider(color = extra.hairline)
            ProfileActionRow(
                label = "Achievements",
                onClick = onOpenAchievements,
                leadingIcon = ProfileIconAward,
            )
            HorizontalDivider(color = extra.hairline)
            ProfileActionRow(
                label = "Reviews",
                onClick = onOpenReviews,
                leadingIcon = ProfileIconReview,
            )
            HorizontalDivider(color = extra.hairline)
            ProfileActionRow(
                label = "Share card",
                onClick = onOpenShareCard,
                leadingIcon = ProfileIconShare,
            )
            HorizontalDivider(color = extra.hairline)
            ProfileActionRow(
                label = "Exchange rates",
                subtitle = "Manual rates for multi-currency totals",
                onClick = { exchangeRatesOpen = true },
                leadingIcon = ProfileIconSwap,
            )
            HorizontalDivider(color = extra.hairline)
            ProfileActionRow(
                label = "Reimbursements",
                subtitle = "Who owes you, and what you owe",
                onClick = { reimbursementsOpen = true },
                leadingIcon = ProfileIconReceipt,
            )
            HorizontalDivider(color = extra.hairline)
            ProfileActionRow(
                label = "Loans & EMIs",
                subtitle = "EMI schedule, balance and payments",
                onClick = { loansOpen = true },
                leadingIcon = ProfileIconClock,
            )
        }

        KharchaSectionHeader(title = "Data")
        KharchaCard {
            ProfileActionRow(
                label = "Learned categories",
                onClick = onOpenLearnedCategories,
                leadingIcon = ProfileIconTag,
            )
            HorizontalDivider(color = extra.hairline)
            ProfileActionRow(
                label = "Net worth",
                onClick = onOpenNetWorth,
                leadingIcon = ProfileIconTrend,
            )
            HorizontalDivider(color = extra.hairline)
            ProfileActionRow(
                label = "Encrypted backup",
                onClick = onOpenBackup,
                leadingIcon = ProfileIconShield,
            )
        }

        KharchaSectionHeader(title = "Capture")
        KharchaCard {
            ProfileActionRow(
                label = "Unrecognized messages",
                onClick = onOpenUnrecognized,
                leadingIcon = ProfileIconMessage,
            )
            HorizontalDivider(color = extra.hairline)
            ProfileActionRow(
                label = "Capture status",
                onClick = onOpenCaptureStatus,
                leadingIcon = ProfileIconShield,
            )
            HorizontalDivider(color = extra.hairline)
            ProfileActionRow(
                label = "SMS check-up",
                onClick = onOpenSmsCheckup,
                leadingIcon = ProfileIconPulse,
            )
        }

        KharchaSectionHeader(title = "Appearance")
        KharchaCard(modifier = Modifier.bringIntoViewRequester(appearanceRequester)) {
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
            if (dynamicColorAvailable(Build.VERSION.SDK_INT)) {
                HorizontalDivider(color = extra.hairline)
                Row(
                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = "Dynamic color", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Matches your wallpaper. Overrides accent and AMOLED black.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = resolveDynamicColor(uiState.dynamicColor, Build.VERSION.SDK_INT),
                        onCheckedChange = onDynamicColorChange,
                        modifier = Modifier.sizeIn(minHeight = 48.dp, minWidth = 48.dp)
                            .semantics { contentDescription = "Dynamic color" },
                    )
                }
            }
            HorizontalDivider(color = extra.hairline)
            Row(
                modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "AMOLED black", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = if (uiState.darkResolved) {
                            "True black surfaces in dark theme."
                        } else {
                            "Available in dark theme."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = resolveAmoled(uiState.darkResolved, uiState.amoled),
                    onCheckedChange = onAmoledChange,
                    enabled = uiState.darkResolved,
                    modifier = Modifier.sizeIn(minHeight = 48.dp, minWidth = 48.dp)
                        .semantics { contentDescription = "AMOLED black" },
                )
            }
            HorizontalDivider(color = extra.hairline)
            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Text(text = "Accent", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Tints actions and progress across the app.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ACCENT_OPTIONS.forEach { option ->
                        val selected = uiState.accent == option
                        KharchaPill(
                            text = option.label,
                            selected = selected,
                            selectable = true,
                            onClick = { onAccentChange(option) },
                            modifier = Modifier.semantics {
                                contentDescription = accentDescription(option, selected)
                            },
                        )
                    }
                }
            }
            HorizontalDivider(color = extra.hairline)
            Row(
                modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Hide amounts", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Masks money figures across screens.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = uiState.stealth,
                    onCheckedChange = onStealthChange,
                    modifier = Modifier.sizeIn(minHeight = 48.dp, minWidth = 48.dp)
                        .semantics { contentDescription = "Hide amounts" },
                )
            }
            HorizontalDivider(color = extra.hairline)
            Row(
                modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Shake to hide", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Shake the phone to toggle privacy mode with a light haptic tick.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = uiState.shakeToHide,
                    onCheckedChange = onShakeToHideChange,
                    modifier = Modifier.sizeIn(minHeight = 48.dp, minWidth = 48.dp)
                        .semantics { contentDescription = "Shake to hide" },
                )
            }
            HorizontalDivider(color = extra.hairline)
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(text = "Number format", style = MaterialTheme.typography.titleMedium)
                val sampleIn = Money.formatPaiseWithGrouping(12_345_678L, NumberGrouping.IN)
                val sampleIntl = Money.formatPaiseWithGrouping(12_345_678L, NumberGrouping.INTL)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    KharchaPill(
                        text = "Indian ($sampleIn)",
                        selected = uiState.numberFormat != "intl",
                        selectable = true,
                        onClick = { onNumberFormatChange("in") },
                    )
                    KharchaPill(
                        text = "Intl ($sampleIntl)",
                        selected = uiState.numberFormat == "intl",
                        selectable = true,
                        onClick = { onNumberFormatChange("intl") },
                    )
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                HorizontalDivider(color = extra.hairline)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .sizeIn(minHeight = 48.dp)
                        .clickable {
                            runCatching {
                                val intent = Intent(Settings.ACTION_APP_LOCALE_SETTINGS).apply {
                                    data = Uri.fromParts("package", context.packageName, null)
                                }
                                context.startActivity(intent)
                            }
                        }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = "App language", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Opens Android per-app language settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = "Change",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            HorizontalDivider(color = extra.hairline)
            Row(
                modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "App lock", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = if (deviceSecure) {
                            "Locks Kharcha with your device PIN, pattern, or password."
                        } else {
                            "Add a device PIN, pattern, or password to use app lock."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = uiState.appLockEnabled,
                    onCheckedChange = onAppLockChange,
                    enabled = deviceSecure,
                    modifier = Modifier.sizeIn(minHeight = 48.dp, minWidth = 48.dp)
                        .semantics { contentDescription = "App lock" },
                )
            }
            if (uiState.appLockEnabled) {
                HorizontalDivider(color = extra.hairline)
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Text(
                        text = "App lock timeout",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    val selectedIndex = nearestLockPresetIndex(uiState.appLockTimeoutMs)
                    LOCK_TIMEOUT_PRESETS.forEachIndexed { index, preset ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = index == selectedIndex,
                                    role = Role.RadioButton,
                                    onClick = { onAppLockTimeoutChange(preset.ms) },
                                )
                                .sizeIn(minHeight = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = index == selectedIndex,
                                onClick = null,
                                modifier = Modifier.padding(end = 8.dp),
                            )
                            Text(text = preset.label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }

        KharchaSectionHeader(title = "Corrections")
        val counters = uiState.counters?.takeIf { it.approveAsIs > 0 || it.fixFields > 0 || it.editNeverReviewed > 0 }
        if (counters == null) {
            KharchaCard {
                Text(
                    // Honest placeholder only on the no-store path; app path wires SettingsStore.
                    text = "Correction counters aren't available yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            KharchaCard {
                if (counters.approveAsIs > 0) ProfileLine(label = "Approved as-is", value = "${counters.approveAsIs}", tnum = true)
                if (counters.fixFields > 0) ProfileLine(label = "Fixed fields", value = "${counters.fixFields}", tnum = true)
                if (counters.editNeverReviewed > 0) ProfileLine(label = "Edited, never reviewed", value = "${counters.editNeverReviewed}", tnum = true)
                val fixRate = correctionFixRate(counters)
                val rate = fixRate.rate
                if (fixRate.reviewedEvents >= 5 && rate != null) {
                    KharchaProgressBar(fraction = rate.toFloat(), modifier = Modifier.padding(top = 8.dp))
                    Text(
                        // JS Math.round is half-up; Kotlin roundToInt is ties-to-even.
                        text = "${kotlin.math.floor(rate * 100 + 0.5).toInt()}% of reviewed transactions were fixed.",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }

        KharchaSectionHeader(title = "About")
        KharchaCard(modifier = Modifier.bringIntoViewRequester(aboutRequester)) {
            Column(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                Text(text = "Kharcha", style = MaterialTheme.typography.titleLarge)
                Text(
                    text = versionLabel,
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Private, on-device expense tracking for SMS and notifications.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            HorizontalDivider(color = extra.hairline)
            ProfileActionRow(
                label = "Copy diagnostics",
                subtitle = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                onClick = {
                    clipboard?.setPrimaryClip(
                        ClipData.newPlainText("Kharcha diagnostics", buildDiagnostics()),
                    )
                    diagnosticsCopied = true
                },
            )
            if (diagnosticsCopied) {
                Text(
                    text = "Copied",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            HorizontalDivider(color = extra.hairline)
            ProfileLine(label = "Built by", value = "Akash Priyadarshi")
            HorizontalDivider(color = extra.hairline)
            ProfileActionRow(
                label = "Report an issue",
                isExternal = true,
                onClick = {
                    openExternal { SupportLinks.buildIssueUrl(versionLabel, buildDiagnostics()) }
                },
            )
            HorizontalDivider(color = extra.hairline)
            ProfileActionRow(
                label = "Email the developer",
                isExternal = true,
                onClick = {
                    openExternal { SupportLinks.buildMailto(versionLabel, buildDiagnostics()) }
                },
            )
            HorizontalDivider(color = extra.hairline)
            ProfileActionRow(
                label = "Support this project",
                isExternal = true,
                onClick = {
                    openExternal { SupportLinks.SUPPORT_PROJECT_URL }
                },
            )
            HorizontalDivider(color = extra.hairline)
            ProfileActionRow(
                label = "Website",
                isExternal = true,
                onClick = {
                    openExternal { SupportLinks.WEBSITE_URL }
                },
            )
            HorizontalDivider(color = extra.hairline)
            ProfileActionRow(
                label = "Source code",
                isExternal = true,
                onClick = {
                    openExternal { SupportLinks.REPO_URL }
                },
            )
        }

        if (uiState.error != null) {
            Text(
                text = uiState.error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
            )
        }

        Text(
            text = "Kharcha · v${BuildConfig.VERSION_NAME}",
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 8.dp),
        )
    }
}

@Composable
private fun ProfileBentoTile(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extra = LocalKharchaExtraColors.current
    val interaction = remember { MutableInteractionSource() }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, extra.hairline),
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .pressScale(interactionSource = interaction)
            .sizeIn(minHeight = 56.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp).clearAndSetSemantics { },
            )
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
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
private fun ProfileActionRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leadingIcon: ImageVector? = null,
    isExternal: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .pressScale(interactionSource = interaction)
            .sizeIn(minHeight = 48.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp).clearAndSetSemantics { },
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (isExternal) {
            Icon(
                imageVector = ProfileExternalIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp).clearAndSetSemantics { },
            )
        } else {
            Text(
                text = "›",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clearAndSetSemantics { },
            )
        }
    }
}

@Composable
private fun ProfileSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        placeholder = { Text(text = "Search settings") },
        trailingIcon = {
            if (query.isNotEmpty()) {
                TextButton(onClick = { onQueryChange("") }) {
                    Text(text = "Clear")
                }
            }
        },
    )
}

/**
 * Flat ranked hit list. Section captions ride along as row subtitles so the
 * result order stays exactly the order [profileSearchResults] returned.
 */
@Composable
private fun ProfileSearchResults(
    results: List<SettingsEntry>,
    onEntryClick: (SettingsEntry) -> Unit,
) {
    if (results.isEmpty()) {
        KharchaEmptyState(
            title = "No settings found",
            subtitle = "Try a shorter word, like \"backup\" or \"lock\".",
        )
        return
    }
    val extra = LocalKharchaExtraColors.current
    KharchaSectionHeader(title = "Results", count = results.size)
    KharchaCard {
        results.forEachIndexed { index, entry ->
            if (index > 0) HorizontalDivider(color = extra.hairline)
            ProfileActionRow(
                label = entry.title,
                subtitle = entry.section,
                onClick = { onEntryClick(entry) },
            )
        }
    }
}

private fun formatIndianCount(count: Int): String {
    val digits = kotlin.math.abs(count.toLong()).toString()
    val sign = if (count < 0) "-" else ""
    if (digits.length <= 3) return "$sign$digits"
    val tail = digits.takeLast(3)
    val head = digits.dropLast(3).reversed().chunked(2).joinToString(",").reversed()
    return "$sign$head,$tail"
}

@Composable
private fun ProfileLine(
    label: String,
    value: String,
    tnum: Boolean = false,
    modifier: Modifier = Modifier,
    valueColor: Color = Color.Unspecified,
) {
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
            color = valueColor,
        )
    }
}

private fun profileIcon(name: String, block: PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.75f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        )
    }.build()

private val ProfileIconInbox: ImageVector by lazy {
    profileIcon("ProfileInbox") {
        moveTo(4f, 6f); lineTo(20f, 6f); lineTo(20f, 18f); lineTo(4f, 18f); close()
        moveTo(4f, 13f); lineTo(9f, 13f); lineTo(10.5f, 15f); lineTo(13.5f, 15f); lineTo(15f, 13f); lineTo(20f, 13f)
    }
}

private val ProfileIconPlan: ImageVector by lazy {
    profileIcon("ProfilePlan") {
        moveTo(4f, 19f); lineTo(4f, 5f)
        moveTo(4f, 19f); lineTo(20f, 19f)
        moveTo(8f, 15f); lineTo(11f, 11f); lineTo(14.5f, 13.5f); lineTo(19f, 8f)
    }
}

private val ProfileIconCalendar: ImageVector by lazy {
    profileIcon("ProfileCalendar") {
        moveTo(4f, 6f); lineTo(20f, 6f); lineTo(20f, 20f); lineTo(4f, 20f); close()
        moveTo(4f, 10f); lineTo(20f, 10f)
        moveTo(8f, 3.5f); lineTo(8f, 7f)
        moveTo(16f, 3.5f); lineTo(16f, 7f)
    }
}

private val ProfileIconAward: ImageVector by lazy {
    profileIcon("ProfileAward") {
        moveTo(12f, 4f); lineTo(14.5f, 9f); lineTo(20f, 9.75f); lineTo(16f, 13.6f)
        lineTo(17f, 19f); lineTo(12f, 16.4f); lineTo(7f, 19f); lineTo(8f, 13.6f)
        lineTo(4f, 9.75f); lineTo(9.5f, 9f); close()
    }
}

private val ProfileIconReview: ImageVector by lazy {
    profileIcon("ProfileReview") {
        moveTo(5f, 5f); lineTo(19f, 5f); lineTo(19f, 19f); lineTo(5f, 19f); close()
        moveTo(8.5f, 10f); lineTo(15.5f, 10f)
        moveTo(8.5f, 14f); lineTo(13f, 14f)
    }
}

private val ProfileIconShare: ImageVector by lazy {
    profileIcon("ProfileShare") {
        moveTo(12f, 15f); lineTo(12f, 4f)
        moveTo(8f, 8f); lineTo(12f, 4f); lineTo(16f, 8f)
        moveTo(5f, 14f); lineTo(5f, 19f); lineTo(19f, 19f); lineTo(19f, 14f)
    }
}

private val ProfileIconSwap: ImageVector by lazy {
    profileIcon("ProfileSwap") {
        moveTo(5f, 9f); lineTo(19f, 9f); moveTo(15.5f, 5.5f); lineTo(19f, 9f); lineTo(15.5f, 12.5f)
        moveTo(19f, 15f); lineTo(5f, 15f); moveTo(8.5f, 11.5f); lineTo(5f, 15f); lineTo(8.5f, 18.5f)
    }
}

private val ProfileIconReceipt: ImageVector by lazy {
    profileIcon("ProfileReceipt") {
        moveTo(6f, 4f); lineTo(18f, 4f); lineTo(18f, 20f); lineTo(15f, 18f)
        lineTo(12f, 20f); lineTo(9f, 18f); lineTo(6f, 20f); close()
        moveTo(9f, 9f); lineTo(15f, 9f)
        moveTo(9f, 13f); lineTo(13f, 13f)
    }
}

private val ProfileIconClock: ImageVector by lazy {
    profileIcon("ProfileClock") {
        moveTo(12f, 4f)
        arcTo(8f, 8f, 0f, isMoreThanHalf = true, isPositiveArc = true, 11.99f, 4f)
        moveTo(12f, 8f); lineTo(12f, 12f); lineTo(15f, 14f)
    }
}

private val ProfileIconGrid: ImageVector by lazy {
    profileIcon("ProfileGrid") {
        moveTo(4f, 4f); lineTo(10f, 4f); lineTo(10f, 10f); lineTo(4f, 10f); close()
        moveTo(14f, 4f); lineTo(20f, 4f); lineTo(20f, 10f); lineTo(14f, 10f); close()
        moveTo(4f, 14f); lineTo(10f, 14f); lineTo(10f, 20f); lineTo(4f, 20f); close()
        moveTo(14f, 14f); lineTo(20f, 14f); lineTo(20f, 20f); lineTo(14f, 20f); close()
    }
}

private val ProfileIconTag: ImageVector by lazy {
    profileIcon("ProfileTag") {
        moveTo(4f, 12f); lineTo(12f, 4f); lineTo(20f, 4f); lineTo(20f, 12f)
        lineTo(12f, 20f); close()
        moveTo(15.5f, 8.5f); lineTo(15.51f, 8.5f)
    }
}

private val ProfileIconWallet: ImageVector by lazy {
    profileIcon("ProfileWallet") {
        moveTo(4f, 7f); lineTo(20f, 7f); lineTo(20f, 19f); lineTo(4f, 19f); close()
        moveTo(4f, 11f); lineTo(20f, 11f)
        moveTo(15f, 15f); lineTo(17f, 15f)
    }
}

private val ProfileIconTrend: ImageVector by lazy {
    profileIcon("ProfileTrend") {
        moveTo(4f, 17f); lineTo(9.5f, 11.5f); lineTo(13.5f, 15f); lineTo(20f, 7.5f)
        moveTo(15.5f, 7.5f); lineTo(20f, 7.5f); lineTo(20f, 12f)
    }
}

private val ProfileIconUpload: ImageVector by lazy {
    profileIcon("ProfileUpload") {
        moveTo(12f, 4f); lineTo(12f, 15f)
        moveTo(8f, 11f); lineTo(12f, 15f); lineTo(16f, 11f)
        moveTo(5f, 19f); lineTo(19f, 19f)
    }
}

private val ProfileIconShield: ImageVector by lazy {
    profileIcon("ProfileShield") {
        moveTo(12f, 3.5f); lineTo(19f, 6.5f); lineTo(19f, 12f)
        curveTo(19f, 16f, 15.8f, 19f, 12f, 20.5f)
        curveTo(8.2f, 19f, 5f, 16f, 5f, 12f)
        lineTo(5f, 6.5f); close()
        moveTo(9f, 12f); lineTo(11f, 14f); lineTo(15f, 10f)
    }
}

private val ProfileIconMessage: ImageVector by lazy {
    profileIcon("ProfileMessage") {
        moveTo(4f, 5f); lineTo(20f, 5f); lineTo(20f, 15f); lineTo(9f, 15f)
        lineTo(5f, 19f); lineTo(5f, 15f); lineTo(4f, 15f); close()
        moveTo(8f, 9f); lineTo(16f, 9f)
        moveTo(8f, 12f); lineTo(13f, 12f)
    }
}

private val ProfileIconPulse: ImageVector by lazy {
    profileIcon("ProfilePulse") {
        moveTo(3f, 12f); lineTo(7.5f, 12f); lineTo(10f, 6f); lineTo(14f, 18f)
        lineTo(16.5f, 12f); lineTo(21f, 12f)
    }
}

private val ProfileIconSliders: ImageVector by lazy {
    profileIcon("ProfileSliders") {
        moveTo(4f, 7f); lineTo(20f, 7f)
        moveTo(7f, 12f); lineTo(17f, 12f)
        moveTo(10f, 17f); lineTo(14f, 17f)
    }
}

private val ProfileExternalIcon: ImageVector by lazy {
    profileIcon("ProfileExternal") {
        moveTo(7f, 17f); lineTo(17f, 7f)
        moveTo(9f, 7f); lineTo(17f, 7f); lineTo(17f, 15f)
    }
}

private val ProfileBackIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "ProfileBackArrow",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(19f, 12f)
            horizontalLineTo(5f)
            moveTo(11f, 6f)
            lineTo(5f, 12f)
            lineTo(11f, 18f)
        }
    }.build()
}

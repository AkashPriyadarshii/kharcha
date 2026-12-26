package io.kharcha.nativeapp.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.engine.CaptureHealth
import io.kharcha.engine.KharchaCapturePipeline
import io.kharcha.engine.ScanRecord
import io.kharcha.engine.SmsInboxScanner
import io.kharcha.engine.SmsScanResult
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaEmptyState
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import io.kharcha.nativeapp.ui.design.KharchaSkeleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * SMS check-up route (JS `app/settings-sms-checkup.tsx`): latest scan card,
 * recent scan history, capture health and the unused-app-restrictions
 * guidance. Every value comes from read-only engine helpers.
 *
 * The JS screen can start/cancel an inbox scan through the store's
 * `drainSms`; the native app has no SMS inbox reader seam yet, so this port
 * shows the honest unavailable state instead of a dead button (see the
 * "Scan again" card below).
 */

const val SMS_CHECKUP_HISTORY_LIMIT = 5

/** Seam for the check-up route so the screen can be driven by a fake in tests/previews. */
interface SmsCheckupSource {
    fun captureHealth(): CaptureHealth
    fun latestScanRecord(): ScanRecord?
    fun scanHistory(limit: Int): List<ScanRecord>
    fun unusedAppRestrictionsStatus(): Int
}

/** Real source: read-only engine helpers over the capture service + scan records. */
class EngineSmsCheckupSource(private val context: Context) : SmsCheckupSource {
    override fun captureHealth(): CaptureHealth = KharchaCapturePipeline.captureHealth(context)
    override fun latestScanRecord(): ScanRecord? = KharchaCapturePipeline.latestScanRecord(context)
    override fun scanHistory(limit: Int): List<ScanRecord> =
        KharchaCapturePipeline.scanHistory(context, limit)

    override fun unusedAppRestrictionsStatus(): Int =
        KharchaCapturePipeline.unusedAppRestrictionsStatus(context)
}

data class SmsCheckupUiState(
    val isLoading: Boolean = true,
    val latest: ScanRecord? = null,
    val history: List<ScanRecord> = emptyList(),
    val health: CaptureHealth? = null,
    val unusedRestrictionsStatus: Int = UNUSED_RESTRICTIONS_UNAVAILABLE,
    val nowMs: Long = 0L,
    val error: String? = null,
)

private data class SmsCheckupSnapshot(
    val latest: ScanRecord?,
    val history: List<ScanRecord>,
    val health: CaptureHealth,
    val unusedRestrictionsStatus: Int,
)

class SmsCheckupViewModel(
    private val source: SmsCheckupSource,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _uiState = MutableStateFlow(SmsCheckupUiState())
    val uiState: StateFlow<SmsCheckupUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null

    init {
        refresh()
    }

    /** Coalesces overlapping refreshes (initial load + resume + retry). */
    fun refresh() {
        if (loadJob?.isActive == true) return
        loadJob = viewModelScope.launch {
            try {
                val snapshot = withContext(ioDispatcher) {
                    SmsCheckupSnapshot(
                        latest = source.latestScanRecord(),
                        history = source.scanHistory(SMS_CHECKUP_HISTORY_LIMIT),
                        health = source.captureHealth(),
                        unusedRestrictionsStatus = source.unusedAppRestrictionsStatus(),
                    )
                }
                _uiState.value = SmsCheckupUiState(
                    isLoading = false,
                    latest = snapshot.latest,
                    history = snapshot.history,
                    health = snapshot.health,
                    unusedRestrictionsStatus = snapshot.unusedRestrictionsStatus,
                    nowMs = System.currentTimeMillis(),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = e.message ?: "Could not load scan records.",
                    )
                }
            }
        }
    }
}

fun smsCheckupViewModelFactory(source: SmsCheckupSource): ViewModelProvider.Factory =
    kharchaViewModelFactory { SmsCheckupViewModel(source) }

@Composable
fun SettingsSmsCheckupRoute(
    source: SmsCheckupSource,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val viewModel: SmsCheckupViewModel = viewModel(
        factory = smsCheckupViewModelFactory(source),
    )
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // JS reloads on focus; a native route resumes on return from another
    // screen or from Android settings, so resume is the equivalent hook.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    SettingsSmsCheckupScreen(
        uiState = uiState,
        onBack = onBack,
        onRetry = viewModel::refresh,
        modifier = modifier,
    )
}

@Composable
fun SettingsSmsCheckupScreen(
    uiState: SmsCheckupUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = {},
) {
    val context = LocalContext.current
    val fallbackNowMs = remember { System.currentTimeMillis() }
    val nowMs = if (uiState.nowMs > 0L) uiState.nowMs else fallbackNowMs

    Column(modifier = modifier.fillMaxSize()) {
        TextButton(
            onClick = onBack,
            modifier = Modifier.padding(horizontal = 8.dp).sizeIn(minHeight = 48.dp),
        ) {
            Text(text = "Back")
        }
        Text(
            text = "SMS check-up",
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(horizontal = 16.dp),
        )

        if (uiState.isLoading) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                KharchaCard {
                    KharchaSectionHeader(title = "Latest scan")
                    KharchaSkeleton(height = 24.dp)
                    Spacer(Modifier.sizeIn(minHeight = 8.dp))
                    KharchaSkeleton(height = 16.dp)
                }
                Text(
                    text = "Loading scan records…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                uiState.error?.let { message ->
                    LoadErrorCard(
                        title = "Couldn't load scan records",
                        message = message,
                        onRetry = onRetry,
                    )
                }

                val latest = uiState.latest
                if (uiState.error == null && latest == null) {
                    KharchaEmptyState(
                        title = "No scan recorded yet",
                        subtitle = "Scan your SMS inbox to see the first result here.",
                    )
                } else if (latest != null) {
                    LatestScanCard(record = latest, nowMs = nowMs)
                }

                val scope = rememberCoroutineScope()
                var scanning by remember { mutableStateOf(false) }
                var scanProgress by remember { mutableStateOf<Pair<Long, Long>?>(null) }
                var scanNotice by remember { mutableStateOf<String?>(null) }

                fun startBackfillScan() {
                    if (scanning) return
                    scanning = true
                    scanNotice = null
                    scanProgress = 0L to 0L
                    val sinceMs = System.currentTimeMillis() - 30L * 24L * 60L * 60L * 1000L
                    scope.launch {
                        val result: SmsScanResult = try {
                            withContext(Dispatchers.IO) {
                                SmsInboxScanner.scanInbox(
                                    context = context.applicationContext,
                                    sinceMs = sinceMs,
                                    onProgress = { examined, saved ->
                                        scanProgress = examined to saved
                                    },
                                )
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            scanNotice = e.message?.takeIf { it.isNotBlank() } ?: "SMS scan failed."
                            scanning = false
                            scanProgress = null
                            return@launch
                        }
                        scanning = false
                        scanProgress = null
                        scanNotice = when {
                            result.cancelled -> "Scan cancelled (${result.examined} examined, ${result.saved} saved)."
                            result.ran -> "Done: ${result.examined} SMS examined, ${result.saved} transactions saved."
                            else -> "Scan could not finish (${result.examined} examined, ${result.failed} failed)."
                        }
                        onRetry()
                    }
                }

                val smsPermLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions(),
                ) { grants ->
                    if (grants[Manifest.permission.READ_SMS] == true) {
                        startBackfillScan()
                    } else {
                        scanNotice = "Read SMS permission is required to scan past messages."
                    }
                }

                KharchaCard {
                    Text(text = "Scan past SMS (30 days)", style = MaterialTheme.typography.titleMedium)
                    val progress = scanProgress
                    if (scanning && progress != null) {
                        Text(
                            text = "Scanning… ${progress.first} examined, ${progress.second} saved",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = { SmsInboxScanner.requestCancel() },
                            modifier = Modifier.sizeIn(minHeight = 48.dp),
                        ) {
                            Text(text = "Cancel scan")
                        }
                    } else {
                        val scanRunningFresh = runningFresh(uiState.latest, nowMs)
                        if (scanRunningFresh) {
                            Text(
                                text = "A scan is already running. Wait for it to finish before starting another.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Text(
                                text = "Reads your device SMS inbox locally for the last 30 days and logs " +
                                    "bank/UPI alerts into Kharcha. Nothing leaves your phone.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Button(
                            enabled = !scanRunningFresh,
                            onClick = {
                                val granted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.READ_SMS,
                                ) == PackageManager.PERMISSION_GRANTED
                                if (granted) {
                                    startBackfillScan()
                                } else {
                                    smsPermLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.READ_SMS,
                                            Manifest.permission.RECEIVE_SMS,
                                        ),
                                    )
                                }
                            },
                            modifier = Modifier.sizeIn(minHeight = 48.dp),
                        ) {
                            Text(text = if (scanRunningFresh) "Scan in progress…" else "Scan SMS inbox")
                        }
                    }
                    scanNotice?.let { notice ->
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                if (uiState.history.isNotEmpty()) {
                    KharchaSectionHeader(title = "Recent scans", count = uiState.history.size)
                    uiState.history.forEach { record ->
                        KharchaCard {
                            HistoryRow(record = record, nowMs = nowMs)
                        }
                    }
                }

                KharchaSectionHeader(title = "Capture health")
                HealthRowItem(row = listenerHealthRow(uiState.health)) {
                    val listener = uiState.health
                    if (listener != null && !listener.listenerRunning) {
                        Text(
                            text = "Enable notification access in Android Settings so new alerts " +
                                "are captured as they arrive.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = { CaptureSystemSettings.openNotificationListener(context) },
                            modifier = Modifier.sizeIn(minHeight = 48.dp),
                        ) {
                            Text(text = "Open notification access settings")
                        }
                    }
                }
                HealthRowItem(row = batteryHealthRow(uiState.health)) {
                    val health = uiState.health
                    if (health != null && !health.batteryExempt) {
                        Text(
                            text = "Allow unrestricted battery use in Android Settings so " +
                                "capture is not delayed in the background.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = { CaptureSystemSettings.openBatteryOptimization(context) },
                            modifier = Modifier.sizeIn(minHeight = 48.dp),
                        ) {
                            Text(text = "Open battery settings")
                        }
                    }
                }
                HealthRowItem(row = hibernationHealthRow(uiState.unusedRestrictionsStatus)) {
                    if (hibernationApplies(uiState.unusedRestrictionsStatus)) {
                        Text(
                            text = "Android can hibernate unused apps and remove permissions. " +
                                "Turn that off for Kharcha in Settings so capture keeps working.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = { CaptureSystemSettings.openUnusedAppRestrictions(context) },
                            modifier = Modifier.sizeIn(minHeight = 48.dp),
                        ) {
                            Text(text = "Open unused app settings")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LatestScanCard(record: ScanRecord, nowMs: Long) {
    val tone = scanStatusTone(record.status)
    val toneColor = scanToneColor(tone)
    val counts = scanCounts(record)
    KharchaCard {
        KharchaSectionHeader(title = "Latest scan")
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatusDot(color = toneColor)
            Text(
                text = statusLine(record, nowMs),
                style = MaterialTheme.typography.titleMedium,
                color = toneColor,
            )
        }
        Text(
            text = scanWindowLine(record),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        counts.chunked(3).forEach { row ->
            Row(modifier = Modifier.fillMaxWidth()) {
                row.forEach { count ->
                    Column(modifier = Modifier.weight(1f).padding(vertical = 4.dp)) {
                        Text(
                            text = count.value,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontFeatureSettings = "tnum",
                            ),
                        )
                        Text(
                            text = count.label,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                repeat(3 - row.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
        Text(
            text = "per-scan counts from the capture engine",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun HistoryRow(record: ScanRecord, nowMs: Long) {
    val status = statusWord(record.status)
    val saved = if (record.status != "running") "${record.saved} saved" else "saved count unavailable"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .sizeIn(minHeight = 48.dp)
            .semantics { contentDescription = "${dateTimeLabel(record.startedMs)}, $status, $saved" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = dateTimeLabel(record.startedMs),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = relativeTime(record.endedMs ?: record.startedMs, nowMs),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StatusDot(color = scanToneColor(scanStatusTone(record.status)))
            Text(
                text = status,
                style = MaterialTheme.typography.bodySmall,
                color = scanToneColor(scanStatusTone(record.status)),
            )
        }
        Text(
            text = if (record.status != "running") "${record.saved} saved" else "—",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

package io.kharcha.nativeapp.ui

import android.content.Context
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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
                modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator()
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
                    ExpressiveEmptyState(
                        title = "No scan recorded yet",
                        message = "Scan your SMS inbox to see the first result here.",
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else if (latest != null) {
                    LatestScanCard(record = latest, nowMs = nowMs)
                }

                // Seam gap: no SMS inbox reader/scan action exists in the native
                // app yet, so the JS Scan again / Cancel controls have nothing
                // honest to call. Live SMS capture still works via the receiver.
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(text = "Scan again", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Rescanning the SMS inbox is not available in this build. " +
                                "New SMS are still captured as they arrive, and finished " +
                                "scans appear above.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (uiState.history.isNotEmpty()) {
                    SectionTitle(text = "Recent scans")
                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            uiState.history.forEachIndexed { index, record ->
                                if (index > 0) {
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant,
                                    )
                                }
                                HistoryRow(record = record)
                            }
                        }
                    }
                }

                SectionTitle(text = "Capture health")
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        HealthRowItem(row = listenerHealthRow(uiState.health))
                        HealthRowItem(row = batteryHealthRow(uiState.health))
                        HealthRowItem(row = hibernationHealthRow(uiState.unusedRestrictionsStatus))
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
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                contentDescription = "Latest scan. ${statusLine(record, nowMs)}. " +
                    "${counts.firstOrNull { it.label == "Saved" }?.value ?: "—"} saved."
            },
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "LATEST SCAN",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (record.status == "failed" || record.status == "running") "!" else "✓",
                    style = MaterialTheme.typography.titleMedium,
                    color = toneColor,
                )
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
                                style = MaterialTheme.typography.titleLarge,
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
}

@Composable
private fun HistoryRow(record: ScanRecord) {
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
        Text(
            text = dateTimeLabel(record.startedMs),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = status,
            style = MaterialTheme.typography.bodySmall,
            color = scanToneColor(scanStatusTone(record.status)),
        )
        Text(
            text = if (record.status != "running") "${record.saved} saved" else "—",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

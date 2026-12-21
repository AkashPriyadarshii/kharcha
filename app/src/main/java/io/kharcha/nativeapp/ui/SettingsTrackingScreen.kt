package io.kharcha.nativeapp.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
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
 * Capture status route (JS `app/settings-tracking.tsx`): listener/battery
 * health, newest scan line, the tracked-apps explainer dialog and a link to
 * the SMS check-up.
 *
 * JS `app/settings.tsx` is a one-release redirect shim to `/profile`; the
 * native app has no `/settings` route to shim because Profile is already the
 * settings hub (see `SettingsCaptureState.kt`).
 */

/** Seam for the status route so the screen can be driven by a fake in tests/previews. */
interface CaptureStatusSource {
    fun captureHealth(): CaptureHealth
    fun latestScanRecord(): ScanRecord?
}

/** Real source: read-only engine helpers over the capture service + scan records. */
class EngineCaptureStatusSource(private val context: Context) : CaptureStatusSource {
    override fun captureHealth(): CaptureHealth = KharchaCapturePipeline.captureHealth(context)
    override fun latestScanRecord(): ScanRecord? = KharchaCapturePipeline.latestScanRecord(context)
}

data class CaptureStatusUiState(
    val isLoading: Boolean = true,
    val health: CaptureHealth? = null,
    val latest: ScanRecord? = null,
    val error: String? = null,
)

class CaptureStatusViewModel(
    private val source: CaptureStatusSource,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _uiState = MutableStateFlow(CaptureStatusUiState())
    val uiState: StateFlow<CaptureStatusUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null

    init {
        refresh()
    }

    /**
     * Coalesces overlapping refreshes (initial load + resume + retry), like
     * the JS in-flight guard: a slower stale response can never overwrite a
     * fresher one because only one load runs at a time.
     */
    fun refresh() {
        if (loadJob?.isActive == true) return
        loadJob = viewModelScope.launch {
            try {
                val (health, latest) = withContext(ioDispatcher) {
                    source.captureHealth() to source.latestScanRecord()
                }
                _uiState.value = CaptureStatusUiState(
                    isLoading = false,
                    health = health,
                    latest = latest,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = e.message ?: "Could not load capture status.",
                    )
                }
            }
        }
    }
}

fun captureStatusViewModelFactory(source: CaptureStatusSource): ViewModelProvider.Factory =
    kharchaViewModelFactory { CaptureStatusViewModel(source) }

@Composable
fun SettingsTrackingRoute(
    source: CaptureStatusSource,
    onOpenSmsCheckup: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val viewModel: CaptureStatusViewModel = viewModel(
        factory = captureStatusViewModelFactory(source),
    )
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // Returning from Android settings (notification access, battery) does not
    // re-focus this route, so refresh on every resume instead of showing the
    // pre-trip listener status (JS listens to AppState 'active' for this).
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    val trackedPackages = remember {
        filterTrackedAppPackages(KharchaCapturePipeline.trackedAppPackages())
    }
    SettingsTrackingScreen(
        uiState = uiState,
        trackedPackages = trackedPackages,
        onBack = onBack,
        onRetry = viewModel::refresh,
        onOpenSmsCheckup = onOpenSmsCheckup,
        modifier = modifier,
    )
}

@Composable
fun SettingsTrackingScreen(
    uiState: CaptureStatusUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trackedPackages: List<String> = emptyList(),
    onRetry: () -> Unit = {},
    onOpenSmsCheckup: () -> Unit = {},
) {
    val context = LocalContext.current
    var trackedAppsVisible by rememberSaveable { mutableStateOf(false) }
    // Stable per data snapshot: relative labels don't need a live ticker.
    val nowMs = remember(uiState.latest) { System.currentTimeMillis() }

    Column(modifier = modifier.fillMaxSize()) {
        TextButton(
            onClick = onBack,
            modifier = Modifier.padding(horizontal = 8.dp).sizeIn(minHeight = 48.dp),
        ) {
            Text(text = "Back")
        }
        Text(
            text = "Capture status",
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
                    text = "Loading capture status…",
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
                        title = "Couldn't load capture status",
                        message = message,
                        onRetry = onRetry,
                    )
                }

                SectionTitle(text = "Capture health")
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        HealthRowItem(row = listenerHealthRow(uiState.health))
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
                        HealthRowItem(row = batteryHealthRow(uiState.health))
                        val battery = uiState.health
                        if (battery != null && !battery.batteryExempt) {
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

                SectionTitle(text = "Last scan")
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = lastScanLine(uiState.latest, nowMs),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(16.dp),
                    )
                }

                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { trackedAppsVisible = true }
                            .sizeIn(minHeight = 48.dp)
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "Tracked apps", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "How payment alerts are picked up",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(text = "›", style = MaterialTheme.typography.titleMedium)
                    }
                }

                Button(
                    onClick = onOpenSmsCheckup,
                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                ) {
                    Text(text = "Open SMS check-up")
                }
            }
        }
    }

    if (trackedAppsVisible) {
        TrackedAppsDialog(
            trackedPackages = trackedPackages,
            onClose = { trackedAppsVisible = false },
        )
    }
}

/**
 * Explainer dialog from the JS `TrackedAppsDialog`. The JS dialog is copy-only:
 * there is no add/remove list because tracking follows Android notification
 * access, not a per-app setting. The recognised listener sources are shown
 * read-only below the copy so the ported screen still names what is tracked.
 */
@Composable
private fun TrackedAppsDialog(
    trackedPackages: List<String>,
    onClose: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(text = "Tracked apps", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DialogSectionLabel(text = "How tracking works")
                listOf(
                    "Kharcha can only pick up alerts after you give it Notification access in Android Settings.",
                    "When access is on, Kharcha checks new notifications from payment and banking apps and keeps the ones that look like payments.",
                    "Verification and OTP-type messages are always ignored.",
                    "If a payment app is not recognised, its alerts will not be captured this way.",
                ).forEach { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                DialogSectionLabel(text = "Review your apps")
                listOf(
                    "Open Android Settings.",
                    "Go to Notifications, then Device & app notifications.",
                    "Find Kharcha in the list of apps with notification access and check that it is on.",
                ).forEachIndexed { index, step ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "${index + 1}.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.widthIn(min = 20.dp),
                        )
                        Text(
                            text = step,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text(
                    text = "That list covers which apps may read notifications. Switching " +
                        "another app on or off there does not add or remove it as a tracking " +
                        "source for Kharcha.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                DialogSectionLabel(text = "Note")
                Text(
                    text = "Kharcha doesn't scan your installed apps list. Tracking follows " +
                        "the notification access you grant, not the apps installed on your phone.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (trackedPackages.isNotEmpty()) {
                    DialogSectionLabel(text = "Recognised sources")
                    trackedPackages.forEach { packageName ->
                        Text(
                            text = packageName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onClose, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                Text(text = "Close")
            }
        },
    )
}

@Composable
private fun DialogSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
internal fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
internal fun HealthRowItem(row: HealthRow) {
    val color = healthToneColor(row.tone)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = row.label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(min = 72.dp),
        )
        Text(
            text = if (row.tone == HealthTone.OK) "✓" else "!",
            style = MaterialTheme.typography.titleMedium,
            color = color,
        )
        Text(
            text = row.text,
            style = MaterialTheme.typography.titleMedium,
            color = color,
        )
    }
}

/** Health tone -> Material3 color (shared with the SMS check-up screen). */
@Composable
internal fun healthToneColor(tone: HealthTone): Color = when (tone) {
    HealthTone.OK -> MaterialTheme.colorScheme.primary
    HealthTone.WARN -> LocalKharchaExtraColors.current.warn
    HealthTone.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** Scan status -> Material3 color (shared with the SMS check-up screen). */
@Composable
internal fun scanToneColor(tone: ScanStatusTone): Color = when (tone) {
    ScanStatusTone.OK -> MaterialTheme.colorScheme.primary
    ScanStatusTone.RUNNING -> LocalKharchaExtraColors.current.warn
    ScanStatusTone.FAILED -> MaterialTheme.colorScheme.error
    ScanStatusTone.CANCELLED -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
internal fun LoadErrorCard(title: String, message: String, onRetry: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "$title. $message" },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(text = message, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onRetry, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                Text(text = "Retry")
            }
        }
    }
}

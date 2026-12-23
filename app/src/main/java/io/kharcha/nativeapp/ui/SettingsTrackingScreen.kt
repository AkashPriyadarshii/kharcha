package io.kharcha.nativeapp.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaCard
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
    // Injected for deterministic tests; production reads the real clock per snapshot.
    nowMs: Long = System.currentTimeMillis(),
) {
    val context = LocalContext.current
    var trackedAppsVisible by rememberSaveable { mutableStateOf(false) }
    // Stable per data snapshot: relative labels don't need a live ticker.
    val now = remember(uiState.latest, nowMs) { nowMs }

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
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                KharchaCard {
                    KharchaSectionHeader(title = "Capture health")
                    KharchaSkeleton(height = 20.dp)
                    Spacer(Modifier.height(12.dp))
                    KharchaSkeleton(height = 20.dp)
                }
                KharchaCard {
                    KharchaSectionHeader(title = "Last scan")
                    KharchaSkeleton(height = 20.dp)
                }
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
                var smsReadGranted by remember {
                    mutableStateOf(
                        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
                            PackageManager.PERMISSION_GRANTED,
                    )
                }
                var smsReceiveGranted by remember {
                    mutableStateOf(
                        ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) ==
                            PackageManager.PERMISSION_GRANTED,
                    )
                }
                val refreshSmsPerms = {
                    smsReadGranted = ContextCompat.checkSelfPermission(
                        context, Manifest.permission.READ_SMS,
                    ) == PackageManager.PERMISSION_GRANTED
                    smsReceiveGranted = ContextCompat.checkSelfPermission(
                        context, Manifest.permission.RECEIVE_SMS,
                    ) == PackageManager.PERMISSION_GRANTED
                }
                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refreshSmsPerms() }
                val smsPermissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions(),
                ) { refreshSmsPerms() }
                val allSmsGranted = smsReadGranted && smsReceiveGranted
                HealthRowItem(
                    row = HealthRow(
                        label = "SMS permissions",
                        text = if (allSmsGranted) "Allowed" else "Off",
                        tone = if (allSmsGranted) HealthTone.OK else HealthTone.WARN,
                    ),
                ) {
                    if (!allSmsGranted) {
                        Text(
                            text = "Allow Read & Receive SMS so bank alerts are captured on-device.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = {
                                smsPermissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.READ_SMS,
                                        Manifest.permission.RECEIVE_SMS,
                                    ),
                                )
                            },
                            modifier = Modifier.sizeIn(minHeight = 48.dp),
                        ) {
                            Text(text = "Allow SMS access")
                        }
                    }
                }

                KharchaSectionHeader(title = "Last scan")
                KharchaCard {
                    val latest = uiState.latest
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        StatusDot(
                            color = if (latest == null) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                scanToneColor(scanStatusTone(latest.status))
                            },
                        )
                        Text(
                            text = lastScanLine(latest, now),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                KharchaCard(onClick = { trackedAppsVisible = true }) {
                    Row(
                        modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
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
internal fun StatusDot(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(color),
    )
}

@Composable
internal fun HealthRowItem(
    row: HealthRow,
    modifier: Modifier = Modifier,
    action: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val color = healthToneColor(row.tone)
    KharchaCard(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StatusDot(color = color)
            Text(
                text = row.label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = row.text,
                style = MaterialTheme.typography.titleSmall,
                color = color,
            )
        }
        if (action != null) {
            Spacer(Modifier.height(8.dp))
            action()
        }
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
    KharchaCard(
        containerColor = MaterialTheme.colorScheme.errorContainer,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusDot(color = MaterialTheme.colorScheme.error)
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            TextButton(
                onClick = onRetry,
                modifier = Modifier.sizeIn(minHeight = 48.dp),
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
            ) {
                Text(text = "Retry")
            }
        }
    }
}

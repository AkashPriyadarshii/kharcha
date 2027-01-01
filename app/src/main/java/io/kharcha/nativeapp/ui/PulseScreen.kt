package io.kharcha.nativeapp.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.engine.KharchaCapturePipeline
import io.kharcha.engine.SmsInboxScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.kharcha.data.SettingsStore
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.Money
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaMotion
import io.kharcha.nativeapp.ui.design.MoneyText
import io.kharcha.nativeapp.ui.design.composeEasing
import io.kharcha.nativeapp.ui.design.pressScale
import io.kharcha.nativeapp.ui.design.rememberReducedMotion
import io.kharcha.nativeapp.ui.icons.CategoryBadge
import io.kharcha.nativeapp.ui.icons.MerchantAvatar
import io.kharcha.nativeapp.ui.icons.hasBrandLogo
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.sin

/** Single masking boundary for Pulse's inline and hero money text. */
private fun pulseMoney(paise: Long, stealth: Boolean): String =
    if (stealth) "•••••" else Money.formatPaise(paise)

private fun pulseMoneyWhole(paise: Long, stealth: Boolean): String =
    if (stealth) "•••••" else Money.formatPaiseWhole(paise)

private fun splitFormattedMoney(formatted: String): Pair<String, String> {
    val dot = formatted.lastIndexOf('.')
    return if (dot > 0) formatted.substring(0, dot) to formatted.substring(dot) else formatted to ""
}

private fun pulseIcon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

private fun ImageVector.Builder.strokePath(d: PathBuilder.() -> Unit, width: Float = 1.9f) {
    path(
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = d,
    )
}

private val WalletIcon by lazy {
    pulseIcon("PulseWallet") {
        strokePath({
            moveTo(4f, 7.5f); curveTo(4f, 6.4f, 4.9f, 5.5f, 6f, 5.5f); lineTo(18f, 5.5f)
            curveTo(19.1f, 5.5f, 20f, 6.4f, 20f, 7.5f); lineTo(20f, 16.5f)
            curveTo(20f, 17.6f, 19.1f, 18.5f, 18f, 18.5f); lineTo(6f, 18.5f)
            curveTo(4.9f, 18.5f, 4f, 17.6f, 4f, 16.5f); close()
        })
        strokePath({
            moveTo(15f, 10.5f); lineTo(20f, 10.5f); lineTo(20f, 13.5f); lineTo(15f, 13.5f)
            curveTo(14.2f, 13.5f, 13.5f, 12.8f, 13.5f, 12f)
            curveTo(13.5f, 11.2f, 14.2f, 10.5f, 15f, 10.5f); close()
        })
    }
}

private val SearchIcon by lazy {
    pulseIcon("PulseSearch") {
        strokePath({
            moveTo(11f, 18f); arcTo(7f, 7f, 0f, true, false, 11f, 4f)
            arcTo(7f, 7f, 0f, true, false, 11f, 18f); close()
        })
        strokePath({ moveTo(20f, 20f); lineTo(16.2f, 16.2f) })
    }
}

private val MoonIcon by lazy {
    pulseIcon("PulseMoon") {
        strokePath({
            moveTo(19.5f, 14.2f); arcTo(7.5f, 7.5f, 0f, true, true, 9.8f, 4.5f)
            arcTo(5.8f, 5.8f, 0f, false, false, 19.5f, 14.2f); close()
        })
    }
}

private val SunIcon by lazy {
    pulseIcon("PulseSun") {
        strokePath({
            moveTo(12f, 16f); arcTo(4f, 4f, 0f, true, false, 12f, 8f)
            arcTo(4f, 4f, 0f, true, false, 12f, 16f); close()
        })
        strokePath({
            moveTo(12f, 2.5f); lineTo(12f, 5f); moveTo(12f, 19f); lineTo(12f, 21.5f)
            moveTo(2.5f, 12f); lineTo(5f, 12f); moveTo(19f, 12f); lineTo(21.5f, 12f)
            moveTo(5.3f, 5.3f); lineTo(7.1f, 7.1f); moveTo(16.9f, 16.9f); lineTo(18.7f, 18.7f)
            moveTo(18.7f, 5.3f); lineTo(16.9f, 7.1f); moveTo(7.1f, 16.9f); lineTo(5.3f, 18.7f)
        })
    }
}

private val EyeIcon by lazy {
    pulseIcon("PulseEye") {
        strokePath({
            moveTo(2.5f, 12f); curveTo(5.2f, 7.2f, 8.4f, 5.5f, 12f, 5.5f)
            curveTo(15.6f, 5.5f, 18.8f, 7.2f, 21.5f, 12f)
            curveTo(18.8f, 16.8f, 15.6f, 18.5f, 12f, 18.5f)
            curveTo(8.4f, 18.5f, 5.2f, 16.8f, 2.5f, 12f); close()
        })
        strokePath({
            moveTo(12f, 14.5f); arcTo(2.5f, 2.5f, 0f, true, false, 12f, 9.5f)
            arcTo(2.5f, 2.5f, 0f, true, false, 12f, 14.5f); close()
        })
    }
}

private val EyeOffIcon by lazy {
    pulseIcon("PulseEyeOff") {
        strokePath({
            moveTo(3.5f, 3.5f); lineTo(20.5f, 20.5f)
            moveTo(9.9f, 9.9f); arcTo(2.8f, 2.8f, 0f, false, false, 14.1f, 14.1f)
            moveTo(6.3f, 6.7f); curveTo(4.6f, 8f, 3.4f, 9.7f, 2.5f, 12f)
            curveTo(5.2f, 16.8f, 8.4f, 18.5f, 12f, 18.5f); curveTo(13.9f, 18.5f, 15.7f, 18f, 17.3f, 17f)
            moveTo(10.7f, 5.7f); curveTo(11.1f, 5.6f, 11.6f, 5.5f, 12f, 5.5f)
            curveTo(15.6f, 5.5f, 18.8f, 7.2f, 21.5f, 12f); curveTo(20.9f, 13.1f, 20.2f, 14.1f, 19.4f, 15f)
        })
    }
}

private val TrendDownIcon by lazy {
    pulseIcon("PulseTrendDown") {
        strokePath({
            moveTo(3f, 7f); lineTo(9.5f, 13.5f); lineTo(13.5f, 9.5f); lineTo(21f, 17f)
            moveTo(16f, 17f); lineTo(21f, 17f); lineTo(21f, 12f)
        }, 2f)
    }
}

private val TrendUpIcon by lazy {
    pulseIcon("PulseTrendUp") {
        strokePath({
            moveTo(3f, 17f); lineTo(9.5f, 10.5f); lineTo(13.5f, 14.5f); lineTo(21f, 7f)
            moveTo(16f, 7f); lineTo(21f, 7f); lineTo(21f, 12f)
        }, 2f)
    }
}

private val CloseIcon by lazy {
    pulseIcon("PulseClose") {
        strokePath({ moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f) }, 2f)
    }
}

private val AlertIcon by lazy {
    pulseIcon("PulseAlert") {
        strokePath({
            moveTo(12f, 20f); arcTo(8f, 8f, 0f, true, false, 12f, 4f)
            arcTo(8f, 8f, 0f, true, false, 12f, 20f); close()
        })
        strokePath({ moveTo(12f, 8.2f); lineTo(12f, 12.6f); moveTo(12f, 15.8f); lineTo(12f, 16f) }, 2.1f)
    }
}

private val TrayIcon by lazy {
    pulseIcon("PulseUnsorted") {
        strokePath({
            moveTo(4f, 13f); lineTo(6.6f, 6.2f); curveTo(6.9f, 5.5f, 7.6f, 5f, 8.4f, 5f)
            lineTo(15.6f, 5f); curveTo(16.4f, 5f, 17.1f, 5.5f, 17.4f, 6.2f); lineTo(20f, 13f)
            lineTo(20f, 17.5f); curveTo(20f, 18.3f, 19.3f, 19f, 18.5f, 19f); lineTo(5.5f, 19f)
            curveTo(4.7f, 19f, 4f, 18.3f, 4f, 17.5f); close()
        })
        strokePath({
            moveTo(4f, 13f); lineTo(8.5f, 13f); lineTo(10f, 15.2f)
            lineTo(14f, 15.2f); lineTo(15.5f, 13f); lineTo(20f, 13f)
        })
    }
}

private val ReviewsIcon by lazy {
    pulseIcon("PulseReviews") {
        strokePath({
            moveTo(5f, 6f); curveTo(5f, 4.9f, 5.9f, 4f, 7f, 4f); lineTo(17f, 4f)
            curveTo(18.1f, 4f, 19f, 4.9f, 19f, 6f); lineTo(19f, 18f)
            curveTo(19f, 19.1f, 18.1f, 20f, 17f, 20f); lineTo(7f, 20f)
            curveTo(5.9f, 20f, 5f, 19.1f, 5f, 18f); close()
        })
        strokePath({ moveTo(8.5f, 9f); lineTo(15.5f, 9f); moveTo(8.5f, 13f); lineTo(15.5f, 13f); moveTo(8.5f, 16.5f); lineTo(12.5f, 16.5f) })
    }
}

private val CalendarIcon by lazy {
    pulseIcon("PulseCalendar") {
        strokePath({
            moveTo(4f, 7.5f); curveTo(4f, 6.4f, 4.9f, 5.5f, 6f, 5.5f); lineTo(18f, 5.5f)
            curveTo(19.1f, 5.5f, 20f, 6.4f, 20f, 7.5f); lineTo(20f, 18.5f)
            curveTo(20f, 19.6f, 19.1f, 20.5f, 18f, 20.5f); lineTo(6f, 20.5f)
            curveTo(4.9f, 20.5f, 4f, 19.6f, 4f, 18.5f); close()
        })
        strokePath({ moveTo(4f, 10f); lineTo(20f, 10f); moveTo(8.5f, 3.5f); lineTo(8.5f, 7f); moveTo(15.5f, 3.5f); lineTo(15.5f, 7f) })
    }
}

private val PlusIcon by lazy {
    pulseIcon("PulsePlus") {
        strokePath({ moveTo(12f, 5f); lineTo(12f, 19f); moveTo(5f, 12f); lineTo(19f, 12f) }, 2.4f)
    }
}

private val ChevronRightIcon by lazy {
    pulseIcon("PulseChevronRight") {
        strokePath({ moveTo(9.5f, 6.5f); lineTo(15f, 12f); lineTo(9.5f, 17.5f) }, 2f)
    }
}

private val pulseDateFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("en-IN"))

private fun pulseFormatDate(timestampMs: Long): String =
    Instant.ofEpochMilli(timestampMs).atZone(ZoneId.systemDefault()).toLocalDate().format(pulseDateFormatter)

@Composable
fun PulseRoute(
    repository: KharchaRepository,
    settingsStore: SettingsStore?,
    onOpenProfile: () -> Unit,
    onOpenReview: () -> Unit,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
    darkTheme: Boolean = false,
    onOpenLedger: () -> Unit = {},
    onOpenSearch: () -> Unit = onOpenLedger,
    onOpenUnsorted: () -> Unit = {},
    onOpenCalendar: () -> Unit = {},
    onOpenPlan: () -> Unit = {},
    onOpenReviews: () -> Unit = {},
    onOpenAccounts: () -> Unit = {},
    onOpenUnrecognized: () -> Unit = {},
    onEditLimit: () -> Unit = {},
    onScanSms: () -> Unit = {},
    onCancelScan: () -> Unit = {},
    isScanning: Boolean = false,
    scanStatus: String? = null,
    onToggleTheme: () -> Unit = {},
    onToggleStealth: () -> Unit = {},
    onAddClick: () -> Unit = {},
) {
    val viewModel: PulseViewModel = viewModel(factory = pulseViewModelFactory(repository, settingsStore))
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    ReportDrawnWhen { !uiState.isLoading }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showEditLimitDialog by remember { mutableStateOf(false) }
    var limitInput by remember { mutableStateOf("") }
    var isScanning by remember { mutableStateOf(false) }
    var scanBanner by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(isScanning, scanBanner) {
        if (!isScanning && scanBanner != null) {
            delay(4000L)
            scanBanner = null
        }
    }

    val runInlineSmsScan: () -> Unit = {
        val hasReadSms = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_SMS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasReadSms) {
            onScanSms()
        } else if (!isScanning) {
            isScanning = true
            scanBanner = "Scanning SMS inbox…"
            scope.launch {
                val sinceMs = System.currentTimeMillis() - 30L * 24L * 60L * 60L * 1000L
                val outcome = try {
                    withContext(Dispatchers.IO) {
                        SmsInboxScanner.scanInbox(
                            context = context.applicationContext,
                            sinceMs = sinceMs,
                            onProgress = { examined, saved ->
                                scope.launch(Dispatchers.Main.immediate) {
                                    scanBanner = "Scanning… $examined checked · +$saved saved"
                                }
                            },
                        )
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    SmsInboxScanner.requestCancel()
                    throw e
                } catch (_: Exception) {
                    null
                } finally {
                    isScanning = false
                }
                scanBanner = when {
                    outcome == null || !outcome.ran -> "Couldn't scan SMS right now. Try again."
                    outcome.cancelled -> "Scan cancelled (${outcome.examined} checked)"
                    outcome.failed > 0 -> "Scanned ${outcome.examined} · +${outcome.saved} saved, ${outcome.failed} failed"
                    outcome.saved > 0L -> "Scanned ${outcome.examined} · +${outcome.saved} new transaction${if (outcome.saved == 1L) "" else "s"}"
                    else -> "All caught up · checked ${outcome.examined} messages"
                }
                if (outcome != null && outcome.saved > 0L) {
                    KharchaCapturePipeline.noteTransactionChanged()
                } else {
                    viewModel.refresh()
                }
            }
        }
    }

    var resumeSeen by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (resumeSeen) viewModel.refresh() else resumeSeen = true
    }
    PulseScreen(
        uiState = uiState,
        onOpenProfile = onOpenProfile,
        onOpenReview = onOpenReview,
        onRefresh = viewModel::refresh,
        modifier = modifier,
        stealth = stealth,
        darkTheme = darkTheme,
        onOpenLedger = onOpenLedger,
        onOpenSearch = onOpenSearch,
        onOpenUnsorted = onOpenUnsorted,
        onOpenCalendar = onOpenCalendar,
        onOpenPlan = onOpenPlan,
        onOpenReviews = onOpenReviews,
        onOpenAccounts = onOpenAccounts,
        onOpenUnrecognized = onOpenUnrecognized,
        onEditLimit = {
            if (settingsStore != null) {
                limitInput = if (uiState.monthlyLimitPaise > 0L) (uiState.monthlyLimitPaise / 100L).toString() else ""
                showEditLimitDialog = true
            } else {
                onOpenPlan()
            }
        },
        onScanSms = runInlineSmsScan,
        onCancelScan = { SmsInboxScanner.requestCancel() },
        isScanning = isScanning,
        scanStatus = scanBanner,
        onToggleTheme = onToggleTheme,
        onToggleStealth = onToggleStealth,
        onAddClick = onAddClick,
    )
    if (showEditLimitDialog && settingsStore != null) {
        val parsedRupees = limitInput.trim().filter { it.isDigit() }.toLongOrNull()
        AlertDialog(
            onDismissRequest = { showEditLimitDialog = false },
            title = { Text("Monthly target (₹)") },
            text = {
                OutlinedTextField(
                    value = limitInput,
                    onValueChange = { input -> limitInput = input.filter { it.isDigit() }.take(9) },
                    label = { Text("Target in rupees") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val value = parsedRupees
                        if (value != null && value > 0L) {
                            scope.launch {
                                settingsStore.setLong(MONTHLY_LIMIT_KEY, value * 100L)
                            }
                            showEditLimitDialog = false
                        }
                    },
                    enabled = parsedRupees != null && parsedRupees > 0L,
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditLimitDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
fun PulseScreen(
    uiState: PulseUiState,
    onOpenProfile: () -> Unit,
    onOpenReview: () -> Unit,
    modifier: Modifier = Modifier,
    onRefresh: () -> Unit = {},
    stealth: Boolean = false,
    darkTheme: Boolean = false,
    onOpenLedger: () -> Unit = {},
    onOpenSearch: () -> Unit = onOpenLedger,
    onOpenUnsorted: () -> Unit = {},
    onOpenCalendar: () -> Unit = {},
    onOpenPlan: () -> Unit = {},
    onOpenReviews: () -> Unit = {},
    onOpenAccounts: () -> Unit = {},
    onOpenUnrecognized: () -> Unit = {},
    onEditLimit: () -> Unit = {},
    onScanSms: () -> Unit = {},
    onCancelScan: () -> Unit = {},
    isScanning: Boolean = false,
    scanStatus: String? = null,
    onToggleTheme: () -> Unit = {},
    onToggleStealth: () -> Unit = {},
    onAddClick: () -> Unit = {},
    // Injected for deterministic tests; production always reads the real clock.
    now: LocalDate = LocalDate.now(),
) {
    val extra = LocalKharchaExtraColors.current
    val reducedMotion = rememberReducedMotion()
    val needsReview = uiState.needsReviewCount
    var reviewDismissed by remember { mutableStateOf(false) }
    var showPaceMathSheet by remember { mutableStateOf(false) }
    val overLimit = uiState.hasSnapshot && uiState.remainingPaise < 0L
    val showDailySafePill = uiState.hasSnapshot && !overLimit && uiState.daysLeft > 0
    val heroLabel = when {
        !uiState.hasSnapshot -> "REMAINING THIS MONTH"
        overLimit -> "ABOVE MONTHLY TARGET"
        else -> "REMAINING THIS MONTH"
    }
    val heroPaise = if (overLimit) -uiState.remainingPaise else uiState.remainingPaise
    val heroFormatted = if (!uiState.hasSnapshot) "₹—" else pulseMoney(heroPaise, stealth)
    val (heroInt, heroDecimals) = if (stealth || !uiState.hasSnapshot) heroFormatted to "" else splitFormattedMoney(heroFormatted)
    val heroColor = when {
        overLimit -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface
    }
    val meterColor = if (overLimit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val paceText = when {
        uiState.isLoading && !uiState.hasSnapshot -> "Loading your monthly pace…"
        !uiState.hasLimit -> "Set a monthly limit to track your pace"
        !uiState.hasSnapshot -> "Pace unavailable until transactions load"
        uiState.daysOver > 0 -> "${uiState.daysOver} day${if (uiState.daysOver == 1) "" else "s"} over even pace · ${uiState.daysLeft}d left"
        uiState.daysOver < 0 -> "${-uiState.daysOver} day${if (uiState.daysOver == -1) "" else "s"} under even pace · ${uiState.daysLeft}d left"
        else -> "On even pace · ${uiState.daysLeft}d left"
    }
    val today = now
    val paceFraction = (today.dayOfMonth.toFloat() / today.lengthOfMonth().toFloat()).coerceIn(0.03f, 0.97f)

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 144.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 1. Header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(9.dp),
                        color = extra.accentTint,
                        modifier = Modifier.size(30.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = WalletIcon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    Text(
                        text = "Kharcha",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                PulseHeaderIconButton(
                    icon = ReviewRefreshIcon,
                    contentDescription = if (isScanning) "Scanning SMS inbox" else "Scan SMS inbox",
                    borderColor = extra.hairline,
                    onClick = onScanSms,
                    enabled = !isScanning,
                )
                PulseHeaderIconButton(
                    if (darkTheme) SunIcon else MoonIcon,
                    if (darkTheme) "Switch to light mode" else "Switch to dark mode",
                    extra.hairline,
                    onToggleTheme,
                )
                PulseHeaderIconButton(
                    if (stealth) EyeOffIcon else EyeIcon,
                    if (stealth) "Show amounts" else "Hide amounts",
                    extra.hairline,
                    onToggleStealth,
                )
                PulseAvatarButton(label = "K", borderColor = extra.hairline, onClick = onOpenProfile)
            }

            val bannerDuration = if (reducedMotion) 0 else 160
            AnimatedVisibility(
                visible = scanStatus != null,
                enter = fadeIn(tween(bannerDuration)) + expandVertically(tween(bannerDuration)),
                exit = fadeOut(tween(bannerDuration)) + shrinkVertically(tween(bannerDuration)),
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isScanning) extra.accentTint else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, if (isScanning) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f) else extra.hairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = scanStatus.orEmpty(),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontWeight = FontWeight.Medium,
                                fontFeatureSettings = "tnum",
                            ),
                            color = if (isScanning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        if (isScanning) {
                            TextButton(
                                onClick = onCancelScan,
                                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                            ) {
                                Text("Cancel", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }

            // 2. Hero KharchaCard
            KharchaCard(
                contentPadding = PaddingValues(16.dp),
                onClick = if (!uiState.hasLimit) onOpenPlan else null,
                modifier = Modifier
                    .then(
                        if (reducedMotion) {
                            Modifier
                        } else {
                            Modifier.animateContentSize(
                                animationSpec = tween(
                                    durationMillis = KharchaMotion.Duration.Medium.millis,
                                    easing = KharchaMotion.Easing.Decelerate.composeEasing,
                                ),
                            )
                        },
                    )
                    .semantics(mergeDescendants = true) {
                    contentDescription = when {
                        !uiState.hasSnapshot -> "Remaining this month, unavailable"
                        stealth -> "$heroLabel, amount hidden"
                        else -> "$heroLabel $heroFormatted, spent ${Money.formatPaise(uiState.monthSpendPaise ?: 0L)} " +
                            "of ${Money.formatPaise(uiState.monthlyLimitPaise)} limit, inflow ${Money.formatPaise(uiState.inflowPaise)}"
                    }
                },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = heroLabel,
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (uiState.hasLimit) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(role = Role.Button, onClick = onEditLimit)
                                .heightIn(min = 48.dp)
                                .sizeIn(minWidth = 48.dp)
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.CenterEnd,
                        ) {
                            Text(
                                text = "of ${pulseMoney(uiState.monthlyLimitPaise, stealth)} · Edit",
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                ) {
                    val baseStyle = when {
                        maxWidth < 260.dp || heroFormatted.length > 12 -> MaterialTheme.typography.headlineLarge
                        heroFormatted.length > 9 -> MaterialTheme.typography.displayMedium
                        else -> MaterialTheme.typography.displayLarge
                    }
                    val amountText = buildAnnotatedString {
                        withStyle(SpanStyle(color = heroColor, fontWeight = FontWeight.Bold)) {
                            append(heroInt)
                        }
                        if (heroDecimals.isNotEmpty()) {
                            withStyle(
                                SpanStyle(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = baseStyle.fontSize * 0.62f,
                                ),
                            ) {
                                append(heroDecimals)
                            }
                        }
                    }
                    Text(
                        text = amountText,
                        style = baseStyle.copy(fontFeatureSettings = "tnum"),
                        maxLines = 2,
                        softWrap = true,
                    )
                }

                Text(
                    text = paceText,
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = if (overLimit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )

                if (showDailySafePill) {
                    DailySafePacePill(
                        dailySafePaise = uiState.dailySafePaise,
                        daysLeft = uiState.daysLeft,
                        stealth = stealth,
                        accentTint = extra.accentTint,
                        onClick = { showPaceMathSheet = true },
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }

                WavySpendMeter(
                    progress = if (uiState.hasSnapshot) uiState.spentPct / 100f else 0f,
                    paceFraction = paceFraction,
                    activeColor = meterColor,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    haloColor = MaterialTheme.colorScheme.surface,
                    stealth = stealth,
                    modifier = Modifier.padding(top = 12.dp),
                )

                // 2-up stat boxes inside Hero card
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val spentText = if (uiState.monthSpendPaise == null && uiState.isLoading) "₹—" else pulseMoney(uiState.monthSpendPaise ?: 0L, stealth)
                    val inflowText = when {
                        stealth -> "•••••"
                        uiState.inflowPaise > 0L -> "+${Money.formatPaise(uiState.inflowPaise)}"
                        else -> Money.formatPaise(0L)
                    }
                    HeroStatBox(
                        label = "Spent · This Month",
                        value = spentText,
                        icon = TrendDownIcon,
                        iconTint = if (uiState.monthSpendPaise == null || uiState.monthSpendPaise == 0L) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            extra.spendOver
                        },
                        valueColor = MaterialTheme.colorScheme.onSurface,
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.weight(1f),
                    )
                    HeroStatBox(
                        label = "Inflow · This Month",
                        value = inflowText,
                        icon = TrendUpIcon,
                        iconTint = extra.income,
                        valueColor = extra.income,
                        containerColor = extra.accentTint,
                        modifier = Modifier.weight(1f),
                    )
                }
                if ((uiState.monthSpendPaise == 0L || uiState.inflowPaise == 0L) && uiState.error == null) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable(onClick = onOpenReviews)
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "New month — view last month & past months",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "Reviews ›",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            if (uiState.error != null) {
                KharchaCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = uiState.error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onRefresh, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                            Text(text = "Retry")
                        }
                    }
                }
            }

            // 3. Needs Review warm-tinted card
            if (needsReview > 0 && !uiState.isLoading && !reviewDismissed) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = extra.spendOver.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, extra.spendOver.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .clickable(role = Role.Button, onClick = onOpenReview),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = extra.spendOver.copy(alpha = 0.14f),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = AlertIcon,
                                        contentDescription = null,
                                        tint = extra.spendOver,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Text(
                                        text = "Needs Review",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = extra.spendOver,
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.weight(1f))
                            IconButton(
                                onClick = { reviewDismissed = true },
                                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                            ) {
                                Icon(
                                    imageVector = CloseIcon,
                                    contentDescription = "Dismiss review banner",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "$needsReview transaction${if (needsReview == 1) "" else "s"} need${if (needsReview == 1) "s" else ""} review",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "Review Now →",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = extra.spendOver,
                            )
                        }
                    }
                }
            }

            // 3b. Scan SMS CTA when transactions are empty or unparsed messages wait
            if (uiState.unrecognizedCount > 0 || (uiState.transactionCount == 0 && !uiState.isLoading)) {
                KharchaCard {
                    Text(
                        text = if (uiState.unrecognizedCount > 0) {
                            "${uiState.unrecognizedCount} unparsed message${if (uiState.unrecognizedCount == 1) "" else "s"}"
                        } else {
                            "No transactions yet"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (uiState.unrecognizedCount > 0) {
                            "Scan your SMS inbox or review messages that couldn't be parsed."
                        } else {
                            "Scan your recent SMS inbox to pull in bank and UPI spends."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = onScanSms,
                            enabled = !isScanning,
                            modifier = Modifier.sizeIn(minHeight = 48.dp),
                        ) {
                            Text(if (isScanning) "Scanning…" else "Scan SMS")
                        }
                        if (uiState.unrecognizedCount > 0) {
                            TextButton(
                                onClick = onOpenUnrecognized,
                                modifier = Modifier.sizeIn(minHeight = 48.dp),
                            ) {
                                Text("Review unparsed")
                            }
                        }
                    }
                }
            }

            // 4. 4-tile Quick Actions row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QuickActionTile(
                    icon = TrayIcon,
                    label = "Unsorted",
                    badgeCount = uiState.unsortedCount,
                    borderColor = extra.hairline,
                    onClick = onOpenUnsorted,
                    modifier = Modifier.weight(1f),
                )
                QuickActionTile(
                    icon = SearchIcon,
                    label = "Search",
                    badgeCount = 0,
                    borderColor = extra.hairline,
                    onClick = onOpenSearch,
                    modifier = Modifier.weight(1f),
                )
                QuickActionTile(
                    icon = ReviewsIcon,
                    label = "Reviews",
                    badgeCount = 0,
                    borderColor = extra.hairline,
                    onClick = onOpenReviews,
                    modifier = Modifier.weight(1f),
                )
                QuickActionTile(
                    icon = CalendarIcon,
                    label = "Calendar",
                    badgeCount = 0,
                    borderColor = extra.hairline,
                    onClick = onOpenCalendar,
                    modifier = Modifier.weight(1f),
                )
            }

            // 5. Set a budget card (when no limit configured)
            if (!uiState.hasLimit && !uiState.isLoading) {
                KharchaCard(contentPadding = PaddingValues(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Set a budget to track spending",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        OutlinedButton(
                            onClick = onOpenPlan,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                            modifier = Modifier.sizeIn(minHeight = 48.dp),
                        ) {
                            Text(
                                text = "+ Create Budget",
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                        }
                    }
                }
            }

            // 6. Bank Accounts link row (no fake balances)
            PulseSectionHeader(
                title = "Bank Accounts",
                actionLabel = "Manage ›",
                onAction = onOpenAccounts,
            )
            KharchaCard(
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                onClick = onOpenAccounts,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .sizeIn(minHeight = 36.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = extra.accentTint,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = WalletIcon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    Text(
                        text = "View accounts & balances",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = ChevronRightIcon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            // 7. Recent Activity grouped KharchaCard
            if (uiState.recentTransactions.isNotEmpty()) {
                PulseSectionHeader(
                    title = "Recent Activity",
                    actionLabel = "See all ›",
                    onAction = onOpenLedger,
                )
                KharchaCard(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                    uiState.recentTransactions.forEachIndexed { index, tx ->
                        PulseRecentRow(
                            tx = tx,
                            stealth = stealth,
                            onClick = onOpenLedger,
                        )
                        if (index < uiState.recentTransactions.lastIndex) {
                            HorizontalDivider(
                                color = extra.hairline,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                        }
                    }
                }
            }

            // 8. 30-Day Rhythm preview grid (real recentTransactions dayKey counts)
            PulseSectionHeader(
                title = "30-Day Rhythm",
                actionLabel = "Calendar ›",
                onAction = onOpenCalendar,
            )
            ThirtyDayRhythmCard(
                rhythmCounts = uiState.rhythmCounts,
                recentTransactions = uiState.recentTransactions,
                today = today,
                onClick = onOpenCalendar,
            )
        }

        // 7. Emerald CircleShape + FAB floating bottom-right
        FloatingActionButton(
            onClick = onAddClick,
            shape = CircleShape,
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            elevation = FloatingActionButtonDefaults.elevation(
                defaultElevation = 0.dp,
                pressedElevation = 0.dp,
                focusedElevation = 0.dp,
                hoveredElevation = 0.dp,
            ),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 18.dp, bottom = 18.dp)
                .size(56.dp),
        ) {
            Icon(
                imageVector = PlusIcon,
                contentDescription = "Add transaction",
                modifier = Modifier.size(24.dp),
            )
        }
    }

    if (showPaceMathSheet && showDailySafePill) {
        SafePaceMathSheet(
            uiState = uiState,
            stealth = stealth,
            onDismiss = { showPaceMathSheet = false },
        )
    }
}

@Composable
private fun DailySafePacePill(
    dailySafePaise: Long,
    daysLeft: Int,
    stealth: Boolean,
    accentTint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = "${pulseMoneyWhole(dailySafePaise, stealth)} a day · ${daysLeft}d left"
    val interaction = remember { MutableInteractionSource() }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = accentTint,
        modifier = modifier
            .pressScale(interactionSource = interaction)
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics {
                contentDescription = if (stealth) {
                    "Daily safe pace, amount hidden, $daysLeft days left. Tap for math breakdown."
                } else {
                    "$label. Tap for math breakdown."
                }
            },
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = ChevronRightIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SafePaceMathSheet(
    uiState: PulseUiState,
    stealth: Boolean,
    onDismiss: () -> Unit,
) {
    val extra = LocalKharchaExtraColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Safe daily pace",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "How your remaining budget is split evenly through the end of the month, including today.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, extra.hairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MathBreakdownRow(
                        label = "Monthly limit",
                        value = pulseMoney(uiState.monthlyLimitPaise, stealth),
                    )
                    MathBreakdownRow(
                        label = "− Spent this month",
                        value = pulseMoney(uiState.monthSpendPaise ?: 0L, stealth),
                        valueColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HorizontalDivider(color = extra.hairline)
                    MathBreakdownRow(
                        label = "= Remaining",
                        value = pulseMoney(uiState.remainingPaise, stealth),
                        emphasized = true,
                    )
                    MathBreakdownRow(
                        label = "÷ Days left",
                        value = "${uiState.daysLeft} day${if (uiState.daysLeft == 1) "" else "s"}",
                        valueColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HorizontalDivider(color = extra.hairline)
                    MathBreakdownRow(
                        label = "= Daily safe pace",
                        value = pulseMoney(uiState.dailySafePaise, stealth),
                        valueColor = MaterialTheme.colorScheme.primary,
                        emphasized = true,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                ) {
                    Text(
                        text = "Done",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    )
                }
            }
        }
    }
}

@Composable
private fun MathBreakdownRow(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    emphasized: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            style = if (emphasized) {
                MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
            } else {
                MaterialTheme.typography.bodyMedium
            },
            color = if (emphasized) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = if (emphasized) {
                MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum",
                )
            } else {
                MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Medium,
                    fontFeatureSettings = "tnum",
                )
            },
            color = valueColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun PulseRecentRow(
    tx: StoredTransaction,
    stealth: Boolean,
    onClick: () -> Unit,
) {
    val extra = LocalKharchaExtraColors.current
    val merchantTitle = tx.merchant.ifBlank { tx.category.ifBlank { "Transaction" } }
    val subtitle = listOf(tx.category, pulseFormatDate(tx.timestampMs))
        .filter { it.isNotBlank() }
        .joinToString(" · ")
    val signedPaise = if (tx.isIncome) tx.amountPaise else -tx.amountPaise
    val amountColor = if (tx.isIncome) extra.income else MaterialTheme.colorScheme.onSurface

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .sizeIn(minHeight = 56.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val context = LocalContext.current
        val merchantHasBrandLogo = remember(tx.merchant, context) {
            hasBrandLogo(context, tx.merchant)
        }
        if (merchantHasBrandLogo) {
            MerchantAvatar(
                name = tx.merchant,
                size = 38.dp,
            )
        } else {
            CategoryBadge(
                category = tx.category,
                size = 38.dp,
                contentDescription = null,
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = merchantTitle,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        MoneyText(
            paise = signedPaise,
            stealth = stealth,
            showPlus = tx.isIncome,
            isIncome = tx.isIncome,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = amountColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun PulseSectionHeader(
    title: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = onAction,
            modifier = Modifier.sizeIn(minHeight = 48.dp),
        ) {
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun ThirtyDayRhythmCard(
    rhythmCounts: Map<LocalDate, Int>,
    recentTransactions: List<StoredTransaction>,
    today: LocalDate,
    onClick: () -> Unit,
) {
    val extra = LocalKharchaExtraColors.current
    val zone = ZoneId.systemDefault()
    val startDay = remember(today) { today.minusDays(29L) }
    val dayCounts = remember(rhythmCounts, recentTransactions, zone) {
        if (rhythmCounts.isNotEmpty()) rhythmCounts
        else recentTransactions
            .groupingBy { Instant.ofEpochMilli(it.timestampMs).atZone(zone).toLocalDate() }
            .eachCount()
    }
    val days = remember(startDay) { (0L until 30L).map { startDay.plusDays(it) } }
    val activeDays = remember(days, dayCounts) { days.count { (dayCounts[it] ?: 0) > 0 } }
    val primary = MaterialTheme.colorScheme.primary
    val emptyFill = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)

    KharchaCard(
        contentPadding = PaddingValues(14.dp),
        onClick = onClick,
        modifier = Modifier.semantics(mergeDescendants = true) {
            contentDescription = "30-day rhythm, $activeDays active day${if (activeDays == 1) "" else "s"} from recent activity. Tap to open calendar."
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (activeDays == 0) {
                Text(
                    text = "No activity logged in the last 30 days",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                for (row in 0 until 3) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (col in 0 until 10) {
                            val day = days[row * 10 + col]
                            val count = dayCounts[day] ?: 0
                            val fill = when {
                                count <= 0 -> emptyFill
                                count == 1 -> primary.copy(alpha = 0.28f)
                                count == 2 -> primary.copy(alpha = 0.58f)
                                else -> primary
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(18.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(fill)
                                    .then(
                                        if (count == 0) {
                                            Modifier.border(0.5.dp, extra.hairline, RoundedCornerShape(5.dp))
                                        } else {
                                            Modifier
                                        },
                                    ),
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = startDay.format(pulseDateFormatter),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (activeDays > 0) "$activeDays active day${if (activeDays == 1) "" else "s"} · Today" else "Today",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun WavySpendMeter(
    progress: Float,
    paceFraction: Float,
    activeColor: Color,
    trackColor: Color,
    haloColor: Color,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
) {
    val clampedProgress = progress.coerceIn(0f, 1f)
    val clampedPace = paceFraction.coerceIn(0.03f, 0.97f)
    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .semantics {
                    contentDescription = if (stealth) {
                        "Monthly pace bar, hidden"
                    } else {
                        "${(clampedProgress * 100).toInt()} percent of monthly limit spent"
                    }
                }
                .drawWithCache {
                    val strokePx = 2.6.dp.toPx()
                    val padX = strokePx / 2f
                    val drawableWidth = (size.width - padX * 2f).coerceAtLeast(0f)
                    val wavelengthPx = 24.dp.toPx()
                    val amplitudePx = 2.4.dp.toPx()
                    val risePx = 12.dp.toPx()
                    val baseBottom = size.height - 2.dp.toPx()
                    val steps = ceil(drawableWidth / 2.dp.toPx()).toInt().coerceAtLeast(4)

                    fun waveY(x: Float): Float {
                        val t = (x / drawableWidth.coerceAtLeast(1f)).coerceIn(0f, 1f)
                        val trendY = (size.height * 0.66f) - (t * risePx)
                        return trendY + sin((x / wavelengthPx) * 2.0 * PI).toFloat() * amplitudePx
                    }

                    val trackPath = Path()
                    for (i in 0..steps) {
                        val x = (drawableWidth * i) / steps
                        val y = waveY(x)
                        if (i == 0) trackPath.moveTo(padX + x, y) else trackPath.lineTo(padX + x, y)
                    }
                    val trackStroke = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)

                    val activeFraction = clampedProgress.coerceAtLeast(0f)
                    var activePath: Path? = null
                    var fillPath: Path? = null
                    var fillBrush: Brush? = null
                    if (activeFraction > 0f && drawableWidth > 0f) {
                        val activeSpan = drawableWidth * activeFraction
                        val activeSteps = ceil(activeSpan / 2.dp.toPx()).toInt().coerceAtLeast(2)
                        val aPath = Path()
                        val fPath = Path()
                        for (i in 0..activeSteps) {
                            val x = (activeSpan * i) / activeSteps
                            val y = waveY(x)
                            if (i == 0) {
                                aPath.moveTo(padX + x, y)
                                fPath.moveTo(padX + x, baseBottom)
                                fPath.lineTo(padX + x, y)
                            } else {
                                aPath.lineTo(padX + x, y)
                                fPath.lineTo(padX + x, y)
                            }
                        }
                        fPath.lineTo(padX + activeSpan, baseBottom)
                        fPath.close()
                        activePath = aPath
                        fillPath = fPath
                        fillBrush = Brush.verticalGradient(
                            colors = listOf(activeColor.copy(alpha = 0.14f), activeColor.copy(alpha = 0f)),
                            startY = 0f,
                            endY = baseBottom,
                        )
                    }

                    val dotX = drawableWidth * clampedPace
                    val dotY = waveY(dotX)
                    val dotCenter = Offset(padX + dotX, dotY)
                    val outerRadius = 8.dp.toPx()
                    val haloRadius = 5.dp.toPx()
                    val coreRadius = 3.2.dp.toPx()

                    onDrawBehind {
                        drawPath(path = trackPath, color = trackColor, style = trackStroke)
                        if (fillPath != null && fillBrush != null && activePath != null) {
                            drawPath(path = fillPath, brush = fillBrush)
                            drawPath(path = activePath, color = activeColor, style = trackStroke)
                        }
                        drawCircle(color = activeColor.copy(alpha = 0.18f), radius = outerRadius, center = dotCenter)
                        drawCircle(color = haloColor, radius = haloRadius, center = dotCenter)
                        drawCircle(color = activeColor, radius = coreRadius, center = dotCenter)
                    }
                },
        )
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val offsetDp = (maxWidth * clampedPace - 16.dp).coerceIn(0.dp, (maxWidth - 36.dp).coerceAtLeast(0.dp))
            Text(
                text = "today",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = offsetDp),
            )
        }
    }
}

@Composable
private fun HeroStatBox(
    label: String,
    value: String,
    icon: ImageVector,
    iconTint: Color,
    valueColor: Color,
    containerColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum",
                    ),
                    color = valueColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun QuickActionTile(
    icon: ImageVector,
    label: String,
    badgeCount: Int,
    borderColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .sizeIn(minHeight = 64.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Box(modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp)) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (badgeCount > 0) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .background(MaterialTheme.colorScheme.error, CircleShape)
                        .sizeIn(minWidth = 18.dp, minHeight = 18.dp)
                        .padding(horizontal = 4.dp),
                ) {
                    Text(
                        text = if (badgeCount > 99) "99+" else badgeCount.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = MaterialTheme.colorScheme.onError,
                    )
                }
            }
        }
    }
}

@Composable
private fun PulseHeaderIconButton(
    icon: ImageVector,
    contentDescription: String,
    borderColor: Color,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.size(48.dp),
    ) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun PulseAvatarButton(
    label: String,
    borderColor: Color,
    onClick: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier
            .size(48.dp)
            .border(1.dp, borderColor, CircleShape)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Open profile" },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

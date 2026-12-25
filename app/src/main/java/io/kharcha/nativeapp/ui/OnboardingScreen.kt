package io.kharcha.nativeapp.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.PowerManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.kharcha.data.SettingsStore
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.rememberReducedMotion
import kotlinx.coroutines.launch

/**
 * First-run onboarding route (JS `OnboardingModal`), standalone instead of a
 * modal sheet. The shell decides when to show it with [shouldShowOnboarding]
 * and this route only writes the persisted flag on an explicit finish/skip.
 *
 * [onDone] leaves the screen. Back from the first page and the close control
 * call it without persisting, mirroring the JS "accidental dismiss must not
 * permanently retire onboarding" rule.
 */
@Composable
fun OnboardingRoute(
    settingsStore: SettingsStore?,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val store = remember(settingsStore) { OnboardingStore(settingsStore) }
    val scope = rememberCoroutineScope()
    var finished by remember { mutableStateOf(false) }

    OnboardingScreen(
        onComplete = {
            if (!finished) {
                finished = true
                scope.launch {
                    try {
                        store.setSeen(true)
                    } finally {
                        onDone()
                    }
                }
            }
        },
        onDismiss = {
            if (!finished) {
                finished = true
                onDone()
            }
        },
        modifier = modifier,
    )
}

/**
 * First-run gate around the app shell. The shell is rendered only once the
 * persisted flag is known to be true (or the user finished onboarding this
 * session); while hydrating it shows a plain themed surface so a first-run
 * user never sees the shell flash underneath. A dismissed onboarding is not
 * persisted and returns on a later launch (JS rule).
 */
@Composable
fun OnboardingGate(
    settingsStore: SettingsStore?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val store = remember(settingsStore) { OnboardingStore(settingsStore) }
    val seenFlow = remember(store) { store.seenFlow() }
    val seen by seenFlow.collectAsState(initial = null)
    var finishedThisSession by remember { mutableStateOf(false) }
    when {
        finishedThisSession || seen == true -> content()
        seen == null -> Box(
            modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        )
        else -> OnboardingRoute(
            settingsStore = settingsStore,
            onDone = { finishedThisSession = true },
        )
    }
}

@Composable
fun OnboardingScreen(
    onComplete: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pagerState = rememberPagerState(pageCount = { ONBOARDING_PAGE_COUNT })
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberReducedMotion()
    val pageIndex = pagerState.currentPage
    val page = onboardingPage(pageIndex)

    fun goTo(index: Int) {
        val target = clampOnboardingPage(index)
        scope.launch {
            if (reducedMotion) pagerState.scrollToPage(target)
            else pagerState.animateScrollToPage(target)
        }
    }

    fun perform(action: OnboardingAction) {
        when (action) {
            OnboardingAction.NEXT -> goTo(nextOnboardingPage(pageIndex))
            OnboardingAction.BACK -> goTo(previousOnboardingPage(pageIndex))
            OnboardingAction.COMPLETE -> onComplete()
        }
    }

    // JS: system back closes the sheet; here it walks the flow back first.
    BackHandler {
        if (pageIndex > 0) goTo(previousOnboardingPage(pageIndex)) else onDismiss()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        OnboardingHeader(
            pageIndex = pageIndex,
            onClose = onDismiss,
        )
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) { index ->
            OnboardingPageBody(index = index)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = { perform(primaryOnboardingAction(pageIndex)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = MaterialTheme.shapes.extraLarge,
            ) {
                Text(text = page.primaryLabel, style = MaterialTheme.typography.titleMedium)
            }
            page.secondaryLabel?.let { label ->
                OutlinedButton(
                    onClick = {
                        secondaryOnboardingAction(pageIndex)?.let { perform(it) }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shape = MaterialTheme.shapes.extraLarge,
                ) {
                    Text(text = label, style = MaterialTheme.typography.titleMedium)
                }
            }
            if (pageIndex > 0) {
                TextButton(
                    onClick = { goTo(previousOnboardingPage(pageIndex)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Text(text = "Back")
                }
            }
        }
    }
}

@Composable
private fun OnboardingHeader(
    pageIndex: Int,
    onClose: () -> Unit,
) {
    val extra = LocalKharchaExtraColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = onboardingStepLabel(pageIndex).uppercase(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(ONBOARDING_PAGE_COUNT) { dot ->
                    val selected = dot == pageIndex
                    Box(
                        modifier = Modifier
                            .height(6.dp)
                            .width(if (selected) 16.dp else 6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary else extra.hairline,
                            ),
                    )
                }
            }
        }
        TextButton(
            onClick = onClose,
            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        ) {
            Icon(
                imageVector = CloseIcon,
                contentDescription = "Close onboarding",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun OnboardingPageBody(index: Int) {
    val page = onboardingPage(index)
    val extra = LocalKharchaExtraColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(MaterialTheme.shapes.small)
                .background(extra.accentTint),
            contentAlignment = Alignment.Center,
        ) {
            OnboardingPageIcon(index = clampOnboardingPage(index))
        }
        Text(
            text = page.title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        page.body.forEach { paragraph ->
            Text(
                text = paragraph,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (index == 0 || index == 3) {
            page.disclosure?.let { DisclosureBox(it) }
        }
        if (index == 1) CaptureAccessCard()
        if (index == 2) ScanUnavailableCard()
    }
}

@Composable
private fun OnboardingPageIcon(index: Int) {
    val tint = MaterialTheme.colorScheme.primary
    val iconModifier = Modifier.size(24.dp)
    when (index) {
        0 -> Icon(
            painter = painterResource(io.kharcha.nativeapp.R.drawable.ic_lock),
            contentDescription = null,
            tint = tint,
            modifier = iconModifier,
        )
        1 -> Icon(imageVector = BellIcon, contentDescription = null, tint = tint, modifier = iconModifier)
        2 -> Icon(imageVector = SendIcon, contentDescription = null, tint = tint, modifier = iconModifier)
        else -> Icon(imageVector = CheckIcon, contentDescription = null, tint = tint, modifier = iconModifier)
    }
}

private val CloseIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "KharchaClose",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
        ) {
            moveTo(6f, 6f)
            lineTo(18f, 18f)
            moveTo(18f, 6f)
            lineTo(6f, 18f)
        }
    }.build()
}

private val BellIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "KharchaBell",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(18f, 8f)
            arcTo(6f, 6f, 0f, false, false, 6f, 8f)
            curveTo(6f, 15f, 3f, 17f, 3f, 17f)
            lineTo(21f, 17f)
            curveTo(21f, 17f, 18f, 15f, 18f, 8f)
            close()
            moveTo(13.73f, 21f)
            arcTo(2f, 2f, 0f, false, true, 10.27f, 21f)
        }
    }.build()
}

private val SendIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "KharchaSend",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(22f, 2f)
            lineTo(11f, 13f)
            moveTo(22f, 2f)
            lineTo(15f, 22f)
            lineTo(11f, 13f)
            lineTo(2f, 9f)
            close()
        }
    }.build()
}

private val CheckIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "KharchaCheck",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(20f, 6f)
            lineTo(9f, 17f)
            lineTo(4f, 12f)
        }
    }.build()
}

@Composable
private fun DisclosureBox(text: String) {
    val extra = LocalKharchaExtraColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, extra.hairline, MaterialTheme.shapes.small)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            painter = painterResource(io.kharcha.nativeapp.R.drawable.ic_lock),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * JS step 2's permission checklist. Statuses are live Android reads,
 * refreshed on first composition and on every resume (the JS refetches on
 * focus and on AppState active), so a trip to system settings updates them.
 */
@Composable
private fun CaptureAccessCard() {
    val context = LocalContext.current
    var notificationOn by remember { mutableStateOf<Boolean?>(null) }
    var batteryUnrestricted by remember { mutableStateOf<Boolean?>(null) }
    var smsRead by remember { mutableStateOf<Boolean?>(null) }
    var smsReceive by remember { mutableStateOf<Boolean?>(null) }

    val refresh: () -> Unit = {
        notificationOn = NotificationManagerCompat
            .getEnabledListenerPackages(context)
            .contains(context.packageName)
        batteryUnrestricted = (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .isIgnoringBatteryOptimizations(context.packageName)
        smsRead = context.hasPermission(Manifest.permission.READ_SMS)
        smsReceive = context.hasPermission(Manifest.permission.RECEIVE_SMS)
    }
    LaunchedEffect(Unit) { refresh() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { refresh() }
    val requestSmsPermissions: () -> Unit = {
        permissionLauncher.launch(
            arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS),
        )
    }

    KharchaCard {
        PermissionRow(model = onboardingNotificationRow(notificationOn)) {
            if (notificationOn == false) {
                GuidanceText(
                    "Toggle greyed out? App info → menu → \"Allow restricted settings\", " +
                        "then come back here.",
                )
                OutlineAction("Open settings") {
                    CaptureSystemSettings.openNotificationListener(context)
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        PermissionRow(model = onboardingPermissionRow("Read messages", smsRead)) {
            if (smsRead == false) {
                OutlineAction("Allow", onClick = requestSmsPermissions)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        PermissionRow(model = onboardingPermissionRow("Live messages", smsReceive)) {
            if (smsReceive == false) {
                OutlineAction("Allow", onClick = requestSmsPermissions)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        PermissionRow(model = onboardingBatteryRow(batteryUnrestricted)) {
            if (batteryUnrestricted == false) {
                GuidanceText(
                    "Then set Battery to Unrestricted. On Xiaomi, Oppo, Vivo or Realme, " +
                        "also enable Autostart.",
                )
                OutlineAction("Open battery settings") {
                    CaptureSystemSettings.openBatteryOptimization(context)
                }
            }
        }
    }
    Text(
        text = onboardingMessagesFooter(notificationOn),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun Context.hasPermission(permission: String): Boolean =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

@Composable
private fun PermissionRow(
    model: OnboardingPermissionRow,
    action: (@Composable () -> Unit)? = null,
) {
    val extra = LocalKharchaExtraColors.current
    val toneColor = when (model.tone) {
        OnboardingPermissionTone.OK -> extra.income
        OnboardingPermissionTone.WARN -> extra.warn
        OnboardingPermissionTone.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = model.label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = model.status,
                style = MaterialTheme.typography.titleSmall,
                color = toneColor,
            )
        }
        action?.invoke()
    }
}

@Composable
private fun GuidanceText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun OutlineAction(
    label: String,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp),
    ) {
        Text(text = label)
    }
}

/**
 * JS step 3 can start an inbox scan through the store's `drainSms`; this
 * native app has no SMS inbox reader seam yet, so the port states that
 * honestly instead of rendering a dead scan button.
 */
@Composable
private fun ScanUnavailableCard() {
    KharchaCard {
        Text(
            text = "Scanning isn't available here",
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "New messages are still captured as they arrive. You can scan recent " +
                "messages from the SMS check-up in Settings.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

package io.kharcha.nativeapp

import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.view.HapticFeedbackConstants
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalView
import io.kharcha.logic.Money
import io.kharcha.nativeapp.ui.NUMBER_FORMAT_SETTINGS_KEY
import io.kharcha.nativeapp.ui.SHAKE_TO_HIDE_SETTINGS_KEY
import io.kharcha.nativeapp.ui.STEALTH_SETTINGS_KEY
import kotlin.math.sqrt
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import io.kharcha.data.KharchaRepositoryImpl
import io.kharcha.data.SettingsStore
import io.kharcha.engine.KharchaNotificationListenerService
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.nativeapp.notifications.BillReminderNotificationState
import io.kharcha.nativeapp.theme.KharchaAccent
import io.kharcha.nativeapp.theme.KharchaTheme
import io.kharcha.nativeapp.ui.AppLockGate
import io.kharcha.nativeapp.ui.HAPTICS_SETTINGS_KEY
import io.kharcha.nativeapp.ui.InsightsRoute
import io.kharcha.nativeapp.ui.KharchaAppShell
import io.kharcha.nativeapp.ui.LedgerRoute
import io.kharcha.nativeapp.ui.OnboardingGate
import io.kharcha.nativeapp.ui.PrivacyStore
import io.kharcha.nativeapp.ui.QuickAddRoute
import io.kharcha.nativeapp.ui.ShareCardRoute
import io.kharcha.nativeapp.ui.SharedTextDelivery
import io.kharcha.nativeapp.ui.THEME_MODE_KEY
import io.kharcha.nativeapp.ui.ThemeVariantStore
import io.kharcha.nativeapp.ui.UnsortedWalkRoute
import io.kharcha.nativeapp.ui.design.KharchaHapticsProvider
import io.kharcha.nativeapp.ui.design.KharchaReducedMotionProvider
import io.kharcha.nativeapp.widget.EXTRA_WIDGET_TARGET
import io.kharcha.nativeapp.widget.WidgetScheduling
import io.kharcha.nativeapp.widget.WidgetTarget

private const val KEY_SHARE_TEXT = "share_intake_text"
private const val KEY_WIDGET_TARGET = "widget_target"
private const val KEY_OPEN_PLAN = "open_plan"
private const val EXTRA_SHORTCUT = "kharcha_shortcut"

// Debug builds may use the fake preview repository (badged on-screen);
// release builds always use the real KharchaDb-backed implementation.
class MainActivity : ComponentActivity() {
    // ACTION_SEND delivery for Compose; consumed (null) once the share-intake
    // screen is done. `sequence` makes an identical re-share a distinct event.
    private val shareDelivery = mutableStateOf<SharedTextDelivery?>(null)
    private var shareSequence = 0L

    // Widget tap destination. The intent extra is consumed once so a task
    // relaunch cannot replay it; rotation restores it from saved state.
    private val widgetTarget = mutableStateOf<WidgetTarget?>(null)

    // Bill-reminder notification tap ("Open Plan"). Consumed once in
    // KharchaAppShell so a task relaunch or rotation cannot replay it.
    private val openPlanRequest = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
            navigationBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
        )
        super.onCreate(savedInstanceState)
        actionBar?.hide()
        if (savedInstanceState == null) {
            deliverShareIntent(intent)
        } else {
            // Activity recreation: the system replays the original intent, so
            // restore the pending delivery instead of replaying the share.
            savedInstanceState.getString(KEY_SHARE_TEXT)?.let {
                shareDelivery.value = SharedTextDelivery(it, ++shareSequence)
            }
        }
        val shortcut = if (savedInstanceState == null) intent?.getStringExtra(EXTRA_SHORTCUT) else null
        intent?.removeExtra(EXTRA_SHORTCUT)
        widgetTarget.value = if (savedInstanceState == null) {
            WidgetTarget.fromExtra(intent?.getStringExtra(EXTRA_WIDGET_TARGET)) ?: when (shortcut) {
                "quick_add" -> WidgetTarget.QUICK_ADD
                "ledger" -> WidgetTarget.RECENT
                else -> null
            }
        } else {
            // Recreation replays the original intent; trust the saved state so a
            // dismissed destination cannot come back.
            WidgetTarget.fromExtra(savedInstanceState.getString(KEY_WIDGET_TARGET))
        }
        intent?.removeExtra(EXTRA_WIDGET_TARGET)
        openPlanRequest.value = if (savedInstanceState == null) {
            intent?.getBooleanExtra(BillReminderNotificationState.EXTRA_OPEN_PLAN, false) == true ||
                shortcut == "plan"
        } else {
            savedInstanceState.getBoolean(KEY_OPEN_PLAN, false)
        }
        intent?.removeExtra(BillReminderNotificationState.EXTRA_OPEN_PLAN)
        if (openPlanRequest.value) {
            widgetTarget.value = null
        }
        val repository: KharchaRepository = KharchaRepositoryImpl(applicationContext)
        val settingsStore = SettingsStore(applicationContext)
        val themeVariantStore = ThemeVariantStore(settingsStore)
        setContent {
            // Persisted theme choice (Profile toggle) via SettingsStore;
            // absent key follows the system. Initial null = system until first emission.
            val themeMode by settingsStore.stringFlow(THEME_MODE_KEY).collectAsStateWithLifecycle(initialValue = null)
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (themeMode) {
                "dark" -> true
                "light" -> false
                else -> systemDark
            }
            SideEffect {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }
            // Accent and AMOLED defaults match the no-preference look until
            // the first DataStore emission arrives.
            val accent by themeVariantStore.accentFlow()
                .collectAsStateWithLifecycle(initialValue = KharchaAccent.Emerald)
            val amoled by themeVariantStore.amoledFlow()
                .collectAsStateWithLifecycle(initialValue = false)
            val dynamicColor by themeVariantStore.dynamicColorFlow()
                .collectAsStateWithLifecycle(initialValue = false)
            // One root source for haptics: every screen reads
            // LocalHapticsEnabled instead of re-collecting this key.
            val hapticsEnabled by settingsStore.booleanFlow(HAPTICS_SETTINGS_KEY, true)
                .collectAsStateWithLifecycle(initialValue = true)
            val numberFormat by settingsStore.stringFlow(NUMBER_FORMAT_SETTINGS_KEY)
                .collectAsStateWithLifecycle(initialValue = "in")
            LaunchedEffect(numberFormat) {
                Money.setNumberGroupingConfig(numberFormat ?: "in")
            }
            val shakeToHide by settingsStore.booleanFlow(SHAKE_TO_HIDE_SETTINGS_KEY, false)
                .collectAsStateWithLifecycle(initialValue = false)
            val stealthEnabled by settingsStore.booleanFlow(STEALTH_SETTINGS_KEY, false)
                .collectAsStateWithLifecycle(initialValue = false)
            val rootView = LocalView.current
            DisposableEffect(shakeToHide, stealthEnabled) {
                if (!shakeToHide) return@DisposableEffect onDispose {}
                val sensorManager = getSystemService(SensorManager::class.java)
                val accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                    ?: return@DisposableEffect onDispose {}
                var lastShakeMs = 0L
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        val x = event.values[0]
                        val y = event.values[1]
                        val z = event.values[2]
                        val mag = sqrt(x * x + y * y + z * z)
                        val now = System.currentTimeMillis()
                        if (mag > 14f && now - lastShakeMs > 1200L) {
                            lastShakeMs = now
                            if (hapticsEnabled) {
                                rootView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                            lifecycleScope.launch(Dispatchers.IO) {
                                settingsStore.setBoolean(STEALTH_SETTINGS_KEY, !stealthEnabled)
                            }
                        }
                    }

                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                }
                sensorManager.registerListener(listener, accelerometer, SensorManager.SENSOR_DELAY_NORMAL)
                onDispose { sensorManager.unregisterListener(listener) }
            }
            KharchaTheme(darkTheme = darkTheme, accent = accent, amoled = amoled, dynamicColor = dynamicColor) {
                KharchaReducedMotionProvider {
                KharchaHapticsProvider(enabled = hapticsEnabled) {
                    // App-lock gate sits above the shell (chrome included) and
                    // owns the device-credential activity result. It no-ops while
                    // the lock preference is off.
                    AppLockGate(settingsStore = settingsStore) {
                        OnboardingGate(settingsStore = settingsStore) {
                            WidgetEntry(
                                target = widgetTarget.value,
                                onTarget = { widgetTarget.value = it },
                                repository = repository,
                                settingsStore = settingsStore,
                                shareDelivery = shareDelivery.value,
                                onShareConsumed = {
                                    shareDelivery.value = null
                                    // Drop the share intent so a task relaunch cannot
                                    // replay an already-finished share.
                                    setIntent(Intent(Intent.ACTION_MAIN))
                                },
                                openPlan = openPlanRequest.value,
                                onOpenPlanConsumed = { openPlanRequest.value = false },
                                onRefreshWidgets = { WidgetScheduling.refreshNow(applicationContext) },
                            )
                        }
                    }
                }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Move AppWidgetManager/PackageManager/listener IPC off the main thread.
        val appCtx = applicationContext
        lifecycleScope.launch(Dispatchers.IO) {
            WidgetScheduling.observeChanges(appCtx, lifecycleScope)
            runCatching { KharchaNotificationListenerService.recoverListener(appCtx) }
        }
    }

    override fun onStop() {
        // Ledger writes have no change Flow (the repository is synchronous), so
        // one pass on leaving the app keeps the widget current without waiting
        // for the 30-minute periodic tick.
        val appCtx = applicationContext
        val scope = (appCtx as? KharchaApp)?.appScope ?: lifecycleScope
        scope.launch(Dispatchers.IO) {
            WidgetScheduling.refreshNowIfAny(appCtx)
        }
        WidgetScheduling.stopObservingChanges()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        shareDelivery.value?.let { outState.putString(KEY_SHARE_TEXT, it.text) }
        widgetTarget.value?.let { outState.putString(KEY_WIDGET_TARGET, it.extraValue) }
        outState.putBoolean(KEY_OPEN_PLAN, openPlanRequest.value)
    }

    // The manifest's singleTask launch mode routes a share or widget tap while
    // the app is open here instead of stacking a second MainActivity.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val shortcut = intent.getStringExtra(EXTRA_SHORTCUT)
        intent.removeExtra(EXTRA_SHORTCUT)
        val openPlan = intent.getBooleanExtra(BillReminderNotificationState.EXTRA_OPEN_PLAN, false) ||
            shortcut == "plan"
        intent.removeExtra(BillReminderNotificationState.EXTRA_OPEN_PLAN)
        val target = WidgetTarget.fromExtra(intent.getStringExtra(EXTRA_WIDGET_TARGET)) ?: when (shortcut) {
            "quick_add" -> WidgetTarget.QUICK_ADD
            "ledger" -> WidgetTarget.RECENT
            else -> null
        }
        intent.removeExtra(EXTRA_WIDGET_TARGET)
        if (openPlan) {
            widgetTarget.value = null
            openPlanRequest.value = true
        } else if (target != null) {
            widgetTarget.value = target
        } else {
            deliverShareIntent(intent)
        }
    }

    private fun deliverShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() ?: return
        shareDelivery.value = SharedTextDelivery(text, ++shareSequence)
        // A share owns the foreground; a stale widget destination must not
        // cover the intake route.
        widgetTarget.value = null
    }
}

/**
 * The destination a widget tap asked for, or the normal shell.
 *
 * KharchaAppShell has no start-route parameter (it hard-codes "pulse"), so
 * MainActivity hosts the target screen itself instead of navigating the
 * shell's NavHost. Quick add stays an overlay on the shell; the other two are
 * full screens with a back handler returning to the shell.
 */
@Composable
private fun WidgetEntry(
    target: WidgetTarget?,
    onTarget: (WidgetTarget?) -> Unit,
    repository: KharchaRepository,
    settingsStore: SettingsStore,
    shareDelivery: SharedTextDelivery?,
    onShareConsumed: () -> Unit,
    openPlan: Boolean,
    onOpenPlanConsumed: () -> Unit,
    onRefreshWidgets: () -> Unit,
) {
    if (target != null && target != WidgetTarget.QUICK_ADD) {
        BackHandler { onTarget(null) }
        Box(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
            val stealth by remember(settingsStore) { PrivacyStore(settingsStore) }
                .stealthFlow()
                .collectAsStateWithLifecycle(initialValue = false)
            when (target) {
                WidgetTarget.SUMMARY -> InsightsHost(
                    repository = repository,
                    settingsStore = settingsStore,
                    stealth = stealth,
                    onOpenLedger = { onTarget(WidgetTarget.RECENT) },
                )
                WidgetTarget.RECENT -> LedgerHost(
                    repository = repository,
                    settingsStore = settingsStore,
                    stealth = stealth,
                )
                else -> Unit
            }
        }
    } else {
        Box(modifier = Modifier.fillMaxSize()) {
            KharchaAppShell(
                repository,
                settingsStore = settingsStore,
                isPreviewData = false,
                shareDelivery = shareDelivery,
                onShareConsumed = onShareConsumed,
                openPlan = openPlan,
                onOpenPlanConsumed = onOpenPlanConsumed,
            )
            if (target == WidgetTarget.QUICK_ADD) {
                QuickAddRoute(
                    repository = repository,
                    onDismiss = { onTarget(null) },
                    onSaved = {
                        onTarget(null)
                        onRefreshWidgets()
                    },
                )
            }
        }
    }
}

/** Ledger plus the unsorted walk it can open, without the shell's NavHost. */
@Composable
private fun LedgerHost(
    repository: KharchaRepository,
    settingsStore: SettingsStore,
    stealth: Boolean,
) {
    var showUnsortedWalk by remember { mutableStateOf(false) }
    BackHandler(enabled = showUnsortedWalk) { showUnsortedWalk = false }
    if (showUnsortedWalk) {
        UnsortedWalkRoute(
            repository = repository,
            onBack = { showUnsortedWalk = false },
            settingsStore = settingsStore,
            stealth = stealth,
        )
    } else {
        LedgerRoute(
            repository = repository,
            stealth = stealth,
            onOpenUnsortedWalk = { showUnsortedWalk = true },
            settingsStore = settingsStore,
        )
    }
}

/** Insights plus the share card it can open, without the shell's NavHost. */
@Composable
private fun InsightsHost(
    repository: KharchaRepository,
    settingsStore: SettingsStore,
    stealth: Boolean,
    onOpenLedger: () -> Unit,
) {
    var sharePeriod by remember { mutableStateOf<String?>(null) }
    var showShareCard by remember { mutableStateOf(false) }
    BackHandler(enabled = showShareCard) { showShareCard = false }
    if (showShareCard) {
        ShareCardRoute(
            repository = repository,
            initialPeriod = sharePeriod,
            onBack = { showShareCard = false },
            stealth = stealth,
        )
    } else {
        InsightsRoute(
            repository = repository,
            stealth = stealth,
            settingsStore = settingsStore,
            onOpenShareCard = { period ->
                sharePeriod = period.key
                showShareCard = true
            },
            onOpenLedger = onOpenLedger,
        )
    }
}

package io.kharcha.nativeapp.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.kharcha.data.SettingsStore
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaPill

/**
 * Full-screen device-credential gate, the native counterpart of the JS
 * `BiometricGate`.
 *
 * It wraps the app content and re-locks on cold start and on return from the
 * background once the configured timeout has elapsed. Unlock tries the
 * platform [BiometricPrompt] first when the device has enrolled biometrics
 * (API 28+), then falls back to the platform's own credential screen
 * [KeyguardManager.createConfirmDeviceCredentialIntent], so whatever the
 * device offers there (PIN, pattern, password) applies without an extra
 * dependency.
 */
@Composable
fun AppLockGate(
    settingsStore: SettingsStore?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val store = remember(settingsStore) { AppLockStore(settingsStore) }
    val enabledFlow = remember(store) { store.enabledFlow() }
    val timeoutFlow = remember(store) { store.timeoutFlow() }
    // null = settings not hydrated yet; the overlay stays up until we know.
    val enabledState = enabledFlow.collectAsState(initial = null as Boolean?)
    val enabled = enabledState.value
    val timeoutMs by timeoutFlow.collectAsState(initial = DEFAULT_LOCK_TIMEOUT_MS)

    val context = LocalContext.current
    // BiometricPrompt needs an Activity context; null (e.g. a themed wrapper
    // with no activity) simply skips the biometric attempt.
    val activity = remember(context) { context.findActivity() }
    val keyguard = remember(context) {
        context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
    }
    val deviceSecure = rememberDeviceSecure()

    var unlockedForSession by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var biometricInFlight by remember { mutableStateOf(false) }
    var biometricSignal by remember { mutableStateOf<CancellationSignal?>(null) }
    var authMessage by remember { mutableStateOf<String?>(null) }
    var backgroundedAtMs by remember { mutableStateOf<Long?>(null) }
    var lastAuthFinishedMs by remember { mutableStateOf(0L) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        verifying = false
        lastAuthFinishedMs = SystemClock.elapsedRealtime()
        if (result.resultCode == Activity.RESULT_OK) {
            authMessage = null
            unlockedForSession = true
        }
    }

    // API 16+ platform credential prompt, the fallback whenever biometrics are
    // absent, unenrolled, locked out, or dismissed.
    @Suppress("DEPRECATION")
    val launchCredential: () -> Unit = {
        if (!keyguard.isDeviceSecure) {
            // The overlay already explains this; nothing to launch.
            authMessage = "Set a device PIN, pattern, or password first."
        } else {
            val intent = keyguard.createConfirmDeviceCredentialIntent(
                "Unlock Kharcha",
                "Authenticate to view your expenses.",
            )
            if (intent == null) {
                authMessage = "Device authentication isn't available right now."
            } else {
                verifying = true
                launcher.launch(intent)
            }
        }
    }

    fun finishBiometricSuccess() {
        if (!biometricInFlight) return
        biometricInFlight = false
        biometricSignal = null
        verifying = false
        lastAuthFinishedMs = SystemClock.elapsedRealtime()
        unlockedForSession = true
    }

    fun finishBiometricFallback(errorCode: Int) {
        if (!biometricInFlight) return
        biometricInFlight = false
        biometricSignal = null
        verifying = false
        // Torn down by the system (our own cancel on dispose, or the activity
        // leaving): stay on the lock screen, the Unlock button is still there.
        if (errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED) return
        // Every other exit (lockout, no biometrics, negative button, user
        // cancel) hands over to the credential prompt so the user is never
        // stuck; the negative button's own click is idempotent with this.
        authMessage = biometricFallbackMessage(errorCode)
        launchCredential()
    }

    // Biometric first (API 28+ when enrolled), credential always. The prompt is
    // a dialog over this activity, so unlike the credential screen it needs no
    // activity-result wiring.
    val requestUnlock: () -> Unit = {
        if (!verifying) {
            authMessage = null
            val host = activity
            if (host != null &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                shouldUseBiometric(canAuthenticateBiometrics(context), Build.VERSION.SDK_INT)
            ) {
                verifying = true
                biometricInFlight = true
                val signal = CancellationSignal()
                biometricSignal = signal
                val executor = host.mainExecutor
                try {
                    BiometricPrompt.Builder(host)
                        .setTitle("Unlock Kharcha")
                        .setSubtitle("Authenticate to view your expenses.")
                        .setNegativeButton("Use PIN", executor) { _, _ ->
                            // The prompt also reports an error after this; the
                            // in-flight flag keeps the two paths idempotent.
                            if (biometricInFlight) {
                                biometricInFlight = false
                                biometricSignal = null
                                verifying = false
                                launchCredential()
                            }
                        }
                        .build()
                        .authenticate(
                            signal,
                            executor,
                            object : BiometricPrompt.AuthenticationCallback() {
                                override fun onAuthenticationSucceeded(
                                    result: BiometricPrompt.AuthenticationResult,
                                ) {
                                    finishBiometricSuccess()
                                }

                                override fun onAuthenticationError(
                                    errorCode: Int,
                                    errString: CharSequence,
                                ) {
                                    finishBiometricFallback(errorCode)
                                }

                                override fun onAuthenticationFailed() {
                                    // One non-matching sample; the prompt stays up.
                                }
                            },
                        )
                } catch (_: RuntimeException) {
                    // Some OEM builds throw while showing the dialog; never
                    // leave the user without the credential path.
                    finishBiometricFallback(BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE)
                }
            } else {
                launchCredential()
            }
        }
    }

    // Activity teardown must not let a prompt callback start the credential
    // activity after the gate is gone.
    DisposableEffect(Unit) {
        onDispose {
            biometricInFlight = false
            biometricSignal?.cancel()
            biometricSignal = null
        }
    }

    // Latest values for the lifecycle observer, which is installed once.
    val enabledNow by rememberUpdatedState(enabled == true)
    val timeoutNow by rememberUpdatedState(timeoutMs)
    val verifyingNow by rememberUpdatedState(verifying)
    val biometricInFlightNow by rememberUpdatedState(biometricInFlight)
    val lastAuthNow by rememberUpdatedState(lastAuthFinishedMs)

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (enabledNow && backgroundedAtMs == null) {
                        backgroundedAtMs = SystemClock.elapsedRealtime()
                    }
                }
                Lifecycle.Event.ON_START -> {
                    val since = backgroundedAtMs
                    backgroundedAtMs = null
                    if (since == null) return@LifecycleEventObserver
                    // The credential prompt is our own background trip: never
                    // re-lock while it is in flight or just finished. The
                    // biometric prompt is only a dialog, so a real background
                    // trip during it still counts.
                    if (verifyingNow && !biometricInFlightNow) return@LifecycleEventObserver
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastAuthNow < LOCK_AUTH_COOLDOWN_MS) return@LifecycleEventObserver
                    if (shouldLock(enabledNow, since, now, timeoutNow)) {
                        unlockedForSession = false
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val mode = lockOverlayMode(
        hydrated = enabled != null,
        enabled = enabled == true,
        unlockedForSession = unlockedForSession,
        deviceSecure = deviceSecure,
    )
    BackHandler(enabled = mode != null) { /* the gate owns back while it is up */ }

    // While the lock is armed, keep the app out of the recents thumbnail and
    // out of screenshots: the last frame before ON_STOP can show real amounts.
    // FLAG_SECURE stays set after unlocking while the lock is enabled, which
    // is the intended stronger-privacy behaviour.
    val view = LocalView.current
    LaunchedEffect(enabled) {
        val window = view.context.findActivity()?.window ?: return@LaunchedEffect
        if (enabled == true) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    if (mode == null) {
        content()
    } else {
        // The app content is not composed at all while locked, so TalkBack and
        // automation cannot read masked-behind-the-overlay semantics. Nav state
        // is saveable, so the back stack survives unlocking.
        LockScreen(
            mode = mode,
            verifying = verifying,
            message = authMessage,
            onUnlock = requestUnlock,
            onOpenSecuritySettings = { openSecuritySettings(context) },
            onContinueWithoutLock = { unlockedForSession = true },
            modifier = modifier.fillMaxSize(),
        )
    }
}

/**
 * Unwraps the activity through any ContextWrapper chain, so window flags are
 * set even when the Compose context is a themed wrapper.
 */
private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Whether the device has a secure lock screen, refreshed on every resume so it
 * follows the user back from system settings. `isDeviceSecure` is API 23;
 * minSdk is 26.
 */
@Composable
fun rememberDeviceSecure(): Boolean {
    val context = LocalContext.current
    val keyguard = remember(context) {
        context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
    }
    var deviceSecure by remember { mutableStateOf(keyguard.isDeviceSecure) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) deviceSecure = keyguard.isDeviceSecure
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return deviceSecure
}

private fun openSecuritySettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
    } catch (_: ActivityNotFoundException) {
        // Some OEM builds hide the security settings activity; stay put.
    }
}

/**
 * Whether the lock may try the biometric prompt, or
 * [BIOMETRIC_CAN_AUTHENTICATE_UNKNOWN] below API 29 where the manager
 * question does not exist (the prompt is attempted and its errors fall back
 * to credentials).
 *
 * The platform BiometricManager has no app-facing instance getter, so the
 * capability check uses public APIs: biometric hardware present AND a device
 * credential set. Enrollment is deliberately not checked here - the prompt
 * reports NO_BIOMETRICS and [biometricFallbackMessage] explains the fallback.
 */
@Suppress("DEPRECATION") // FEATURE_IRIS is the only public iris signal.
private fun canAuthenticateBiometrics(context: Context): Int {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        return BIOMETRIC_CAN_AUTHENTICATE_UNKNOWN
    }
    val pm = context.packageManager
    val hasHardware = pm.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT) ||
        pm.hasSystemFeature(PackageManager.FEATURE_FACE) ||
        pm.hasSystemFeature(PackageManager.FEATURE_IRIS)
    val keyguard = context.getSystemService(KeyguardManager::class.java)
    return if (hasHardware && keyguard?.isDeviceSecure == true) {
        BiometricManager.BIOMETRIC_SUCCESS
    } else {
        BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE
    }
}

/** Opaque full-screen card shown while the gate is up. */
@Composable
fun LockScreen(
    mode: LockOverlayMode,
    verifying: Boolean,
    message: String?,
    onUnlock: () -> Unit,
    onOpenSecuritySettings: () -> Unit,
    onContinueWithoutLock: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        KharchaCard(
            modifier = Modifier.widthIn(max = 360.dp),
            contentPadding = PaddingValues(24.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                LockGlyph()
                when (mode) {
                    LockOverlayMode.Loading -> {
                        Text(
                            text = "Loading your ledger…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                    LockOverlayMode.Locked -> {
                        Text(
                            text = "Kharcha Locked",
                            style = MaterialTheme.typography.headlineSmall,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = message ?: "Authenticate to view your expenses.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (message != null) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(24.dp))
                        KharchaPill(
                            text = if (verifying) "Unlocking…" else "Unlock",
                            selected = true,
                            selectable = true,
                            enabled = !verifying,
                            onClick = onUnlock,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    LockOverlayMode.NoCredential -> {
                        Text(
                            text = "App lock unavailable",
                            style = MaterialTheme.typography.headlineSmall,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "This device has no secure lock screen, so Kharcha cannot ask for a " +
                                "credential. Add a PIN, pattern, or password in system settings to protect it.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(24.dp))
                        KharchaPill(
                            text = "Open security settings",
                            selected = true,
                            onClick = onOpenSecuritySettings,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextButton(
                            onClick = onContinueWithoutLock,
                            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                        ) {
                            Text("Continue without lock")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LockGlyph() {
    val extra = LocalKharchaExtraColors.current
    Box(
        modifier = Modifier
            .padding(bottom = 16.dp)
            .size(56.dp)
            .clip(CircleShape)
            .background(extra.accentTint),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(io.kharcha.nativeapp.R.drawable.ic_lock),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}

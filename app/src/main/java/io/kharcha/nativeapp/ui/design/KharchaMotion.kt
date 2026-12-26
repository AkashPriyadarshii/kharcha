package io.kharcha.nativeapp.ui.design

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

/**
 * One motion + haptics taxonomy for the whole port.
 *
 * Pure tokens and decisions live at the top so they are JVM-unit-testable; the
 * composable helpers below only read platform state and forward to the Compose
 * haptic handle. No dependency is added: haptics use
 * [HapticFeedbackType.LongPress] / [HapticFeedbackType.TextHandleMove] through
 * [LocalHapticFeedback].
 */
object KharchaMotion {

    /**
     * Standard durations, ordered by feel:
     * - [Short] micro-feedback (press, selection tick)
     * - [Medium] small state change (popover, tab indicator)
     * - [Long] content change (progress, reveal)
     * - [Ambient] looping motion (skeleton shimmer)
     */
    enum class Duration(val millis: Int) {
        Short(120),
        Medium(160),
        Long(260),
        Ambient(900),
        Celebration(1400),
    }

    /** Standard curves; entrances decelerate, exits accelerate. */
    enum class Easing { Standard, Decelerate, Accelerate }

    /**
     * Duration to hand to an animation spec. Reduced motion collapses every
     * token to zero instead of swapping in a different animation.
     */
    fun durationMillis(token: Duration, reducedMotion: Boolean = false): Int =
        if (reducedMotion) 0 else token.millis

    /** Android reduced-motion signal: the animator duration scale is off. */
    fun isReducedMotion(animatorDurationScale: Float): Boolean = animatorDurationScale == 0f
}

/** Compose curve for a [KharchaMotion.Easing] token. */
val KharchaMotion.Easing.composeEasing: Easing
    get() = when (this) {
        KharchaMotion.Easing.Standard -> FastOutSlowInEasing
        KharchaMotion.Easing.Decelerate -> DecelerateCurve
        KharchaMotion.Easing.Accelerate -> FastOutLinearInEasing
    }

private val DecelerateCurve = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/** The interactions that own a haptic; screens pick one, never a raw type. */
enum class KharchaHaptic { ButtonPress, TabSwitch, DestructiveConfirm, Success }

/** Two weights only: a light tick or a heavy confirm. */
enum class HapticWeight { Light, Heavy }

/** Stable event -> weight mapping (light for taps, heavy for confirms/rewards). */
fun hapticWeight(event: KharchaHaptic): HapticWeight = when (event) {
    KharchaHaptic.ButtonPress, KharchaHaptic.TabSwitch -> HapticWeight.Light
    KharchaHaptic.DestructiveConfirm, KharchaHaptic.Success -> HapticWeight.Heavy
}

/** Preference gate: returns the event to play, or null when haptics are off. */
fun hapticDecision(enabled: Boolean, event: KharchaHaptic): KharchaHaptic? =
    if (enabled) event else null

/**
 * Haptics preference for the composition. Defaults to true so previews and
 * isolated screens behave like a fresh install; MainActivity reads the
 * persisted `prefs.hapticsEnabled` value once and provides it through
 * [KharchaHapticsProvider], which [rememberKharchaHaptics] then honours.
 */
val LocalHapticsEnabled: ProvidableCompositionLocal<Boolean> = staticCompositionLocalOf { true }

/**
 * Provides the persisted haptics preference once at the root composition, so
 * every screen's [rememberKharchaHaptics] honours it without re-reading the
 * settings store. Callers outside a provider keep the default of true.
 */
@Composable
fun KharchaHapticsProvider(enabled: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalHapticsEnabled provides enabled, content = content)
}

/** Narrow handle so call sites name an interaction, not a platform type. */
fun interface KharchaHaptics {
    fun perform(event: KharchaHaptic)
}

private fun readReducedMotion(context: Context): Boolean =
    runCatching {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        )
    }.getOrDefault(1f).let(KharchaMotion::isReducedMotion)

/** Root composition local holding the cached reduced-motion flag (no per-widget Binder IPC). */
val LocalReducedMotion: ProvidableCompositionLocal<Boolean> = staticCompositionLocalOf { false }

/** Provide reduced motion once at the root composition and refresh on ON_RESUME. */
@Composable
fun KharchaReducedMotionProvider(content: @Composable () -> Unit) {
    val context = LocalContext.current
    var reduced by remember(context) { mutableStateOf(readReducedMotion(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        reduced = readReducedMotion(context)
    }
    CompositionLocalProvider(LocalReducedMotion provides reduced, content = content)
}

/** True when the system animator duration scale is zero (reduced motion). */
@Composable
fun rememberReducedMotion(): Boolean = LocalReducedMotion.current

/**
 * Haptic handle that honours [enabled] (defaults to [LocalHapticsEnabled]).
 *
 * A caller that already holds the persisted preference can pass it directly;
 * otherwise the composition local decides.
 */
@Composable
fun rememberKharchaHaptics(
    enabled: Boolean = LocalHapticsEnabled.current,
): KharchaHaptics {
    val feedback = LocalHapticFeedback.current
    return remember(feedback, enabled) {
        KharchaHaptics { event ->
            if (hapticDecision(enabled, event) != null) {
                feedback.performHapticFeedback(
                    when (hapticWeight(event)) {
                        HapticWeight.Light -> HapticFeedbackType.TextHandleMove
                        HapticWeight.Heavy -> HapticFeedbackType.LongPress
                    },
                )
            }
        }
    }
}

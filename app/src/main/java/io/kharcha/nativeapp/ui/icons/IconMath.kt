package io.kharcha.nativeapp.ui.icons

import java.util.Locale
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure monogram/contrast math for the icon system.
 *
 * No Compose or Android types live here on purpose: the JVM unit-test source
 * set can exercise every function without an emulator.
 */
object IconMath {
    val LIGHT_INK: Int = 0xFFF4F4F6.toInt()
    val DARK_INK: Int = 0xFF111114.toInt()
    const val FALLBACK_INITIALS: String = "?"

    private const val FNV_OFFSET = 0x811C9DC5.toInt()
    private const val FNV_PRIME = 0x01000193
    private const val OPAQUE = 0xFF
    private val WHITESPACE = Regex("\\s+")

    // --- ARGB ---------------------------------------------------------------

    fun argb(alpha: Int, red: Int, green: Int, blue: Int): Int =
        ((alpha and OPAQUE) shl 24) or ((red and OPAQUE) shl 16) or
            ((green and OPAQUE) shl 8) or (blue and OPAQUE)

    fun alpha(argb: Int): Int = (argb ushr 24) and OPAQUE
    fun red(argb: Int): Int = (argb ushr 16) and OPAQUE
    fun green(argb: Int): Int = (argb ushr 8) and OPAQUE
    fun blue(argb: Int): Int = argb and OPAQUE

    /** Source-over composite of [foreground] at [alphaFraction] onto an opaque [background]. */
    fun compositeOver(foreground: Int, alphaFraction: Float, background: Int): Int {
        val effective = (alphaFraction.coerceIn(0f, 1f) * (alpha(foreground) / 255f))
        fun mix(front: Int, back: Int): Int =
            (front * effective + back * (1f - effective)).roundToInt().coerceIn(0, 255)
        return argb(
            OPAQUE,
            mix(red(foreground), red(background)),
            mix(green(foreground), green(background)),
            mix(blue(foreground), blue(background)),
        )
    }

    fun blend(from: Int, to: Int, fraction: Float): Int {
        val f = fraction.coerceIn(0f, 1f)
        fun mix(a: Int, b: Int): Int = (a + (b - a) * f).roundToInt().coerceIn(0, 255)
        return argb(OPAQUE, mix(red(from), red(to)), mix(green(from), green(to)), mix(blue(from), blue(to)))
    }

    /** Parses `#RRGGBB` or `#AARRGGBB`; returns null instead of throwing on junk. */
    fun parseHex(hex: String): Int? {
        val cleaned = hex.trim().removePrefix("#")
        if (cleaned.length != 6 && cleaned.length != 8) return null
        val value = runCatching { cleaned.toLong(16) }.getOrNull() ?: return null
        return if (cleaned.length == 6) (0xFF000000L or value).toInt() else value.toInt()
    }

    // --- WCAG contrast ------------------------------------------------------

    private fun linear(channel: Int): Double {
        val s = channel / 255.0
        return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

    fun relativeLuminance(argb: Int): Double =
        0.2126 * linear(red(argb)) + 0.7152 * linear(green(argb)) + 0.0722 * linear(blue(argb))

    fun contrastRatio(first: Int, second: Int): Double {
        val a = relativeLuminance(first)
        val b = relativeLuminance(second)
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }

    /** 14% category wash over the row surface (the reference's documented alpha). */
    fun wash(base: Int, surface: Int, alphaFraction: Float = 0.14f): Int =
        compositeOver(base, alphaFraction, surface)

    /**
     * Returns [ink] when it already clears [minRatio] against [background];
     * otherwise steps it toward white (dark background) or black (light
     * background) until the graphic 3:1 minimum holds.
     */
    fun ensureGraphicContrast(ink: Int, background: Int, minRatio: Double = 3.0): Int {
        if (contrastRatio(ink, background) >= minRatio) return ink
        val target = if (relativeLuminance(background) < 0.5) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        var candidate = ink
        repeat(64) {
            candidate = blend(candidate, target, 0.08f)
            if (contrastRatio(candidate, background) >= minRatio) return candidate
        }
        val white = 0xFFFFFFFF.toInt()
        val black = 0xFF000000.toInt()
        return if (contrastRatio(white, background) >= contrastRatio(black, background)) white else black
    }

    /** Picks the better of the two ink candidates, then enforces [minRatio]. */
    fun readableInk(
        background: Int,
        lightInk: Int = LIGHT_INK,
        darkInk: Int = DARK_INK,
        minRatio: Double = 4.5,
    ): Int {
        val preferred =
            if (contrastRatio(lightInk, background) >= contrastRatio(darkInk, background)) lightInk else darkInk
        return ensureGraphicContrast(preferred, background, minRatio)
    }

    // --- Monogram -----------------------------------------------------------

    fun normalize(name: String): String = name.trim().replace(WHITESPACE, " ").lowercase(Locale.ROOT)

    /** FNV-1a 32-bit: stable across JVMs and releases, unlike String.hashCode(). */
    fun stableHash(value: String): Int {
        var hash = FNV_OFFSET
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            hash = hash xor (byte.toInt() and OPAQUE)
            hash *= FNV_PRIME
        }
        return hash
    }

    /** Deterministic hue in [0, 360) for a merchant name; blank names get 0. */
    fun hueFor(name: String): Float {
        val normalized = normalize(name)
        if (normalized.isEmpty()) return 0f
        val unsigned = stableHash(normalized).toLong() and 0xFFFF_FFFFL
        return (unsigned % 360L).toFloat()
    }

    /**
     * 1-2 letter monogram: initials of the first two meaningful words, else
     * the first two alphanumerics of a single word, else "?".
     */
    fun initials(name: String): String {
        val cleaned = name.trim().replace(WHITESPACE, " ")
        if (cleaned.isEmpty()) return FALLBACK_INITIALS
        val words = cleaned.split(' ').filter { word -> word.any { it.isLetterOrDigit() } }
        if (words.isEmpty()) return FALLBACK_INITIALS
        if (words.size == 1) {
            val alphanumeric = words[0].filter { it.isLetterOrDigit() }
            return (alphanumeric.take(2).ifEmpty { words[0].take(2) }).uppercase(Locale.ROOT)
        }
        val first = words[0].first { it.isLetterOrDigit() }
        val second = words[1].first { it.isLetterOrDigit() }
        return "$first$second".uppercase(Locale.ROOT)
    }

    fun hslToArgb(hue: Float, saturation: Float, lightness: Float): Int {
        val h = (((hue % 360f) + 360f) % 360f) / 360f
        val s = saturation.coerceIn(0f, 1f)
        val l = lightness.coerceIn(0f, 1f)
        if (s == 0f) {
            val gray = (l * 255f).roundToInt().coerceIn(0, 255)
            return argb(OPAQUE, gray, gray, gray)
        }
        val q = if (l < 0.5f) l * (1f + s) else l + s - l * s
        val p = 2f * l - q
        fun hueToRgb(raw: Float): Float {
            var t = raw
            if (t < 0f) t += 1f
            if (t > 1f) t -= 1f
            return when {
                t < 1f / 6f -> p + (q - p) * 6f * t
                t < 0.5f -> q
                t < 2f / 3f -> p + (q - p) * (2f / 3f - t) * 6f
                else -> p
            }
        }
        fun channel(value: Float): Int = (value * 255f).roundToInt().coerceIn(0, 255)
        return argb(OPAQUE, channel(hueToRgb(h + 1f / 3f)), channel(hueToRgb(h)), channel(hueToRgb(h - 1f / 3f)))
    }

    /** Solid avatar backdrop: neutral for blank names, deterministic hue otherwise. */
    fun avatarBackground(name: String): Int {
        val normalized = normalize(name)
        if (normalized.isEmpty()) return 0xFF3F3F46.toInt()
        return hslToArgb(hueFor(normalized), 0.55f, 0.34f)
    }

    fun avatarTone(name: String): AvatarTone {
        val background = avatarBackground(name)
        return AvatarTone(background = background, ink = readableInk(background, minRatio = 4.5))
    }
}

/** Resolved colours for a merchant monogram. */
data class AvatarTone(val background: Int, val ink: Int)

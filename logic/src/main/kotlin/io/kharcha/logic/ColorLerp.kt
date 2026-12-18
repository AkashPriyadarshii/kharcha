package io.kharcha.logic

import kotlin.math.floor

/**
 * Port of `kharcha/src/utils/colorLerp.ts`. Pure; the JS theme-object
 * parameter is unbundled into the three hex strings actually read.
 * Rounding matches JS `Math.round` (half-up for these non-negative
 * channels) via floor(x + 0.5) — Kotlin `round()` ties-to-even differs.
 */
object ColorLerp {

    private fun hexToRgb(hex: String): Triple<Int, Int, Int> {
        val num = hex.removePrefix("#").toInt(16)
        return Triple((num shr 16) and 255, (num shr 8) and 255, num and 255)
    }

    private fun jsRound(x: Double): Int = floor(x + 0.5).toInt()

    fun lerpHex(a: String, b: String, t: Double): String {
        val safeT = if (t.isNaN()) 0.0 else t
        val clamped = safeT.coerceIn(0.0, 1.0)
        val (r1, g1, b1) = hexToRgb(a)
        val (r2, g2, b2) = hexToRgb(b)
        val r = jsRound(r1 + (r2 - r1) * clamped)
        val g = jsRound(g1 + (g2 - g1) * clamped)
        val bl = jsRound(b1 + (b2 - b1) * clamped)
        return "#%06x".format((r shl 16) or (g shl 8) or bl)
    }

    fun budgetBarColor(
        pct: Double,
        overBudget: Boolean,
        accent: String,
        warn: String,
        spendOver: String,
    ): String {
        if (overBudget || pct >= 100) return spendOver
        val safePct = if (pct.isFinite()) pct else 0.0
        if (safePct <= 70) return accent
        if (safePct <= 90) return lerpHex(accent, warn, (safePct - 70) / 20)
        return lerpHex(warn, spendOver, (safePct - 90) / 10)
    }
}

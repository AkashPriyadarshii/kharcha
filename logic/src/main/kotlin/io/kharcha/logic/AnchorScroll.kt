package io.kharcha.logic

import java.util.Locale

/**
 * Pure offset decision for the merged /profile screen's pending-anchor
 * scroll: given the layout measurements registered so far and a requested
 * anchor id, where (if anywhere) the single ScrollView should jump.
 *
 * Port of `src/utils/anchorScroll.ts`. [offsets] holds values registered by
 * `onLayout` sites; RN measurements are numbers, so values stay [Double].
 * [sectionId] is `unknown` in JS and stays [Any?] here: non-strings (including
 * null/`undefined`) degrade to `null` = no scroll. 'appearance' is nested
 * inside the Preferences card, so it resolves only when both the card base
 * ('preferences-card') and the picker's relative offset
 * ('appearance-relative') have landed; until then it stays pending (`null`)
 * and registration re-asks. JS `trim`/`toLowerCase` are matched with
 * [JsCompat.trimJs] and [Locale.ROOT].
 */
fun resolveAnchorOffset(offsets: Map<String, Double>, sectionId: Any?): Double? {
    if (sectionId !is String) return null
    val trimmed = JsCompat.trimJs(sectionId)
    if (trimmed.isEmpty()) return null
    val id = trimmed.lowercase(Locale.ROOT)
    if (id == "appearance") {
        val base = offsets["preferences-card"]
        val relative = offsets["appearance-relative"]
        // Absent key == JS `undefined` (Map<String, Double> cannot hold null).
        return if (base == null || relative == null) null else base + relative
    }
    return offsets[id]
}

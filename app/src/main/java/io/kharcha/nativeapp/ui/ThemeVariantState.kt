package io.kharcha.nativeapp.ui

import io.kharcha.nativeapp.theme.KharchaAccent

/**
 * Pure appearance-variant decisions shared by MainActivity, the Profile
 * picker and the store. No Android or Compose runtime types, so every rule
 * here is unit-testable on the JVM.
 */

/** Accent choices in display order; Emerald (the original accent) comes first. */
val ACCENT_OPTIONS: List<KharchaAccent> = KharchaAccent.entries

/**
 * Stored wire value -> accent. A missing or unknown value falls back to
 * Emerald instead of crashing, the same sanitizer contract the other
 * settings-backed stores use.
 */
fun parseAccent(raw: String?): KharchaAccent =
    ACCENT_OPTIONS.firstOrNull { it.wire == raw } ?: KharchaAccent.Emerald

/** Picker labels, index-aligned with [ACCENT_OPTIONS]. */
fun accentLabels(): List<String> = ACCENT_OPTIONS.map { it.label }

/**
 * AMOLED is a dark-mode modifier only: the stored flag is ignored while the
 * resolved theme is light, so a persisted `true` never blackens Paper
 * Alabaster.
 */
fun resolveAmoled(darkTheme: Boolean, amoled: Boolean): Boolean = darkTheme && amoled

/** Spoken label for an accent pill, so selection is announced, not just tinted. */
fun accentDescription(accent: KharchaAccent, selected: Boolean): String =
    if (selected) "${accent.label}, selected" else accent.label

/** One avatar glyph plus the spoken name used by the picker and the tile. */
data class ProfileGlyphOption(val glyph: String, val label: String)

/**
 * Avatar glyphs in display order. Every glyph is a single UTF-16 code unit:
 * [KharchaInitialTile] renders `take(1)`, so an emoji surrogate pair would be
 * split in half. The rupee sign and the symbols are all BMP characters.
 */
val PROFILE_GLYPHS: List<ProfileGlyphOption> = listOf(
    ProfileGlyphOption("K", "Kharcha"),
    ProfileGlyphOption("₹", "Rupee"),
    ProfileGlyphOption("★", "Star"),
    ProfileGlyphOption("◆", "Diamond"),
    ProfileGlyphOption("✦", "Sparkle"),
    ProfileGlyphOption("☾", "Moon"),
    ProfileGlyphOption("☀", "Sun"),
    ProfileGlyphOption("⚡", "Bolt"),
    ProfileGlyphOption("☘", "Leaf"),
    ProfileGlyphOption("♞", "Knight"),
    ProfileGlyphOption("☕", "Coffee"),
    ProfileGlyphOption("☂", "Umbrella"),
    ProfileGlyphOption("☯", "Balance"),
    ProfileGlyphOption("⚑", "Flag"),
    ProfileGlyphOption("♥", "Heart"),
    ProfileGlyphOption("☷", "Lines"),
)

/** The first option: what a missing or unknown stored value renders. */
const val DEFAULT_PROFILE_GLYPH = "K"

/** Stored value -> known glyph, or the default when absent/unknown. */
fun parseProfileGlyph(raw: String?): String =
    PROFILE_GLYPHS.firstOrNull { it.glyph == raw }?.glyph ?: DEFAULT_PROFILE_GLYPH

/** Spoken name for a glyph; unknown glyphs fall back to the default's name. */
fun profileGlyphLabel(glyph: String): String =
    PROFILE_GLYPHS.firstOrNull { it.glyph == glyph }?.label
        ?: PROFILE_GLYPHS.first { it.glyph == DEFAULT_PROFILE_GLYPH }.label

/**
 * Glyph as rendered, never as stored: the text-presentation selector keeps
 * symbol glyphs monochrome (no emoji coloring), matching the app's one-accent
 * rule. Persisted values stay [ProfileGlyphOption.glyph] unchanged.
 */
fun profileGlyphDisplay(glyph: String): String = "$glyph\uFE0E"

/** Spoken label for a glyph pill, so selection is announced, not just tinted. */
fun profileGlyphDescription(glyph: String, selected: Boolean): String =
    if (selected) "${profileGlyphLabel(glyph)}, selected" else profileGlyphLabel(glyph)

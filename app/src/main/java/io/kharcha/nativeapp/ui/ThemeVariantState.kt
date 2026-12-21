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

package io.kharcha.nativeapp.ui

/**
 * Error copy that never repeats itself.
 *
 * Screens show a human title plus the raw error detail. When the detail only
 * restates the title (same sentence, maybe different punctuation or case), the
 * user learns nothing from seeing it twice - swap in an actionable hint.
 * Any distinct detail is kept verbatim: errors are never swallowed.
 */
fun errorSubtitle(title: String, error: String?): String {
    val detail = error?.trim().orEmpty()
    if (detail.isEmpty()) return "Pull to refresh to try again."
    val normalized = { s: String -> s.trim().trimEnd('.').lowercase() }
    return if (normalized(detail) == normalized(title)) {
        "Pull to refresh to try again."
    } else {
        detail
    }
}

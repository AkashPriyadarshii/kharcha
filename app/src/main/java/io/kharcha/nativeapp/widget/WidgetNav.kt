package io.kharcha.nativeapp.widget

/**
 * Where a widget tap should land, carried as an intent extra
 * ([EXTRA_WIDGET_TARGET]) on the MainActivity intent.
 *
 * Pure (no Android imports): the providers write [extraValue] onto the
 * PendingIntent, MainActivity resolves it back with [fromExtra], and
 * [requestCode] keeps the three PendingIntents distinct so FLAG_UPDATE_CURRENT
 * cannot overwrite one widget's extras with another's.
 */
const val EXTRA_WIDGET_TARGET: String = "io.kharcha.nativeapp.extra.WIDGET_TARGET"

enum class WidgetTarget(val extraValue: String, val requestCode: Int) {
    /** Summary widget -> Insights. */
    SUMMARY("insights", 10),

    /** Recent widget -> Ledger. */
    RECENT("ledger", 11),

    /** Quick-add widget -> the quick-add sheet. */
    QUICK_ADD("quick-add", 12),
    ;

    companion object {
        /** Unknown or absent extras resolve to null (plain app launch). */
        fun fromExtra(raw: String?): WidgetTarget? =
            values().firstOrNull { it.extraValue == raw }
    }
}

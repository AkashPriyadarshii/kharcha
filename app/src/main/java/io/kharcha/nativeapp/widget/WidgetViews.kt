package io.kharcha.nativeapp.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import io.kharcha.nativeapp.MainActivity
import io.kharcha.nativeapp.R

/**
 * RemoteViews builders for the three widgets.
 *
 * RemoteViews only supports a small view set (TextView/ImageView/ProgressBar
 * inside Linear/Frame layouts) and no Compose, so every widget is a plain XML
 * layout whose texts are pushed from here.
 *
 * Budget meter: a horizontal [android.widget.ProgressBar] rather than a ring.
 * A circular determinate ring needs a rotate+ring layer-list with useLevel,
 * which cannot be verified without rendering; the horizontal bar is the
 * documented, reliable RemoteViews choice (the task allows either).
 */
object WidgetViews {

    // Distinct request codes so the three widgets never overwrite each other's
    // PendingIntent extras when FLAG_UPDATE_CURRENT is used.
    private const val RC_SUMMARY = 10
    private const val RC_RECENT = 11
    private const val RC_QUICK_ADD = 12

    fun summary(context: Context, state: SummaryWidgetState, stealth: Boolean): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_summary).apply {
            setTextViewText(R.id.widget_summary_today, todaySpendText(state, stealth))
            setTextViewText(R.id.widget_summary_budget, summaryBudgetText(state, stealth))
            setProgressBar(
                R.id.widget_summary_bar,
                100,
                if (state.hasBudget) state.budgetPercent else 0,
                false,
            )
            setOnClickPendingIntent(R.id.widget_summary_root, openApp(context, RC_SUMMARY))
        }

    fun recent(context: Context, rows: List<WidgetTx>, stealth: Boolean): RemoteViews {
        val visible = rows.take(RECENT_WIDGET_LIMIT)
        return RemoteViews(context.packageName, R.layout.widget_recent).apply {
            for ((index, slots) in RECENT_SLOTS.withIndex()) {
                val tx = visible.getOrNull(index)
                if (tx == null) {
                    setViewVisibility(slots.container, View.GONE)
                } else {
                    setViewVisibility(slots.container, View.VISIBLE)
                    setTextViewText(slots.merchant, recentMerchant(tx))
                    setTextViewText(slots.amount, recentAmountText(tx, stealth))
                }
            }
            setViewVisibility(R.id.widget_recent_empty, if (visible.isEmpty()) View.VISIBLE else View.GONE)
            setOnClickPendingIntent(R.id.widget_recent_root, openApp(context, RC_RECENT))
        }
    }

    fun quickAdd(context: Context): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_quick_add).apply {
            setOnClickPendingIntent(R.id.widget_quick_add_root, openApp(context, RC_QUICK_ADD))
        }

    private data class RowSlots(val container: Int, val merchant: Int, val amount: Int)

    private val RECENT_SLOTS = listOf(
        RowSlots(R.id.widget_recent_row1, R.id.widget_recent_row1_merchant, R.id.widget_recent_row1_amount),
        RowSlots(R.id.widget_recent_row2, R.id.widget_recent_row2_merchant, R.id.widget_recent_row2_amount),
        RowSlots(R.id.widget_recent_row3, R.id.widget_recent_row3_merchant, R.id.widget_recent_row3_amount),
    )

    /**
     * Opens the app. MainActivity handles only ACTION_SEND (share intake) and
     * has no deep-link/extras handling, so a widget tap cannot target a screen
     * yet - it launches the app like the launcher icon (the Quick Settings
     * tile does the same). Adding a nav extra here would be dead code.
     */
    private fun openApp(context: Context, requestCode: Int): PendingIntent {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent(context, MainActivity::class.java)
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context,
            requestCode,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

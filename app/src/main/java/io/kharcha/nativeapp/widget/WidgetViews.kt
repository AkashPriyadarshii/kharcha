package io.kharcha.nativeapp.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import io.kharcha.nativeapp.MainActivity
import io.kharcha.nativeapp.R

/**
 * RemoteViews builders for the five widgets.
 *
 * RemoteViews only supports a small view set (TextView/ImageView/ProgressBar
 * inside Linear/Frame layouts) and no Compose, so every widget is a plain XML
 * layout whose texts are pushed from here.
 *
 * Budget meters: the summary uses a horizontal [android.widget.ProgressBar];
 * the ring widget drives the same ProgressBar over a ring-shaped layer-list
 * (`widget_ring_progress`), where a level-driven ring shape draws the arc. No
 * custom drawing exists in RemoteViews, so a ring shape is the honest circular
 * option; it is not render-verified here (no Gradle/emulator), the horizontal
 * fallback is one drawable swap away.
 *
 * Taps reuse MainActivity's existing destinations (the two widgets have no new
 * screen): budget ring -> [WidgetTarget.SUMMARY] (Insights), next bills ->
 * [WidgetTarget.RECENT] (Ledger).
 */
object WidgetViews {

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
            setOnClickPendingIntent(R.id.widget_summary_root, openApp(context, WidgetTarget.SUMMARY))
        }

    fun budgetRing(context: Context, state: SummaryWidgetState, stealth: Boolean): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_budget_ring).apply {
            setTextViewText(R.id.widget_budget_ring_percent, ringPercentText(state.budgetPercent, stealth))
            setTextViewText(R.id.widget_budget_ring_caption, budgetRingCaption(state.budget, stealth))
            setProgressBar(
                R.id.widget_budget_ring_bar,
                100,
                if (state.hasBudget) state.budgetPercent else 0,
                false,
            )
            setOnClickPendingIntent(R.id.widget_budget_ring_root, openApp(context, WidgetTarget.SUMMARY))
        }

    fun nextBills(context: Context, bills: List<WidgetBill>, stealth: Boolean): RemoteViews {
        val visible = bills.take(NEXT_BILLS_WIDGET_LIMIT)
        return RemoteViews(context.packageName, R.layout.widget_next_bills).apply {
            for ((index, slots) in BILL_SLOTS.withIndex()) {
                val bill = visible.getOrNull(index)
                if (bill == null) {
                    setViewVisibility(slots.container, View.GONE)
                } else {
                    setViewVisibility(slots.container, View.VISIBLE)
                    setTextViewText(slots.name, bill.merchant)
                    setTextViewText(slots.due, bill.dueLabel)
                    setTextViewText(slots.amount, widgetAmount(bill.amountPaise, stealth))
                }
            }
            setViewVisibility(
                R.id.widget_next_bills_empty,
                if (visible.isEmpty()) View.VISIBLE else View.GONE,
            )
            setOnClickPendingIntent(R.id.widget_next_bills_root, openApp(context, WidgetTarget.RECENT))
        }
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
            setOnClickPendingIntent(R.id.widget_recent_root, openApp(context, WidgetTarget.RECENT))
        }
    }

    fun quickAdd(context: Context): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_quick_add).apply {
            setOnClickPendingIntent(R.id.widget_quick_add_root, openApp(context, WidgetTarget.QUICK_ADD))
        }

    private data class RowSlots(val container: Int, val merchant: Int, val amount: Int)

    private val RECENT_SLOTS = listOf(
        RowSlots(R.id.widget_recent_row1, R.id.widget_recent_row1_merchant, R.id.widget_recent_row1_amount),
        RowSlots(R.id.widget_recent_row2, R.id.widget_recent_row2_merchant, R.id.widget_recent_row2_amount),
        RowSlots(R.id.widget_recent_row3, R.id.widget_recent_row3_merchant, R.id.widget_recent_row3_amount),
    )

    private data class BillSlots(val container: Int, val name: Int, val due: Int, val amount: Int)

    private val BILL_SLOTS = listOf(
        BillSlots(
            R.id.widget_next_bills_row1,
            R.id.widget_next_bills_row1_name,
            R.id.widget_next_bills_row1_due,
            R.id.widget_next_bills_row1_amount,
        ),
        BillSlots(
            R.id.widget_next_bills_row2,
            R.id.widget_next_bills_row2_name,
            R.id.widget_next_bills_row2_due,
            R.id.widget_next_bills_row2_amount,
        ),
        BillSlots(
            R.id.widget_next_bills_row3,
            R.id.widget_next_bills_row3_name,
            R.id.widget_next_bills_row3_due,
            R.id.widget_next_bills_row3_amount,
        ),
    )

    /**
     * Opens the app with the tap's destination attached. MainActivity resolves
     * [EXTRA_WIDGET_TARGET] and hosts the matching screen; the distinct
     * [WidgetTarget.requestCode] per widget keeps the PendingIntents (and their
     * extras) from overwriting each other.
     */
    private fun openApp(context: Context, target: WidgetTarget): PendingIntent {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent(context, MainActivity::class.java)
        launch.putExtra(EXTRA_WIDGET_TARGET, target.extraValue)
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context,
            target.requestCode,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

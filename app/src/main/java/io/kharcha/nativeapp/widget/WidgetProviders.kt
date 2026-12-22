package io.kharcha.nativeapp.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle

/**
 * Shared provider behaviour: broadcasts never render inline - they schedule the
 * single [WidgetUpdateWorker] pass, which reads data off the main thread and
 * updates every instance of every widget.
 */
abstract class KharchaWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        WidgetScheduling.refreshNow(context)
    }

    override fun onEnabled(context: Context) {
        WidgetScheduling.ensurePeriodic(context)
        WidgetScheduling.refreshNow(context)
    }

    override fun onDisabled(context: Context) {
        WidgetScheduling.cancelPeriodicIfNone(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        WidgetScheduling.refreshNow(context)
    }
}

class SpendingSummaryWidgetProvider : KharchaWidgetProvider()

class RecentTransactionsWidgetProvider : KharchaWidgetProvider()

class QuickAddWidgetProvider : KharchaWidgetProvider()

class BudgetRingWidgetProvider : KharchaWidgetProvider()

class NextBillsWidgetProvider : KharchaWidgetProvider()

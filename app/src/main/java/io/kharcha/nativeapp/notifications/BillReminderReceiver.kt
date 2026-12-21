package io.kharcha.nativeapp.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import io.kharcha.data.SettingsStore
import io.kharcha.nativeapp.ui.PlanStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Action receiver for bill-reminder notifications.
 *
 * "Mark paid" writes through the same [PlanStore.markBillPaid] path the Plan
 * screen uses, then clears the posted notification. Only tracked bills carry
 * the action (card dues have no paid path in the Plan store), so the bill id in
 * the intent is always a tracked-bill id.
 */
class BillReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BillReminderNotificationState.ACTION_MARK_PAID) return
        val billId = intent.getStringExtra(BillReminderNotificationState.EXTRA_BILL_ID) ?: return
        val reminderId = intent.getStringExtra(BillReminderNotificationState.EXTRA_REMINDER_ID)
        val notificationId = intent.getIntExtra(
            BillReminderNotificationState.EXTRA_NOTIFICATION_ID,
            BillReminderNotificationState.notificationIdFor(reminderId.orEmpty()),
        )
        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                PlanStore(SettingsStore(appContext)).markBillPaid(billId, System.currentTimeMillis())
                NotificationManagerCompat.from(appContext).cancel(notificationId)
            } finally {
                pending.finish()
            }
        }
    }
}

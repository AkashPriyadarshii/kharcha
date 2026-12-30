package io.kharcha.nativeapp.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import io.kharcha.data.KharchaRepositoryImpl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Handles local quick actions on transaction-logged notifications.
 * "Not an expense" soft-deletes the row and notifies active UI observers.
 */
class TransactionAlertReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TransactionAlertNotifications.ACTION_NOT_EXPENSE) return
        val txId = intent.getLongExtra(TransactionAlertNotifications.EXTRA_TX_ID, -1L)
        if (txId <= 0L) return
        val notificationId = intent.getIntExtra(TransactionAlertNotifications.EXTRA_NOTIFICATION_ID, 0)
        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                KharchaRepositoryImpl(appContext).softDelete(txId)
                if (notificationId != 0) {
                    NotificationManagerCompat.from(appContext).cancel(notificationId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("TxAlertReceiver", "Failed to handle notification action for tx $txId", e)
            } finally {
                pending.finish()
            }
        }
    }
}

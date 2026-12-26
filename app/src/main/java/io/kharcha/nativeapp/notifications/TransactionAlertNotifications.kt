package io.kharcha.nativeapp.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.kharcha.data.SettingsStore
import io.kharcha.engine.StoredTransaction
import io.kharcha.logic.Money
import io.kharcha.nativeapp.MainActivity
import io.kharcha.nativeapp.R
import io.kharcha.nativeapp.ui.PrivacyStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * Local transaction-logged notification posted when realtime SMS or bank
 * notification capture inserts a new row. Strictly offline — no FCM/push.
 *
 * Respects runtime POST_NOTIFICATIONS, notification channel state, and
 * [PrivacyStore] stealth mode (hides merchant and amount on lock screen).
 */
object TransactionAlertNotifications {
    const val CHANNEL_ID = "transactions-logged"
    const val CHANNEL_NAME = "Transactions logged"
    const val ACTION_NOT_EXPENSE = "io.kharcha.nativeapp.action.NOT_AN_EXPENSE"
    const val EXTRA_TX_ID = "tx_id"
    const val EXTRA_NOTIFICATION_ID = "notification_id"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Alerts when an SMS or bank alert is parsed and logged"
            enableLights(true)
            lightColor = Color.parseColor("#22C58B")
        }
        mgr.createNotificationChannel(channel)
    }

    // Fail closed: keep notifications masked until KharchaApp loads the persisted preference.
    @Volatile
    private var cachedStealth: Boolean = true

    fun updateCachedStealth(enabled: Boolean) {
        cachedStealth = enabled
    }

    fun post(context: Context, tx: StoredTransaction) {
        val appContext = context.applicationContext
        val compat = NotificationManagerCompat.from(appContext)
        if (!compat.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        ensureChannel(appContext)

        val stealth = cachedStealth

        val notificationId = ((tx.id xor (tx.id ushr 32)).toInt() and Int.MAX_VALUE)
            .let { if (it == 0) 1001 else it }

        val title = if (stealth) {
            "Transaction logged"
        } else {
            val sign = if (tx.isIncome) "+" else "-"
            "$sign${Money.formatPaise(tx.amountPaise)} · ${tx.merchant}"
        }
        val body = when {
            stealth -> "New activity captured on-device."
            tx.needsReview -> "Needs review · Tap to categorize"
            else -> "${tx.category} · Logged automatically"
        }

        val openIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            appContext,
            notificationId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notExpenseIntent = Intent(appContext, TransactionAlertReceiver::class.java).apply {
            action = ACTION_NOT_EXPENSE
            putExtra(EXTRA_TX_ID, tx.id)
            putExtra(EXTRA_NOTIFICATION_ID, notificationId)
        }
        val notExpensePending = PendingIntent.getBroadcast(
            appContext,
            notificationId + 1,
            notExpenseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_lock)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(
                if (stealth) NotificationCompat.VISIBILITY_PRIVATE else NotificationCompat.VISIBILITY_PUBLIC,
            )
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .addAction(0, "Not an expense", notExpensePending)
            .build()

        runCatching { compat.notify(notificationId, notification) }
    }
}

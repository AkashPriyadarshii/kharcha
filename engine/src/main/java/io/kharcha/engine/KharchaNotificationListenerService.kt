package io.kharcha.engine

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class KharchaNotificationListenerService : NotificationListenerService() {

    companion object {
        private const val TAG = "KharchaNotifListener"
        private val executor: ExecutorService = Executors.newSingleThreadExecutor()
        private const val MAX_REPLAY_ACTIVE_NOTIFICATIONS = 50
        internal val OTP_REGEX = Regex(
            """\b(otp|one[- ]time(?:\s+password|\s+passcode)?|verification\s+code|auth(?:entication)?\s+code|cvv|mpin|tpin)\b""",
            RegexOption.IGNORE_CASE
        )

        val DEFAULT_UPI_PACKAGES = setOf(
            "com.google.android.apps.nbu.paisa.user",
            "com.phonepe.app",
            "net.one97.paytm",
            "in.org.npci.upiapp",
            "in.amazon.mShop.android.shopping",
            "com.dreamplug.androidapp",
            "com.sbi.lotusintouch",
            "com.sbi.upi",
            "com.csam.icici.bank.imobile",
            "com.snapwork.hdfc",
            "com.hdfcbank.payzapp",
            "com.naviapp",
            "money.jupiter",
            "com.epifi.paisa",
            "indwin.c3.shareapp",
            "in.gokiwi.kiwitpap",
            "com.axis.mobile",
            "com.upi.axispay",
            "com.kotak.bank.mobile",
            "com.kotak811mobilebankingapp.instantsavingsupiscanandpayrecharge",
            "com.idfcfirstbank.optimus",
            "com.tatadigital.tcp",
            "money.super.payments"
        )

        @Volatile
        private var bound: Boolean = false

        fun isBound(): Boolean = bound

        internal fun setBound(value: Boolean) {
            bound = value
        }

        fun listenerComponentName(ctx: Context): ComponentName =
            ComponentName(ctx, KharchaNotificationListenerService::class.java)

        fun isListenerEnabled(ctx: Context): Boolean =
            NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

        fun requestListenerRebind(ctx: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                NotificationListenerService.requestRebind(listenerComponentName(ctx))
            }
        }

        fun toggleListenerComponent(ctx: Context) {
            val component = listenerComponentName(ctx)
            val pm = ctx.packageManager
            runCatching {
                pm.setComponentEnabledSetting(
                    component,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
                pm.setComponentEnabledSetting(
                    component,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
            }.onFailure { e ->
                Log.e(TAG, "Component toggle rebind failed", e)
            }
        }

        /**
         * Recovery ladder for OEMs that unbind the listener after updates,
         * swipe-from-recents, or reboot: requestRebind first, then the
         * component-toggle fallback when the system ignores the rebind.
         * [immediateToggle] is used at boot, where a delayed check may
         * never run because the process can be killed after onReceive.
         */
        private val mainHandler = Handler(Looper.getMainLooper())

        @Volatile
        private var recoveryCtx: Context? = null

        private val toggleCheck = Runnable {
            val appCtx = recoveryCtx
            if (appCtx != null && !bound && isListenerEnabled(appCtx)) {
                toggleListenerComponent(appCtx)
            }
        }

        fun recoverListener(ctx: Context, immediateToggle: Boolean = false) {
            if (bound || !isListenerEnabled(ctx)) return
            requestListenerRebind(ctx)
            if (immediateToggle) {
                toggleListenerComponent(ctx)
            } else {
                // Dedupe: repeated foreground calls replace the pending check
                // instead of stacking toggles. Application context avoids leaking
                // the caller's (React) context beyond the delay.
                recoveryCtx = ctx.applicationContext
                mainHandler.removeCallbacks(toggleCheck)
                mainHandler.postDelayed(toggleCheck, 1500L)
            }
        }
    }

    private val hideLock = Any()

    override fun onListenerConnected() {
        setBound(true)
        super.onListenerConnected()
        KharchaCapturePipeline.setOnCapturedListener {
            executor.execute { rescanActive() }
        }
        executor.execute {
            rescanActive()
            replayMissedNotifications()
        }
    }

    override fun onListenerDisconnected() {
        setBound(false)
        KharchaCapturePipeline.setOnCapturedListener(null)
        super.onListenerDisconnected()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            requestRebind(ComponentName(this, KharchaNotificationListenerService::class.java))
        }
    }

    override fun onDestroy() {
        setBound(false)
        KharchaCapturePipeline.setOnCapturedListener(null)
        super.onDestroy()
    }

    private fun rescanActive() {
        val active = runCatching { activeNotifications }.getOrNull() ?: return
        active.forEach { tryHideIfAlerted(it) }
    }

    /**
     * Recover posts made while unbound. Scan only the 50 most recently
     * posted active notifications; existing package/OTP filters, transaction
     * content_hash dedupe, and unrecognized-inbox dedupe make replay safe.
     * One unreadable notification never stops later items or listener hiding.
     */
    private fun replayMissedNotifications() {
        val active = runCatching { activeNotifications?.toList()?.filterNotNull().orEmpty() }.getOrNull() ?: return
        active.sortedByDescending { it.postTime }
            .take(MAX_REPLAY_ACTIVE_NOTIFICATIONS)
            .forEach { sbn ->
                try {
                    ingestNotification(sbn)
                } catch (e: Exception) {
                    Log.e(TAG, "Couldn't replay active notification", e)
                }
            }
    }

    private fun tryHideIfAlerted(sbn: StatusBarNotification) {
        try {
            hideIfAlerted(sbn)
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't check SMS app alert", e)
        }
    }

    /**
     * Dismisses the default SMS app's notification only when it contains a single,
     * non-OTP message that matches a bank transaction already captured by Kharcha.
     */
    private fun hideIfAlerted(sbn: StatusBarNotification) {
        if (KharchaCapturePipeline.isCapturedSmsEmpty(SystemClock.elapsedRealtime())) return
        if (!sbn.isClearable || (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        val defaultSmsPkg = Telephony.Sms.getDefaultSmsPackage(this) ?: return
        if (sbn.packageName != defaultSmsPkg) return

        synchronized(hideLock) {
            // Re-read right before cancelling in case the SMS app appended an OTP or
            // another message under the same notification key.
            val current = getActiveNotifications(arrayOf(sbn.key))?.firstOrNull() ?: return
            if (!current.isClearable || (current.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
            val messages = smsAlertMessages(current.notification) ?: return
            val used = KharchaCapturePipeline.matchCapturedSms(messages, SystemClock.elapsedRealtime()) ?: return
            KharchaCapturePipeline.consumeCapturedSms(used)
            Log.d(TAG, "Suppressing redundant default SMS app alert for captured bank transaction")
            cancelNotification(current.key)
        }
    }

    /**
     * Returns the single message text from a non-group MessagingStyle notification,
     * or null if the notification is multi-message, at retention capacity, unstructured,
     * or contains OTP/verification keywords.
     */
    private fun smsAlertMessages(notification: Notification): List<CharSequence?>? {
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification) ?: return null
        if (style.isGroupConversation) return null
        if (style.messages.size >= NotificationCompat.MessagingStyle.MAXIMUM_RETAINED_MESSAGES) return null
        if (style.messages.size != 1) return null
        val text = style.messages.first().text?.toString()?.trim().orEmpty()
        if (text.isEmpty() || OTP_REGEX.containsMatchIn(text)) return null
        return listOf(text)
    }

    /** Shared live + replay filter and ingest path for allowlisted UPI posts. */
    private fun ingestNotification(sbn: StatusBarNotification) {
        val notification = sbn.notification ?: return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return
        if (pkg !in DEFAULT_UPI_PACKAGES) return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val ticker = notification.tickerText?.toString().orEmpty()
        val combined = mergeNotificationText(title, text, bigText, ticker)
        if (combined.isEmpty()) return
        if (KharchaCapturePipeline.isAndroidRedactedContent(combined)) {
            // Android 15 can hide OTP-bearing content from untrusted listeners.
            // Never log, insert, or queue the replacement/original body.
            Log.d(TAG, "Skipping Android-redacted sensitive notification; not queued")
            return
        }
        if (OTP_REGEX.containsMatchIn(combined)) return

        // pkg is an Android package name from DEFAULT_UPI_PACKAGES, not a DLT
        // sender ID: skip the sender-trust gate applied to SMS/provider drains.
        try {
            KharchaCapturePipeline.ingestLive(applicationContext, combined, pkg, sbn.postTime, isPackageSender = true)
        } catch (_: Exception) {
            // K5: queue log-free; never log the notification body.
            KharchaCapturePipeline.queueRealtimeError(applicationContext, combined, pkg, sbn.postTime)
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn?.notification ?: return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return

        val defaultSmsPkg = Telephony.Sms.getDefaultSmsPackage(this)
        if (pkg == defaultSmsPkg) {
            executor.execute { tryHideIfAlerted(sbn) }
        }

        val posted = sbn
        executor.execute {
            try {
                ingestNotification(posted)
            } catch (_: Exception) {
                // K5: extraction failures land here before ingestNotification's
                // own guard sees a body; re-extract best-effort for the queue.
                val fallbackBody = runCatching {
                    val extras = posted.notification?.extras
                    listOf(
                        extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty(),
                        extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
                    ).filter { it.isNotEmpty() }.joinToString(" · ")
                }.getOrDefault("")
                KharchaCapturePipeline.queueRealtimeError(
                    applicationContext, fallbackBody, posted.packageName ?: "", posted.postTime
                )
            }
        }
    }
}

/** Pure notification text merger (title + text + bigText, ticker fallback) safe for JVM unit tests. */
fun mergeNotificationText(
    title: String,
    text: String,
    bigText: String,
    ticker: String
): String {
    val t = title.trim()
    val body = text.trim()
    val big = bigText.trim()
    val tick = ticker.trim()
    val parts = mutableListOf<String>()
    if (t.isNotEmpty()) parts += t
    if (body.isNotEmpty()) parts += body
    if (big.isNotEmpty() && !big.equals(body, ignoreCase = true)) {
        if (body.isNotEmpty() && big.contains(body, ignoreCase = true)) {
            parts[parts.lastIndex] = big
        } else if (body.isNotEmpty() && body.contains(big, ignoreCase = true)) {
            // bigText is already a shorter subset of text; avoid duplicating it.
        } else {
            parts += big
        }
    }
    if (body.isEmpty() && big.isEmpty() && tick.isNotEmpty()) {
        parts += tick
    }
    return parts.joinToString(" · ")
}

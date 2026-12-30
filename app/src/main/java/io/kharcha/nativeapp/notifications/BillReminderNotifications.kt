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
import io.kharcha.logic.BillReminderIntent
import io.kharcha.logic.BillReminderKind
import io.kharcha.nativeapp.MainActivity
import io.kharcha.nativeapp.R

/** Channel configuration, mirroring the JS `BILL_REMINDER_CHANNEL_*` constants. */
data class BillReminderChannelConfig(
    val id: String,
    val name: String,
    /** Android `NotificationManager.IMPORTANCE_HIGH` (4). */
    val importance: Int,
    /** `#RRGGBB` LED/light color from the JS adapter. */
    val lightColor: String,
)

/** One notification action button. */
data class BillReminderAction(val id: String, val label: String)

/** Title/body/actions posted for one reminder intent. */
data class BillReminderNotificationContent(
    val title: String,
    val body: String,
    val actions: List<BillReminderAction>,
)

/**
 * Pure delivery rules for bill reminders: channel config, notification copy,
 * action list, request/notification code derivation, permission decision and
 * the due window. No Android imports, so every rule is JVM-unit-testable.
 *
 * Copy comes from the ported [io.kharcha.logic.BillReminders] intents (the JS
 * `buildBillNotificationRequest` uses `intent.title`/`intent.body` verbatim).
 * Actions are the Android-only additions: "Mark paid" (tracked bills only -
 * the Plan store has no card-bill paid path) and "Open Plan".
 */
object BillReminderNotificationState {
    const val CHANNEL_ID: String = "bill-reminders"
    const val CHANNEL_NAME: String = "Bill reminders"
    const val CHANNEL_IMPORTANCE: Int = 4 // NotificationManager.IMPORTANCE_HIGH
    const val CHANNEL_LIGHT_COLOR: String = "#22C58B"

    const val ACTION_MARK_PAID: String = "io.kharcha.nativeapp.action.MARK_BILL_PAID"
    const val ACTION_OPEN_PLAN: String = "io.kharcha.nativeapp.action.OPEN_PLAN"

    const val EXTRA_BILL_ID: String = "bill_id"
    const val EXTRA_REMINDER_ID: String = "reminder_id"
    const val EXTRA_NOTIFICATION_ID: String = "notification_id"
    const val EXTRA_OPEN_PLAN: String = "open_plan"

    /** API 33+ gates notifications behind the runtime POST_NOTIFICATIONS permission. */
    const val POST_NOTIFICATIONS_API: Int = 33

    /**
     * Catch-up window for a daily worker: a fire time is still delivered when
     * the worker runs late, but a reminder missed for longer than a day is
     * dropped instead of posted as a stale burst. Overdue intents are exempt
     * (their fire time is always "next 09:00", recomputed every pass).
     */
    const val POST_WINDOW_MS: Long = 24L * 60L * 60L * 1000L

    /** WorkManager's own floor for periodic work. */
    const val MIN_PERIODIC_INTERVAL_MS: Long = 15L * 60L * 1000L

    fun channelConfig(): BillReminderChannelConfig = BillReminderChannelConfig(
        id = CHANNEL_ID,
        name = CHANNEL_NAME,
        importance = CHANNEL_IMPORTANCE,
        lightColor = CHANNEL_LIGHT_COLOR,
    )

    const val PUBLIC_TITLE: String = "Bill reminder"
    const val PUBLIC_BODY: String = "You have a bill update. Unlock to view."

    /** Same usability guard as `buildBillNotificationRequest`: null when unusable. */
    fun contentFor(
        intent: BillReminderIntent?,
        stealth: Boolean = false,
    ): BillReminderNotificationContent? {
        if (intent == null) return null
        if (intent.id.trim().isEmpty()) return null
        if (intent.title.isEmpty()) return null
        if (intent.body.isEmpty()) return null
        if (intent.fireAtMs <= 0L) return null
        return if (stealth) {
            BillReminderNotificationContent(
                title = PUBLIC_TITLE,
                body = PUBLIC_BODY,
                actions = actionsFor(intent),
            )
        } else {
            BillReminderNotificationContent(
                title = intent.title,
                body = intent.body,
                actions = actionsFor(intent),
            )
        }
    }

    fun actionsFor(intent: BillReminderIntent): List<BillReminderAction> = buildList {
        if (intent.kind == BillReminderKind.BILL) {
            add(BillReminderAction(ACTION_MARK_PAID, "Mark paid"))
        }
        add(BillReminderAction(ACTION_OPEN_PLAN, "Open Plan"))
    }

    /** Stable positive notification id for a reminder id. */
    fun notificationIdFor(reminderId: String): Int = positiveHash(reminderId)

    /** Stable positive PendingIntent request code for one action of one reminder. */
    fun requestCodeFor(reminderId: String, actionId: String): Int = positiveHash("$actionId|$reminderId")

    fun needsPostNotificationsPermission(sdkInt: Int): Boolean = sdkInt >= POST_NOTIFICATIONS_API

    fun canPostNotifications(sdkInt: Int, permissionGranted: Boolean, notificationsEnabled: Boolean): Boolean {
        if (!notificationsEnabled) return false
        return !needsPostNotificationsPermission(sdkInt) || permissionGranted
    }

    /**
     * True when [intent] should be posted in this pass. Future fire times are
     * not posted; overdue intents are due whenever the pass runs because the
     * pure builder always moves their fire time to the next 09:00.
     */
    fun isDue(intent: BillReminderIntent?, nowMs: Long, windowMs: Long = POST_WINDOW_MS): Boolean {
        if (intent == null) return false
        if (intent.overdue) return true
        if (intent.fireAtMs <= 0L || intent.fireAtMs > nowMs) return false
        val window = if (windowMs > 0L) windowMs else POST_WINDOW_MS
        return intent.fireAtMs > nowMs - window
    }

    /**
     * Due-day reminder for a bill whose 09:00 fire has not happened yet:
     * enabling reminders late in the day (or before 09:00) still posts the
     * "due today" copy immediately, as the toggle's contract promises.
     */
    fun isDueToday(intent: BillReminderIntent?, todayDateKey: String): Boolean {
        if (intent == null || intent.overdue) return false
        return intent.leadDays == 0 && intent.dueDateKey == todayDateKey
    }

    // FNV-1a 32-bit, folded to the positive Int range Android accepts as an id.
    private fun positiveHash(raw: String): Int {
        var hash = 0x811c9dc5.toInt()
        for (c in raw) {
            hash = hash xor c.code
            hash *= 0x01000193
        }
        val positive = hash and 0x7fffffff
        return if (positive == 0) 1 else positive
    }
}

/**
 * Android delivery for bill reminders: channel creation, permission-aware
 * posting, tap/action PendingIntents and cancellation. All decisions live in
 * [BillReminderNotificationState]; this object is glue only.
 */
object BillReminderNotifications {

    /** Channel first: Android 13+ shows no permission prompt until one exists. */
    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val config = BillReminderNotificationState.channelConfig()
        val channel = NotificationChannel(config.id, config.name, NotificationManager.IMPORTANCE_HIGH)
        channel.lightColor = Color.parseColor(config.lightColor)
        manager.createNotificationChannel(channel)
    }

    fun permissionGranted(context: Context): Boolean =
        Build.VERSION.SDK_INT < BillReminderNotificationState.POST_NOTIFICATIONS_API ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED

    fun canPost(context: Context): Boolean = BillReminderNotificationState.canPostNotifications(
        sdkInt = Build.VERSION.SDK_INT,
        permissionGranted = permissionGranted(context),
        notificationsEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled(),
    )

    /** Posts one reminder. Returns false when it is unusable or cannot be shown. */
    fun post(
        context: Context,
        intent: BillReminderIntent,
        maskSensitive: Boolean = true,
    ): Boolean {
        val content = BillReminderNotificationState.contentFor(intent, stealth = maskSensitive) ?: return false
        ensureChannel(context)
        if (!canPost(context)) return false
        val publicVersion = NotificationCompat.Builder(context, BillReminderNotificationState.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_bill)
            .setContentTitle(BillReminderNotificationState.PUBLIC_TITLE)
            .setContentText(BillReminderNotificationState.PUBLIC_BODY)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .build()
        val builder = NotificationCompat.Builder(context, BillReminderNotificationState.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_bill)
            .setContentTitle(content.title)
            .setContentText(content.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content.body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setAutoCancel(true)
            .setContentIntent(openAppPendingIntent(context, intent))
        for (action in content.actions) {
            when (action.id) {
                BillReminderNotificationState.ACTION_MARK_PAID ->
                    builder.addAction(
                        R.drawable.ic_notif_check,
                        action.label,
                        markPaidPendingIntent(context, intent),
                    )
                BillReminderNotificationState.ACTION_OPEN_PLAN ->
                    builder.addAction(
                        R.drawable.ic_notif_agenda,
                        action.label,
                        openPlanPendingIntent(context, intent),
                    )
            }
        }
        return try {
            NotificationManagerCompat.from(context).notify(
                BillReminderNotificationState.notificationIdFor(intent.id),
                builder.build(),
            )
            true
        } catch (_: SecurityException) {
            // Permission revoked between the check and notify: stay silent.
            false
        }
    }

    fun cancel(context: Context, reminderId: String) {
        NotificationManagerCompat.from(context)
            .cancel(BillReminderNotificationState.notificationIdFor(reminderId))
    }

    fun cancelPosted(context: Context, reminderIds: Iterable<String>) {
        for (reminderId in reminderIds) cancel(context, reminderId)
    }

    private fun openAppPendingIntent(context: Context, intent: BillReminderIntent): PendingIntent {
        val request = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            BillReminderNotificationState.requestCodeFor(intent.id, "open"),
            request,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun openPlanPendingIntent(context: Context, intent: BillReminderIntent): PendingIntent {
        val request = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(BillReminderNotificationState.EXTRA_OPEN_PLAN, true)
        }
        return PendingIntent.getActivity(
            context,
            BillReminderNotificationState.requestCodeFor(
                intent.id,
                BillReminderNotificationState.ACTION_OPEN_PLAN,
            ),
            request,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun markPaidPendingIntent(context: Context, intent: BillReminderIntent): PendingIntent {
        val request = Intent(context, BillReminderReceiver::class.java).apply {
            action = BillReminderNotificationState.ACTION_MARK_PAID
            putExtra(BillReminderNotificationState.EXTRA_BILL_ID, intent.billKey)
            putExtra(BillReminderNotificationState.EXTRA_REMINDER_ID, intent.id)
            putExtra(
                BillReminderNotificationState.EXTRA_NOTIFICATION_ID,
                BillReminderNotificationState.notificationIdFor(intent.id),
            )
        }
        return PendingIntent.getBroadcast(
            context,
            BillReminderNotificationState.requestCodeFor(
                intent.id,
                BillReminderNotificationState.ACTION_MARK_PAID,
            ),
            request,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

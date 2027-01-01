package io.kharcha.engine

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Periodic backup worker (scheduled auto-backup + honest due-flag fallback).
 *
 * When the user has chosen a persistent SAF URI via [BackupSchedule.setSafUri],
 * the worker encrypts all SQLite transactions (including soft-delete tombstones
 * so restores do not resurrect deleted SMS) with the device-bound Android
 * Keystore AES-256-GCM key (`KBA1` envelope) and writes to that URI. Full
 * portable backups including settings still use the manual passphrase export
 * flow. On missing URI or any I/O/keystore error, the worker fails closed by
 * leaving `backup_due = true`.
 */
class BackupWorker(appContext: Context, params: WorkerParameters) : Worker(appContext, params) {
    override fun doWork(): Result {
        val prefs = BackupSchedule.prefs(applicationContext)
        val intervalHours = prefs.getLong(BackupSchedule.KEY_INTERVAL_HOURS, 0L)
        val now = System.currentTimeMillis()
        if (intervalHours > 0L && BackupSchedule.isIntervalElapsed(prefs, intervalHours, now)) {
            val safUri = prefs.getString(BackupSchedule.KEY_SAF_URI, null)?.trim().orEmpty()
            val wroteAutoBackup = if (safUri.isNotEmpty()) {
                BackupSchedule.writeEncryptedAutoBackup(applicationContext, safUri, now)
            } else {
                false
            }
            if (wroteAutoBackup) {
                prefs.edit()
                    .putBoolean(BackupSchedule.KEY_BACKUP_DUE, false)
                    .putLong(BackupSchedule.KEY_LAST_RUN_MS, now)
                    .putLong(BackupSchedule.KEY_LAST_EXPORTED_MS, now)
                    .apply()
            } else {
                prefs.edit()
                    .putBoolean(BackupSchedule.KEY_BACKUP_DUE, true)
                    .putLong(BackupSchedule.KEY_LAST_RUN_MS, now)
                    .apply()
            }
        }
        return Result.success()
    }
}

/** Schedule/due-flag helpers shared by [BackupWorker] and the module surface. */
object BackupSchedule {
    const val PREFS_NAME = "kharcha_engine"
    const val KEY_INTERVAL_HOURS = "backup_interval_hours"
    const val KEY_BACKUP_DUE = "backup_due"
    const val KEY_LAST_RUN_MS = "backup_last_run_ms"
    const val KEY_LAST_EXPORTED_MS = "backup_last_exported_ms"
    const val KEY_SAF_URI = "backup_saf_uri"
    const val WORK_NAME = "kharcha_backup"

    /** Mirror of the JS cap (storeHelpers BACKUP_INTERVAL_MAX_HOURS). */
    const val MAX_INTERVAL_HOURS = 720L

    fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * intervalHours <= 0 cancels the periodic work and clears any pending
     * due flag and last-run stamp (schedule off). Positive values enqueue/refresh a periodic
     * request; WorkManager enforces its own 15-minute minimum interval,
     * and JS sanitizes to whole hours >= 1 (or 0=off), so the first run
     * lands one full interval after scheduling, not immediately.
     */
    fun schedule(ctx: Context, intervalHours: Long) {
        val clean = intervalHours.coerceIn(0L, MAX_INTERVAL_HOURS)
        // Idempotent re-assert: JS re-schedules from the hydrated pref on
        // every launch. Re-enqueuing the SAME interval would reset the
        // next-run time each launch and could starve the worker forever
        // on a frequently-opened app, so only (re)enqueue on a change.
        if (clean > 0L && prefs(ctx).getLong(KEY_INTERVAL_HOURS, 0L) == clean) return
        if (clean <= 0L) {
            // Schedule off (incl. wipe): persist interval 0, clear any due
            // flag and last-run stamp, then cancel the periodic work.
            prefs(ctx).edit()
                .putLong(KEY_INTERVAL_HOURS, clean)
                .putBoolean(KEY_BACKUP_DUE, false)
                .remove(KEY_LAST_RUN_MS)
                .apply()
            WorkManager.getInstance(ctx.applicationContext).cancelUniqueWork(WORK_NAME)
            return
        }
        // Enqueue BEFORE persisting the interval pref: if enqueue throws,
        // the pref still differs from `clean`, so the equality guard above
        // does not block a later retry from enqueueing.
        val request = PeriodicWorkRequestBuilder<BackupWorker>(clean, TimeUnit.HOURS).build()
        WorkManager.getInstance(ctx.applicationContext)
            .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        prefs(ctx).edit().putLong(KEY_INTERVAL_HOURS, clean).apply()
    }

    /**
     * True when the configured interval has elapsed since the last
     * successful export. No stamp (never exported, or exported before
     * stamping existed) counts as elapsed, mirroring the JS computed due;
     * a future stamp counts as not elapsed.
     */
    fun isIntervalElapsed(prefs: SharedPreferences, intervalHours: Long, nowMs: Long): Boolean {
        val clean = intervalHours.coerceIn(0L, MAX_INTERVAL_HOURS)
        if (clean <= 0L) return false
        val lastExportedMs = prefs.getLong(KEY_LAST_EXPORTED_MS, 0L)
        if (lastExportedMs <= 0L) return true
        return nowMs - lastExportedMs >= clean * 3_600_000L
    }

    fun isDue(ctx: Context): Boolean {
        val prefs = prefs(ctx)
        if (!prefs.getBoolean(KEY_BACKUP_DUE, false)) return false
        // Suppress a stale/racing stamp: never surface due before the
        // interval has elapsed since the last successful export.
        val intervalHours = prefs.getLong(KEY_INTERVAL_HOURS, 0L)
        return isIntervalElapsed(prefs, intervalHours, System.currentTimeMillis())
    }

    fun clearDue(ctx: Context) {
        // Sole caller is the JS module's clearBackupDue, invoked only from
        // markBackupExported after a successful export: stamp that moment
        // so the worker gates the next due on elapsed time since it.
        prefs(ctx).edit()
            .putBoolean(KEY_BACKUP_DUE, false)
            .putLong(KEY_LAST_EXPORTED_MS, System.currentTimeMillis())
            .apply()
    }

    fun setSafUri(ctx: Context, uriString: String?) {
        val clean = uriString?.trim().orEmpty()
        if (clean.isEmpty()) {
            prefs(ctx).edit().remove(KEY_SAF_URI).apply()
        } else {
            prefs(ctx).edit().putString(KEY_SAF_URI, clean).apply()
        }
    }

    fun getSafUri(ctx: Context): String? =
        prefs(ctx).getString(KEY_SAF_URI, null)?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * Encrypts all SQLite transactions (including soft-delete tombstones) with
     * the device-bound Android Keystore AES-256-GCM key (`KBA1` envelope) and
     * writes to the user-selected SAF URI. Fails closed to `false` on any I/O
     * or keystore error so `backup_due` stays set.
     */
    internal fun writeEncryptedAutoBackup(ctx: Context, uriString: String, nowMs: Long): Boolean {
        return runCatching {
            val rows = KharchaDb.getInstance(ctx).getAllIncludingDeleted()
            val txArray = JSONArray()
            for (tx in rows) {
                txArray.put(JSONObject(tx.toMap()))
            }
            val payload = JSONObject()
                .put("format", "kharcha-auto-backup")
                .put("version", 1)
                .put("exportedAtMs", nowMs)
                .put("transactions", txArray)
                .toString()
                .toByteArray(Charsets.UTF_8)
            val encrypted = BackupKeystore.encrypt(payload)
            val uri = Uri.parse(uriString)
            // ponytail: `encrypted` is fully materialized before opening the SAF
            // stream so serialization/keystore failures never truncate a prior file.
            // True atomic rename requires a SAF document tree URI; single-document
            // "wt" can still truncate only on mid-write I/O errors.
            val out = ctx.contentResolver.openOutputStream(uri, "wt") ?: return false
            out.use { it.write(encrypted) }
            true
        }.getOrDefault(false)
    }
}

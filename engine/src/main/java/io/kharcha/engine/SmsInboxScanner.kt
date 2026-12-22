package io.kharcha.engine

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import androidx.core.content.ContextCompat

/** Summary of a single `content://sms/inbox` backfill scan. */
data class SmsScanResult(
    val examined: Long,
    val saved: Long,
    val blocked: Long,
    val failed: Long,
    val ran: Boolean,
    val cancelled: Boolean = false,
)

/**
 * Clean-room native port of RN `KharchaEngineModule.drainSmsInbox`.
 *
 * Reads `Telephony.Sms.Inbox.CONTENT_URI` from [sinceMs] onward in chunks of
 * [KharchaCapturePipeline.DRAIN_CHUNK_SIZE], recording scan start/end via
 * [ScanRecords] and feeding rows through [KharchaCapturePipeline.ingestBatch]
 * (with per-item [KharchaCapturePipeline.ingest] fallback).
 */
object SmsInboxScanner {
    @Volatile
    private var cancelRequested = false

    fun requestCancel() {
        cancelRequested = true
    }

    fun scanInbox(
        context: Context,
        sinceMs: Long,
        rulesJson: String = "[]",
        onProgress: (examined: Long, saved: Long) -> Unit = { _, _ -> },
    ): SmsScanResult {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return SmsScanResult(0L, 0L, 0L, 0L, ran = false)
        }
        val scanDb = KharchaDb.getInstance(context).writableDatabase
        val scanId = ScanRecords.tryRecordScanStart(scanDb, sinceMs, System.currentTimeMillis())
            ?: return SmsScanResult(0L, 0L, 0L, 0L, ran = false)

        cancelRequested = false
        var examined = 0L
        var inserted = 0L
        var blocked = 0L
        var failed = 0L
        var lastProgressEmitMs = 0L

        try {
            val cursor = context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                "${Telephony.Sms.DATE} >= ?",
                arrayOf(sinceMs.toString()),
                "${Telephony.Sms.DATE} DESC",
            )
            if (cursor == null) {
                ScanRecords.recordScanEnd(scanDb, scanId, "failed", examined, 0L, inserted, 0L, failed)
                return SmsScanResult(examined, inserted, blocked, failed, ran = false)
            }
            cursor.use { c ->
                val chunk = mutableListOf<KharchaCapturePipeline.DrainCaptureInput>()
                fun flushChunk() {
                    if (chunk.isEmpty()) return
                    val outcomes = try {
                        KharchaCapturePipeline.ingestBatch(context, chunk.toList(), rulesJson)
                    } catch (e: SecurityException) {
                        throw e
                    } catch (_: Exception) {
                        chunk.map { item ->
                            try {
                                KharchaCapturePipeline.ingest(
                                    context,
                                    item.body,
                                    item.sender,
                                    item.timestampMs,
                                    isRealtime = false,
                                    rulesJson = rulesJson,
                                )
                            } catch (e: SecurityException) {
                                throw e
                            } catch (_: Exception) {
                                failed += 1
                                null
                            }
                        }
                    }
                    outcomes.forEach { outcome ->
                        if (outcome?.transaction != null) inserted += 1
                        if (outcome?.blocked == true) blocked += 1
                    }
                    chunk.clear()
                    val nowMs = System.nanoTime() / 1_000_000L
                    if (nowMs - lastProgressEmitMs >= 250L) {
                        lastProgressEmitMs = nowMs
                        runCatching { onProgress(examined, inserted) }
                    }
                }
                while (c.moveToNext()) {
                    if (cancelRequested) {
                        ScanRecords.recordScanEnd(scanDb, scanId, "cancelled", examined, 0L, inserted, 0L, failed)
                        return SmsScanResult(examined, inserted, blocked, failed, ran = false, cancelled = true)
                    }
                    examined += 1
                    val sender = c.getString(0) ?: ""
                    val body = c.getString(1) ?: ""
                    val dateMs = runCatching { c.getLong(2) }.getOrDefault(0L)
                    chunk.add(KharchaCapturePipeline.DrainCaptureInput(body, sender, dateMs))
                    if (chunk.size >= KharchaCapturePipeline.DRAIN_CHUNK_SIZE) {
                        flushChunk()
                    }
                }
                flushChunk()
            }
        } catch (_: SecurityException) {
            ScanRecords.recordScanEnd(scanDb, scanId, "failed", examined, 0L, inserted, 0L, failed)
            return SmsScanResult(examined, inserted, blocked, failed, ran = false)
        } catch (_: Exception) {
            failed += 1
            ScanRecords.recordScanEnd(scanDb, scanId, "failed", examined, 0L, inserted, 0L, failed)
            return SmsScanResult(examined, inserted, blocked, failed, ran = false)
        }

        val complete = failed == 0L
        ScanRecords.recordScanEnd(
            scanDb,
            scanId,
            if (complete) "done" else "failed",
            examined,
            0L,
            inserted,
            0L,
            failed,
        )
        runCatching { onProgress(examined, inserted) }
        return SmsScanResult(examined, inserted, blocked, failed, ran = complete)
    }
}

package io.kharcha.engine

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean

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
    private val cancelRequested = AtomicBoolean(false)

    fun requestCancel() {
        cancelRequested.set(true)
    }

    fun scanInbox(
        context: Context,
        sinceMs: Long,
        rulesJson: String? = null,
        onProgress: (examined: Long, saved: Long) -> Unit = { _, _ -> },
    ): SmsScanResult {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return SmsScanResult(0L, 0L, 0L, 0L, ran = false)
        }
        val effectiveRulesJson = rulesJson?.takeIf { it.isNotBlank() }
            ?: KharchaCapturePipeline.storedRulesJson(context)
        val scanDb = KharchaDb.getInstance(context).writableDatabase
        val scanId = ScanRecords.tryRecordScanStart(scanDb, sinceMs, System.currentTimeMillis())
            ?: return SmsScanResult(0L, 0L, 0L, 0L, ran = false)

        cancelRequested.set(false)
        var examined = 0L
        var inserted = 0L
        var blocked = 0L
        var failed = 0L
        var lastProgressEmitMs = 0L

        fun endScan(status: String) {
            runCatching {
                ScanRecords.recordScanEnd(scanDb, scanId, status, examined, 0L, inserted, 0L, failed)
            }
        }

        try {
            val cursor = context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                "${Telephony.Sms.DATE} >= ?",
                arrayOf(sinceMs.toString()),
                "${Telephony.Sms.DATE} DESC",
            )
            if (cursor == null) {
                endScan("failed")
                return SmsScanResult(examined, inserted, blocked, failed, ran = false)
            }
            cursor.use { c ->
                val chunk = mutableListOf<KharchaCapturePipeline.DrainCaptureInput>()
                fun flushChunk(): Boolean {
                    if (chunk.isEmpty()) return false
                    var cancelled = false
                    val outcomes: List<IngestOutcome?> = try {
                        KharchaCapturePipeline.ingestBatch(context, chunk.toList(), effectiveRulesJson)
                    } catch (e: SecurityException) {
                        throw e
                    } catch (_: Exception) {
                        val fallback = mutableListOf<IngestOutcome?>()
                        for (item in chunk) {
                            if (cancelRequested.get()) {
                                cancelled = true
                                break
                            }
                            fallback += try {
                                KharchaCapturePipeline.ingest(
                                    context,
                                    item.body,
                                    item.sender,
                                    item.timestampMs,
                                    isRealtime = false,
                                    rulesJson = effectiveRulesJson,
                                )
                            } catch (e: SecurityException) {
                                throw e
                            } catch (_: Exception) {
                                failed += 1
                                null
                            }
                        }
                        fallback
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
                    return cancelled || cancelRequested.get()
                }
                while (c.moveToNext()) {
                    if (cancelRequested.get()) {
                        endScan("cancelled")
                        return SmsScanResult(examined, inserted, blocked, failed, ran = false, cancelled = true)
                    }
                    examined += 1
                    val sender = runCatching { c.getString(0) }.getOrNull() ?: ""
                    val body = runCatching { c.getString(1) }.getOrNull() ?: ""
                    val dateMs = runCatching { c.getLong(2) }.getOrDefault(0L)
                    chunk.add(KharchaCapturePipeline.DrainCaptureInput(body, sender, dateMs))
                    if (chunk.size >= KharchaCapturePipeline.DRAIN_CHUNK_SIZE) {
                        if (flushChunk()) {
                            endScan("cancelled")
                            return SmsScanResult(examined, inserted, blocked, failed, ran = false, cancelled = true)
                        }
                    }
                }
                if (flushChunk()) {
                    endScan("cancelled")
                    return SmsScanResult(examined, inserted, blocked, failed, ran = false, cancelled = true)
                }
            }
        } catch (_: SecurityException) {
            endScan("failed")
            return SmsScanResult(examined, inserted, blocked, failed, ran = false)
        } catch (_: Exception) {
            failed += 1
            endScan("failed")
            return SmsScanResult(examined, inserted, blocked, failed, ran = false)
        }

        val complete = failed == 0L
        endScan(if (complete) "done" else "failed")
        runCatching { onProgress(examined, inserted) }
        return SmsScanResult(examined, inserted, blocked, failed, ran = complete)
    }
}

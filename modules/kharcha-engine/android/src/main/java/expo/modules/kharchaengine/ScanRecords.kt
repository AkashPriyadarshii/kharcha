package expo.modules.kharchaengine

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase

data class ScanRecord(
    val id: Long,
    val startedMs: Long,
    val endedMs: Long?,
    val status: String,
    val examined: Long,
    val parsed: Long,
    val saved: Long,
    val duplicates: Long,
    val failed: Long,
    val windowStartMs: Long?,
    val windowEndMs: Long?
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "startedMs" to startedMs,
        "endedMs" to endedMs,
        "status" to status,
        "examined" to examined,
        "parsed" to parsed,
        "saved" to saved,
        "duplicates" to duplicates,
        "failed" to failed,
        "windowStartMs" to windowStartMs,
        "windowEndMs" to windowEndMs
    )
}

/**
 * Native scan records (DB v4, table scan_records). One row is written at scan
 * start (status "running") and completed at scan end ("done"/"failed"), so a
 * crash mid-scan leaves a detectable "running" row. Counts are supplied by the
 * caller from its real loop variables; this object never invents them.
 *
 * Gate: if a "running" row started < 10 min ago exists, [recordScanStart]
 * returns that row's id instead of inserting a duplicate, and
 * [tryRecordScanStart] returns null so the caller can skip starting a
 * competing scan.
 */
object ScanRecords {

    private const val RUNNING_WINDOW_MS = 10 * 60_000L
    private const val MAX_HISTORY_LIMIT = 50

    private val lock = Any()

    fun recentRunningId(db: SQLiteDatabase, nowMs: Long = System.currentTimeMillis()): Long? {
        val sinceMs = nowMs - RUNNING_WINDOW_MS
        db.rawQuery(
            "SELECT id FROM scan_records WHERE status = 'running' AND started_ms >= ? ORDER BY started_ms DESC, id DESC LIMIT 1",
            arrayOf(sinceMs.toString())
        ).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else null
        }
    }

    /** Atomic gated start: null when a recent running scan already owns the gate. */
    fun tryRecordScanStart(
        db: SQLiteDatabase,
        windowStartMs: Long?,
        windowEndMs: Long?,
        nowMs: Long = System.currentTimeMillis()
    ): Long? = synchronized(lock) {
        recentRunningId(db, nowMs)?.let { return@synchronized null }
        val cv = ContentValues().apply {
            put("started_ms", nowMs)
            putNull("ended_ms")
            put("status", "running")
            put("examined", 0L)
            put("parsed", 0L)
            put("saved", 0L)
            put("duplicates", 0L)
            put("failed", 0L)
            if (windowStartMs != null) put("window_start_ms", windowStartMs) else putNull("window_start_ms")
            if (windowEndMs != null) put("window_end_ms", windowEndMs) else putNull("window_end_ms")
        }
        db.insertOrThrow("scan_records", null, cv)
    }

    fun recordScanStart(
        db: SQLiteDatabase,
        windowStartMs: Long?,
        windowEndMs: Long?,
        nowMs: Long = System.currentTimeMillis()
    ): Long = synchronized(lock) {
        tryRecordScanStart(db, windowStartMs, windowEndMs, nowMs)
            ?: recentRunningId(db, nowMs)
            ?: throw IllegalStateException("scan record start failed")
    }

    fun recordScanEnd(
        db: SQLiteDatabase,
        id: Long,
        status: String,
        examined: Long,
        parsed: Long,
        saved: Long,
        duplicates: Long,
        failed: Long,
        nowMs: Long = System.currentTimeMillis()
    ) = synchronized(lock) {
        val cv = ContentValues().apply {
            put("ended_ms", nowMs)
            put("status", status)
            put("examined", examined)
            put("parsed", parsed)
            put("saved", saved)
            put("duplicates", duplicates)
            put("failed", failed)
        }
        db.update("scan_records", cv, "id = ?", arrayOf(id.toString()))
    }

    fun latestScanRecord(db: SQLiteDatabase): ScanRecord? =
        scanHistory(db, 1).firstOrNull()

    fun scanHistory(db: SQLiteDatabase, limit: Int): List<ScanRecord> {
        val clamped = limit.coerceIn(1, MAX_HISTORY_LIMIT)
        val out = mutableListOf<ScanRecord>()
        db.rawQuery(
            "SELECT id, started_ms, ended_ms, status, examined, parsed, saved, duplicates, failed, window_start_ms, window_end_ms FROM scan_records ORDER BY started_ms DESC, id DESC LIMIT ?",
            arrayOf(clamped.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out += ScanRecord(
                    id = c.getLong(0),
                    startedMs = c.getLong(1),
                    endedMs = if (c.isNull(2)) null else c.getLong(2),
                    status = c.getString(3),
                    examined = c.getLong(4),
                    parsed = c.getLong(5),
                    saved = c.getLong(6),
                    duplicates = c.getLong(7),
                    failed = c.getLong(8),
                    windowStartMs = if (c.isNull(9)) null else c.getLong(9),
                    windowEndMs = if (c.isNull(10)) null else c.getLong(10)
                )
            }
        }
        return out
    }
}

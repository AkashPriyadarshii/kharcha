package io.kharcha.engine

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase

data class InboxItem(
    val id: Long,
    val sender: String,
    val body: String,
    val receivedMs: Long,
    val status: String
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "sender" to sender,
        "body" to body,
        "receivedMs" to receivedMs,
        "status" to status
    )
}

/**
 * Bounded durable queue for parser-miss SMS bodies (DB v6, table
 * unrecognized_inbox). Full bodies live ONLY here, never on booked
 * transactions; the cap is enforced in the same write transaction as the
 * insert, so a miss cannot be recorded without eviction being applied.
 */
object InboxQueue {

    const val DEFAULT_CAP = 200
    private const val MAX_LIST_LIMIT = 200

    private val VALID_STATUSES = setOf("pending", "taught", "dismissed")
    private val lock = Any()

    fun enqueueUnrecognized(
        db: SQLiteDatabase,
        sender: String,
        body: String,
        receivedMs: Long,
        cap: Int = DEFAULT_CAP
    ): Long = synchronized(lock) {
        // cap is coerced to a plain Int before interpolation into LIMIT;
        // no user input reaches the SQL text (all values are bound).
        val clampedCap = cap.coerceAtLeast(1)
        var resultId = -1L
        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("sender", sender)
                put("body", body)
                put("received_ms", receivedMs)
                put("status", "pending")
            }
            // DB v6 unique key (sender, body, received_ms). A rescan that
            // re-sees the same capture returns the existing row id and does
            // not insert, evict, or reset its status. This queue-level key is
            // separate from transactions.content_hash (the tx-level guard).
            resultId = db.insertWithOnConflict(
                "unrecognized_inbox",
                null,
                cv,
                SQLiteDatabase.CONFLICT_IGNORE
            )
            if (resultId == -1L) {
                db.rawQuery(
                    "SELECT id FROM unrecognized_inbox WHERE sender = ? AND body = ? AND received_ms = ? LIMIT 1",
                    arrayOf(sender, body, receivedMs.toString())
                ).use { c ->
                    if (c.moveToFirst()) resultId = c.getLong(0)
                }
                db.setTransactionSuccessful()
                return resultId
            }
            // Oldest-first eviction (received_ms ASC, id ASC) beyond cap:
            // keep only the newest `clampedCap` rows, in the same transaction.
            db.execSQL(
                """
                DELETE FROM unrecognized_inbox
                WHERE id NOT IN (
                    SELECT id FROM unrecognized_inbox
                    ORDER BY received_ms DESC, id DESC
                    LIMIT $clampedCap
                )
                """.trimIndent()
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        resultId
    }

    fun listUnrecognized(db: SQLiteDatabase, limit: Int): List<InboxItem> {
        val clamped = limit.coerceIn(1, MAX_LIST_LIMIT)
        val out = mutableListOf<InboxItem>()
        db.rawQuery(
            "SELECT id, sender, body, received_ms, status FROM unrecognized_inbox WHERE status = 'pending' ORDER BY received_ms DESC, id DESC LIMIT ?",
            arrayOf(clamped.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out += InboxItem(
                    id = c.getLong(0),
                    sender = c.getString(1),
                    body = c.getString(2),
                    receivedMs = c.getLong(3),
                    status = c.getString(4)
                )
            }
        }
        return out
    }

    fun setInboxStatus(db: SQLiteDatabase, id: Long, status: String) {
        require(status in VALID_STATUSES) { "Invalid inbox status: $status" }
        synchronized(lock) {
            val cv = ContentValues().apply { put("status", status) }
            db.update("unrecognized_inbox", cv, "id = ?", arrayOf(id.toString()))
        }
    }

    fun clearInbox(db: SQLiteDatabase) = synchronized(lock) {
        db.delete("unrecognized_inbox", null, null)
        Unit
    }

    /**
     * Number of items still awaiting triage. `taught` and `dismissed` rows
     * remain available for history/filtering but are not a waiting badge.
     */
    fun inboxCount(db: SQLiteDatabase): Long {
        db.rawQuery("SELECT COUNT(*) FROM unrecognized_inbox WHERE status = 'pending'", null).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else 0L
        }
    }
}

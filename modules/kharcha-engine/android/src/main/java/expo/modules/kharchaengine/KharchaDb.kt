package expo.modules.kharchaengine

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import uniffi.kharcha_core.ExistingRow

data class StoredTransaction(
    val id: Long,
    val amountPaise: Long,
    val merchant: String,
    val category: String,
    val isIncome: Boolean,
    val upiRef: String?,
    val balancePaise: Long?,
    val accountMask: String?,
    val bankName: String?,
    val needsReview: Boolean,
    val paymentMethod: String?,
    val note: String?,
    val sender: String,
    val timestampMs: Long,
    val contentHash: String,
    val isDeleted: Boolean
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "amountPaise" to amountPaise,
        "merchant" to merchant,
        "category" to category,
        "isIncome" to isIncome,
        "upiRef" to upiRef,
        "balancePaise" to balancePaise,
        "accountMask" to accountMask,
        "bankName" to bankName,
        "needsReview" to needsReview,
        "paymentMethod" to paymentMethod,
        "note" to note,
        "sender" to sender,
        "timestampMs" to timestampMs,
        "contentHash" to contentHash,
        "isDeleted" to isDeleted
    )
}

class KharchaDb private constructor(context: Context) : SQLiteOpenHelper(context, "kharcha_core.db", null, 6) {

    private val writeLock = Any()

    companion object {
        @Volatile
        private var instance: KharchaDb? = null

        fun getInstance(context: Context): KharchaDb =
            instance ?: synchronized(this) {
                instance ?: KharchaDb(context.applicationContext).also { instance = it }
            }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        db.rawQuery("PRAGMA busy_timeout = 5000", null).use { it.moveToFirst() }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE transactions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                amount_paise INTEGER NOT NULL,
                merchant TEXT NOT NULL,
                category TEXT NOT NULL,
                is_income INTEGER NOT NULL,
                upi_ref TEXT,
                balance_paise INTEGER,
                account_mask TEXT,
                bank_name TEXT,
                needs_review INTEGER NOT NULL DEFAULT 0,
                payment_method TEXT,
                note TEXT,
                sender TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL,
                content_hash TEXT NOT NULL,
                is_deleted INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_tx_ts ON transactions(timestamp_ms DESC)")
        db.execSQL("CREATE INDEX idx_tx_ref ON transactions(upi_ref COLLATE NOCASE)")
        // Unique for real capture hashes; '0'/'' are manual-entry placeholders
        // (many legitimate manual rows share them), so they are exempt.
        db.execSQL("CREATE UNIQUE INDEX idx_tx_hash ON transactions(content_hash) WHERE content_hash <> '0' AND content_hash <> ''")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS scan_records (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                started_ms INTEGER NOT NULL,
                ended_ms INTEGER,
                status TEXT NOT NULL,
                examined INTEGER NOT NULL DEFAULT 0,
                parsed INTEGER NOT NULL DEFAULT 0,
                saved INTEGER NOT NULL DEFAULT 0,
                duplicates INTEGER NOT NULL DEFAULT 0,
                failed INTEGER NOT NULL DEFAULT 0,
                window_start_ms INTEGER,
                window_end_ms INTEGER
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS unrecognized_inbox (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                sender TEXT NOT NULL,
                body TEXT NOT NULL,
                received_ms INTEGER NOT NULL,
                status TEXT NOT NULL DEFAULT 'pending'
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_inbox_received ON unrecognized_inbox(received_ms DESC)")
        // v6: queue-level dedupe key (sender, body, received_ms). This is
        // separate from the transaction-level content_hash unique index:
        // unrecognized bodies have no hash, so rescans must not re-enqueue.
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_inbox_dedupe ON unrecognized_inbox(sender, body, received_ms)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("DROP INDEX IF EXISTS idx_tx_ref")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_tx_ref ON transactions(upi_ref COLLATE NOCASE)")
        }
        if (oldVersion < 3) {
            // v2 -> v3: unique content_hash. SQLiteOpenHelper already runs
            // onUpgrade in a transaction; only open one if not already in one.
            val ownTransaction = !db.inTransaction()
            if (ownTransaction) db.beginTransaction()
            try {
                db.execSQL(
                    """
                    DELETE FROM transactions
                    WHERE content_hash <> '0' AND content_hash <> ''
                      AND id NOT IN (
                        SELECT MIN(id) FROM transactions
                        WHERE content_hash <> '0' AND content_hash <> ''
                        GROUP BY content_hash
                      )
                    """.trimIndent()
                )
                db.execSQL("DROP INDEX IF EXISTS idx_tx_hash")
                db.execSQL("CREATE UNIQUE INDEX idx_tx_hash ON transactions(content_hash) WHERE content_hash <> '0' AND content_hash <> ''")
                if (ownTransaction) db.setTransactionSuccessful()
            } finally {
                if (ownTransaction) db.endTransaction()
            }
        }
        if (oldVersion < 4) {
            // v3 -> v4: additive scan_records table only; existing tables untouched.
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS scan_records (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    started_ms INTEGER NOT NULL,
                    ended_ms INTEGER,
                    status TEXT NOT NULL,
                    examined INTEGER NOT NULL DEFAULT 0,
                    parsed INTEGER NOT NULL DEFAULT 0,
                    saved INTEGER NOT NULL DEFAULT 0,
                    duplicates INTEGER NOT NULL DEFAULT 0,
                    failed INTEGER NOT NULL DEFAULT 0,
                    window_start_ms INTEGER,
                    window_end_ms INTEGER
                )
                """.trimIndent()
            )
        }
        if (oldVersion < 5) {
            // v4 -> v5: additive unrecognized_inbox table only; existing tables untouched.
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS unrecognized_inbox (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    sender TEXT NOT NULL,
                    body TEXT NOT NULL,
                    received_ms INTEGER NOT NULL,
                    status TEXT NOT NULL DEFAULT 'pending'
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_inbox_received ON unrecognized_inbox(received_ms DESC)")
        }
        if (oldVersion < 6) {
            // v5 -> v6: additive queue-level dedupe key. Remove only repeat
            // rows first, keeping the highest (newest) id for each key, or
            // CREATE UNIQUE INDEX would fail on existing duplicates.
            db.execSQL(
                """
                DELETE FROM unrecognized_inbox
                WHERE id NOT IN (
                    SELECT MAX(id)
                    FROM unrecognized_inbox
                    GROUP BY sender, body, received_ms
                )
                """.trimIndent()
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_inbox_dedupe ON unrecognized_inbox(sender, body, received_ms)")
        }
    }

    /**
     * Returns rows (INCLUDING soft-deleted) matching `upiRef` (any time), exact
     * `contentHash` (any time), OR within ±5 min of `txnMs`, newest-first.
     * kharcha-core's `checkCapture` only dedupes live rows, so the caller
     * applies its own deleted-row match gate on this result.
     */
    fun queryRowsForDedupe(upiRef: String?, txnMs: Long, contentHash: String?): List<Pair<Long, ExistingRow>> {
        val db = readableDatabase
        val windowStart = txnMs - 300_000L
        val windowEnd = txnMs + 300_000L
        val clauses = mutableListOf("timestamp_ms BETWEEN ? AND ?")
        val args = mutableListOf(windowStart.toString(), windowEnd.toString())
        if (!upiRef.isNullOrBlank()) {
            clauses.add("upi_ref = ? COLLATE NOCASE")
            args.add(upiRef)
        }
        if (!contentHash.isNullOrBlank() && contentHash != "0") {
            clauses.add("content_hash = ?")
            args.add(contentHash)
        }
        val sql = """
            SELECT id, upi_ref, amount_paise, is_income, timestamp_ms, is_deleted, content_hash
            FROM transactions
            WHERE ${clauses.joinToString(" OR ")}
            ORDER BY timestamp_ms DESC
            """.trimIndent()
        val argArray = args.toTypedArray()
        val out = mutableListOf<Pair<Long, ExistingRow>>()
        db.rawQuery(sql, argArray).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val ref = if (c.isNull(1)) null else c.getString(1)
                val amt = c.getLong(2)
                val inc = c.getInt(3) != 0
                val ts = c.getLong(4)
                val del = c.getInt(5) != 0
                val hash = c.getString(6)?.toULongOrNull()
                out += id to ExistingRow(ref, amt, inc, ts, del, hash)
            }
        }
        return out
    }

    private fun toContentValues(tx: StoredTransaction): ContentValues = ContentValues().apply {
        if (tx.id > 0L) put("id", tx.id)
        put("amount_paise", tx.amountPaise)
        put("merchant", tx.merchant)
        put("category", tx.category)
        put("is_income", if (tx.isIncome) 1 else 0)
        put("upi_ref", tx.upiRef)
        if (tx.balancePaise != null) put("balance_paise", tx.balancePaise) else putNull("balance_paise")
        put("account_mask", tx.accountMask)
        put("bank_name", tx.bankName)
        put("needs_review", if (tx.needsReview) 1 else 0)
        put("payment_method", tx.paymentMethod)
        put("note", tx.note)
        put("sender", tx.sender)
        put("timestamp_ms", tx.timestampMs)
        put("content_hash", tx.contentHash)
        put("is_deleted", if (tx.isDeleted) 1 else 0)
    }

    fun insertTransaction(tx: StoredTransaction): Long = synchronized(writeLock) {
        writableDatabase.insertOrThrow("transactions", null, toContentValues(tx))
    }

    fun insertTransactionsBatch(txs: List<StoredTransaction>): List<Long> = synchronized(writeLock) {
        if (txs.isEmpty()) return emptyList()
        val db = writableDatabase
        val ids = ArrayList<Long>(txs.size)
        db.beginTransaction()
        try {
            for (tx in txs) {
                ids.add(db.insertOrThrow("transactions", null, toContentValues(tx)))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        ids
    }

    fun backfillUpiRef(id: Long, upiRef: String) = synchronized(writeLock) {
        val cv = ContentValues().apply { put("upi_ref", upiRef) }
        writableDatabase.update("transactions", cv, "id = ?", arrayOf(id.toString()))
    }

    fun getAllLive(): List<StoredTransaction> {
        val out = mutableListOf<StoredTransaction>()
        readableDatabase.rawQuery(
            "SELECT id, amount_paise, merchant, category, is_income, upi_ref, balance_paise, account_mask, bank_name, needs_review, payment_method, note, sender, timestamp_ms, content_hash, is_deleted FROM transactions WHERE is_deleted = 0 ORDER BY timestamp_ms DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out += StoredTransaction(
                    id = c.getLong(0),
                    amountPaise = c.getLong(1),
                    merchant = c.getString(2),
                    category = c.getString(3),
                    isIncome = c.getInt(4) != 0,
                    upiRef = if (c.isNull(5)) null else c.getString(5),
                    balancePaise = if (c.isNull(6)) null else c.getLong(6),
                    accountMask = if (c.isNull(7)) null else c.getString(7),
                    bankName = if (c.isNull(8)) null else c.getString(8),
                    needsReview = c.getInt(9) != 0,
                    paymentMethod = if (c.isNull(10)) null else c.getString(10),
                    note = if (c.isNull(11)) null else c.getString(11),
                    sender = c.getString(12),
                    timestampMs = c.getLong(13),
                    contentHash = c.getString(14),
                    isDeleted = c.getInt(15) != 0
                )
            }
        }
        return out
    }

    fun updateTransaction(
        id: Long,
        merchant: String,
        category: String,
        note: String?,
        isIncome: Boolean? = null
    ) = synchronized(writeLock) {
        val cv = ContentValues().apply {
            put("merchant", merchant)
            put("category", category)
            put("note", note)
            put("needs_review", 0)
            if (isIncome != null) {
                put("is_income", if (isIncome) 1 else 0)
            }
        }
        writableDatabase.update("transactions", cv, "id = ?", arrayOf(id.toString()))
    }

    fun wipeAllTransactions() = synchronized(writeLock) {
        val db = writableDatabase
        db.execSQL("DELETE FROM transactions")
        // Wipe deletes queued unrecognized bodies too (before VACUUM below,
        // so no queued body lingers in freed pages).
        InboxQueue.clearInbox(db)
        db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        db.execSQL("VACUUM")
        KharchaCapturePipeline.clearUnrecognized()
    }

    fun softDelete(id: Long) = synchronized(writeLock) {
        val cv = ContentValues().apply { put("is_deleted", 1) }
        writableDatabase.update("transactions", cv, "id = ?", arrayOf(id.toString()))
    }

    fun restoreTransaction(id: Long) = synchronized(writeLock) {
        val cv = ContentValues().apply { put("is_deleted", 0) }
        writableDatabase.update("transactions", cv, "id = ?", arrayOf(id.toString()))
    }

    fun replaceTransactions(txs: List<StoredTransaction>) = synchronized(writeLock) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("transactions", null, null)
            for (tx in txs) {
                db.insertOrThrow("transactions", null, toContentValues(tx))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}

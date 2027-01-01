package io.kharcha.engine

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import io.kharcha.engine.api.MAX_SAFE_AMOUNT_PAISE
import io.kharcha.engine.api.isValidAmountPaise
import uniffi.kharcha_core.ExistingRow

data class StoredRuleFieldPatch(
    val id: Long,
    val merchant: String? = null,
    val category: String? = null,
    val needsReview: Boolean? = null
)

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
    val isDeleted: Boolean,
    // DB v7 (ParseOutcome §1d): null on pre-v7/manual rows.
    val evidenceSnippet: String? = null,
    val outcomeKind: String? = null,
    val confidence: Double? = null,
    val reviewReason: String? = null,
    val groupId: String? = null,
    // DB v8: ISO-4217 currency code; legacy/manual rows default to "INR".
    val currency: String = "INR"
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
        "isDeleted" to isDeleted,
        "evidenceSnippet" to evidenceSnippet,
        "outcomeKind" to outcomeKind,
        "confidence" to confidence,
        "reviewReason" to reviewReason,
        "groupId" to groupId,
        "currency" to currency
    )
}

data class StoredCardBill(
    val id: Long,
    val sender: String,
    val bankName: String?,
    val accountMask: String?,
    val totalDuePaise: Long?,
    val minDuePaise: Long?,
    val dueMs: Long?,
    val receivedMs: Long
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "sender" to sender,
        "bankName" to bankName,
        "accountMask" to accountMask,
        "totalDuePaise" to totalDuePaise,
        "minDuePaise" to minDuePaise,
        "dueMs" to dueMs,
        "receivedMs" to receivedMs,
        // Aliases for the short field names used in the v7 build brief.
        // issuer is bank_name only (null when unknown); sender stays in its
        // own field and must never be presented as a bank name.
        "issuer" to bankName,
        "totalPaise" to totalDuePaise,
        "mask" to accountMask,
        "createdMs" to receivedMs
    )
}

class KharchaDb private constructor(context: Context) : SQLiteOpenHelper(context, "kharcha_core.db", null, 8) {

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
                amount_paise INTEGER NOT NULL CHECK(amount_paise > 0 AND amount_paise <= $MAX_SAFE_AMOUNT_PAISE),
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
                is_deleted INTEGER NOT NULL DEFAULT 0,
                evidence_snippet TEXT,
                outcome_kind TEXT,
                confidence REAL,
                review_reason TEXT,
                group_id TEXT,
                currency TEXT NOT NULL DEFAULT 'INR'
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_tx_ts ON transactions(timestamp_ms DESC)")
        db.execSQL("CREATE INDEX idx_tx_ref ON transactions(upi_ref COLLATE NOCASE)")
        // Unique for real capture hashes; '0'/'' are manual-entry placeholders
        // (many legitimate manual rows share them), so they are exempt.
        // Ref-less repeats far apart share one hash (core returns Insert),
        // so insertRow derives a timestamp-bound stored hash on collision
        // instead of dropping the distinct payment.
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
                status TEXT NOT NULL DEFAULT 'pending',
                kind TEXT,
                reason TEXT
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_inbox_received ON unrecognized_inbox(received_ms DESC)")
        // v6: queue-level dedupe key (sender, body, received_ms). This is
        // separate from the transaction-level content_hash unique index:
        // unrecognized bodies have no hash, so rescans must not re-enqueue.
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_inbox_dedupe ON unrecognized_inbox(sender, body, received_ms)")
        createCardBillsTables(db)
    }

    private fun createCardBillsTables(db: SQLiteDatabase) {
        // v7 §2 DDL (verbatim): parsed fields only, no snippet/body retained.
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS card_bills (id INTEGER PRIMARY KEY AUTOINCREMENT, sender TEXT NOT NULL, bank_name TEXT, account_mask TEXT, total_due_paise INTEGER, min_due_paise INTEGER, due_ms INTEGER, received_ms INTEGER NOT NULL)
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_cardbills_received ON card_bills(received_ms DESC)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_cardbills_due ON card_bills(due_ms)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_cardbills_dedupe ON card_bills(sender,account_mask,total_due_paise,min_due_paise,due_ms,received_ms)")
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
                // Distinct ref-less repeats share one legacy hash and are
                // real payments (hash gate is window-bound): disambiguate
                // their stored hashes instead of deleting all but MIN(id).
                // Only same-hash peers within the ±5min window (compatible
                // refs) consolidate, live preferred over soft-deleted.
                val rowIds = mutableListOf<Long>()
                val rowHashes = mutableListOf<String>()
                val rowTs = mutableListOf<Long>()
                val rowRefs = mutableListOf<String?>()
                val rowDeleted = mutableListOf<Boolean>()
                db.rawQuery(
                    "SELECT id, content_hash, timestamp_ms, upi_ref, is_deleted FROM transactions WHERE content_hash <> '0' AND content_hash <> '' ORDER BY id ASC",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        rowIds.add(c.getLong(0))
                        rowHashes.add(c.getString(1))
                        rowTs.add(c.getLong(2))
                        rowRefs.add(if (c.isNull(3)) null else c.getString(3))
                        rowDeleted.add(c.getInt(4) != 0)
                    }
                }
                val keptIdx = mutableListOf<Int>()
                val keptStoredHashes = mutableListOf<String>()
                val usedStoredHashes = mutableSetOf<String>()
                val deleteIds = mutableListOf<Long>()
                val rehashes = mutableListOf<Pair<Long, String>>()
                for (i in rowIds.indices) {
                    var dupPos = -1
                    for (pos in keptIdx.indices) {
                        val k = keptIdx[pos]
                        if (rowHashes[k] == rowHashes[i] &&
                            canMatchConsolidationPeers(
                                rowHashes, rowTs, rowRefs, rowHashes[i],
                                rowTs[k], rowRefs[k], rowTs[i], rowRefs[i]
                            )
                        ) {
                            dupPos = pos
                            break
                        }
                    }
                    if (dupPos >= 0) {
                        val peerIdx = keptIdx[dupPos]
                        if (rowDeleted[peerIdx] && !rowDeleted[i]) {
                            deleteIds.add(rowIds[peerIdx])
                            val targetHash = keptStoredHashes[dupPos]
                            if (rowHashes[i] != targetHash) {
                                rehashes.add(rowIds[i] to targetHash)
                            }
                            keptIdx[dupPos] = i
                            // E6 convergence: the replacement representative
                            // must be rechecked against every other kept peer.
                            // A later live peer within its window wins over it;
                            // a later deleted peer is removed instead.
                            var slot = dupPos
                            var pos = 0
                            while (pos < keptIdx.size) {
                                if (pos == slot) {
                                    pos++
                                    continue
                                }
                                val k = keptIdx[pos]
                                if (rowHashes[k] == rowHashes[i] &&
                                    canMatchConsolidationPeers(
                                        rowHashes, rowTs, rowRefs, rowHashes[i],
                                        rowTs[k], rowRefs[k], rowTs[i], rowRefs[i]
                                    )
                                ) {
                                    if (rowDeleted[k] && !rowDeleted[i]) {
                                        deleteIds.add(rowIds[k])
                                        keptIdx.removeAt(pos)
                                        keptStoredHashes.removeAt(pos)
                                        if (pos < slot) slot--
                                        continue
                                    }
                                    deleteIds.add(rowIds[i])
                                    rehashes.removeAll { it.first == rowIds[i] }
                                    keptIdx.removeAt(slot)
                                    keptStoredHashes.removeAt(slot)
                                    break
                                }
                                pos++
                            }
                        } else {
                            deleteIds.add(rowIds[i])
                        }
                        continue
                    }
                    val storedHash = if (rowHashes[i] in usedStoredHashes) {
                        uniqueDisambiguatedHash(rowHashes[i], rowTs[i], usedStoredHashes, rowIds[i].toString())
                    } else {
                        rowHashes[i]
                    }
                    if (storedHash != rowHashes[i]) rehashes.add(rowIds[i] to storedHash)
                    usedStoredHashes.add(storedHash)
                    keptIdx.add(i)
                    keptStoredHashes.add(storedHash)
                }
                for (id in deleteIds) {
                    db.delete("transactions", "id = ?", arrayOf(id.toString()))
                }
                for ((id, hash) in rehashes) {
                    val cv = ContentValues().apply { put("content_hash", hash) }
                    db.update("transactions", cv, "id = ?", arrayOf(id.toString()))
                }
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
        if (oldVersion < 7) {
            // v6 -> v7: additive only; legacy rows keep NULL in new columns.
            // Guarded: a downgrade to v6 leaves these columns in place (onDowngrade
            // does not drop columns), so a re-upgrade must only add missing ones
            // or ALTER throws duplicate-column and crash-loops.
            addColumnIfMissing(db, "transactions", "evidence_snippet", "TEXT")
            addColumnIfMissing(db, "transactions", "outcome_kind", "TEXT")
            addColumnIfMissing(db, "transactions", "confidence", "REAL")
            addColumnIfMissing(db, "transactions", "review_reason", "TEXT")
            addColumnIfMissing(db, "transactions", "group_id", "TEXT")
            addColumnIfMissing(db, "unrecognized_inbox", "kind", "TEXT")
            addColumnIfMissing(db, "unrecognized_inbox", "reason", "TEXT")
            createCardBillsTables(db)
        }
        if (oldVersion < 8) {
            // v7 -> v8: additive multi-currency column; legacy rows default to INR.
            addColumnIfMissing(db, "transactions", "currency", "TEXT NOT NULL DEFAULT 'INR'")
        }
    }

    // table/column are internal constants only (never user input).
    private fun addColumnIfMissing(db: SQLiteDatabase, table: String, column: String, type: String) {
        db.rawQuery("PRAGMA table_info($table)", null).use { c ->
            while (c.moveToNext()) {
                if (c.getString(1) == column) return
            }
        }
        db.execSQL("ALTER TABLE $table ADD COLUMN $column $type")
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // transactions columns are unchanged since v1/v2, so a lower-version
        // build of this code keeps the ledger readable; drop only unique
        // indexes the target version does not have (extra v4-v6 tables are
        // ignored by older builds). An already-released v2 binary still
        // rejects v6 on its own; that path stays pre-upgrade/forward-fix.
        if (newVersion < 3) db.execSQL("DROP INDEX IF EXISTS idx_tx_hash")
        if (newVersion < 6) db.execSQL("DROP INDEX IF EXISTS idx_inbox_dedupe")
        if (newVersion < 7) {
            db.execSQL("DROP INDEX IF EXISTS idx_cardbills_dedupe")
            // Drop card_bills entirely: an orphaned table would resurrect
            // wiped bills on re-upgrade if a v6 wipe ran while downgraded.
            // Downgrade data-loss for card_bills is acceptable: a v6 binary
            // cannot serve them anyway. Re-upgrade recreates the table +
            // indexes empty via createCardBillsTables (CREATE IF NOT EXISTS);
            // v7 columns on transactions/unrecognized_inbox are left in place
            // and addColumnIfMissing guards the re-upgrade ALTERs.
            db.execSQL("DROP TABLE IF EXISTS card_bills")
        }
    }

    /**
     * Returns rows (INCLUDING soft-deleted) matching `upiRef` (any time), exact
     * `contentHash` (any time), OR within ±5 min of `txnMs`, newest-first.
     * kharcha-core v0.4.0 enforces `CaptureDecision.SkipDeleted` directly
     * on soft-deleted rows returned here.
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

    /**
     * Chunk-prefetch twin of [queryRowsForDedupe] (K4): rows (INCLUDING
     * soft-deleted) inside one wide timestamp window OR matching any of the
     * chunk's refs/hashes, recency-ordered exactly like the per-candidate
     * query so the first window match still decides. Callers filter this
     * superset per candidate to the per-candidate query's semantics.
     * All values stay bound; only placeholder counts are interpolated.
     */
    fun queryRowsForDedupeWindow(
        windowStartMs: Long,
        windowEndMs: Long,
        upiRefs: List<String>,
        contentHashes: List<String>
    ): List<Pair<Long, ExistingRow>> {
        val db = readableDatabase
        val clauses = mutableListOf("timestamp_ms BETWEEN ? AND ?")
        val args = mutableListOf(windowStartMs.toString(), windowEndMs.toString())
        val refs = upiRefs.filter { it.isNotBlank() }.distinct()
        if (refs.isNotEmpty()) {
            clauses.add("upi_ref COLLATE NOCASE IN (${refs.joinToString(",") { "?" }})")
            args.addAll(refs)
        }
        val hashes = contentHashes.filter { it.isNotBlank() && it != "0" }.distinct()
        if (hashes.isNotEmpty()) {
            clauses.add("content_hash IN (${hashes.joinToString(",") { "?" }})")
            args.addAll(hashes)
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

    private fun toContentValues(tx: StoredTransaction): ContentValues {
        if (!isValidAmountPaise(tx.amountPaise)) {
            throw SQLiteConstraintException("amount_paise out of range")
        }
        return ContentValues().apply {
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
            if (tx.evidenceSnippet != null) put("evidence_snippet", tx.evidenceSnippet) else putNull("evidence_snippet")
            if (tx.outcomeKind != null) put("outcome_kind", tx.outcomeKind) else putNull("outcome_kind")
            if (tx.confidence != null) put("confidence", tx.confidence) else putNull("confidence")
            if (tx.reviewReason != null) put("review_reason", tx.reviewReason) else putNull("review_reason")
            if (tx.groupId != null) put("group_id", tx.groupId) else putNull("group_id")
            put("currency", tx.currency.ifBlank { "INR" })
        }
    }

    /**
     * Capture inserts reach here only after core dedupe decided Insert, so a
     * hash collision means a distinct ref-less repeat (same FNV hash, far
     * apart in time), not a true duplicate. Store it under a deterministic
     * hash derived from the original hash + timestampMs: a rescan of the
     * same capture derives the same value and still collides (no
     * resurrection of a deleted row), while later distinct repeats keep
     * their own timestamps and hashes. One retry only; a second collision
     * propagates as before. Placeholder hashes and explicit ids rethrow.
     */
    private fun insertRow(db: SQLiteDatabase, tx: StoredTransaction): Long {
        // Deleted-row gate must not depend on the orig-hash holder still
        // existing: if this capture's derived-hash row is present at any
        // status (incl. soft-deleted), fail exactly as the derived-insert
        // collision below would (callers catch SQLiteConstraintException
        // and drop the capture) instead of resurrecting it under orig hash.
        if (tx.id <= 0L && tx.contentHash.isNotEmpty() && tx.contentHash != "0") {
            val derived = disambiguatedHash(tx.contentHash, tx.timestampMs)
            if (derived != null && hashExists(db, derived)) {
                throw SQLiteConstraintException("UNIQUE constraint failed: transactions.content_hash")
            }
        }
        try {
            return db.insertOrThrow("transactions", null, toContentValues(tx))
        } catch (e: SQLiteConstraintException) {
            if (tx.id > 0L || tx.contentHash.isEmpty() || tx.contentHash == "0") throw e
            val derived = disambiguatedHash(tx.contentHash, tx.timestampMs) ?: throw e
            return db.insertOrThrow("transactions", null, toContentValues(tx.copy(contentHash = derived)))
        }
    }

    private fun hashExists(db: SQLiteDatabase, contentHash: String): Boolean =
        db.rawQuery("SELECT 1 FROM transactions WHERE content_hash = ? LIMIT 1", arrayOf(contentHash)).use { it.moveToFirst() }

    // Accepted residual: same origHash + same timestampMs for distinct
    // payments derives the same hash, so the later one still collides and
    // is dropped. Largely unreachable: hash=input amount/merchant/ref and
    // the ±5min core Skip catches same-window repeats upstream.
    private fun disambiguatedHash(contentHash: String, timestampMs: Long): String? {
        val original = contentHash.toULongOrNull() ?: return null
        var derived = original xor (timestampMs.toULong() * 0x9E3779B97F4A7C15uL)
        derived = derived xor (derived shr 33)
        if (derived == 0uL || derived == original) {
            derived = if (original == ULong.MAX_VALUE) original - 1uL else original + 1uL
        }
        return derived.toString()
    }

    // Same-hash peers are one payment only inside the ±5min hash window
    // with compatible refs (ARCH triple-signal); distinct non-empty refs
    // or timestamps beyond the window are distinct payments.
    private fun isSamePaymentWindow(tsA: Long, refA: String?, tsB: Long, refB: String?): Boolean {
        val a = refA?.trim().orEmpty()
        val b = refB?.trim().orEmpty()
        if (a.isNotEmpty() && b.isNotEmpty() && !a.equals(b, ignoreCase = true)) return false
        val delta = tsA - tsB
        return delta in -300_000L..300_000L
    }

    private fun hasConflictingReferenceAmongPeers(
        hashes: List<String>,
        timestamps: List<Long>,
        refs: List<String?>,
        matchHash: String,
        matchTs: Long,
        requiredRef: String
    ): Boolean {
        for (c in refs.indices) {
            if (hashes[c] != matchHash) continue
            if (!isSamePaymentWindow(matchTs, null, timestamps[c], null)) continue
            val other = refs[c]?.trim().orEmpty()
            if (other.isNotEmpty() && !other.equals(requiredRef, ignoreCase = true)) return true
        }
        return false
    }

    /**
     * Consolidation matching adds a group-level check for blank-reference
     * rows: a blank ref can merge only into one unambiguous match, never
     * when another conflicting non-blank ref shares the hash/window.
     */
    private fun canMatchConsolidationPeers(
        hashes: List<String>,
        timestamps: List<Long>,
        refs: List<String?>,
        matchHash: String,
        tsA: Long,
        refA: String?,
        tsB: Long,
        refB: String?
    ): Boolean {
        if (!isSamePaymentWindow(tsA, refA, tsB, refB)) return false
        val a = refA?.trim().orEmpty()
        val b = refB?.trim().orEmpty()
        if (a.isNotEmpty() == b.isNotEmpty()) return true
        val requiredRef = if (a.isNotEmpty()) a else b
        if (requiredRef.isEmpty()) return true
        val matchTs = if (a.isNotEmpty()) tsB else tsA
        return !hasConflictingReferenceAmongPeers(hashes, timestamps, refs, matchHash, matchTs, requiredRef) &&
            !hasConflictingReferenceAmongPeers(hashes, timestamps, refs, matchHash, if (a.isNotEmpty()) tsA else tsB, requiredRef)
    }

    private fun uniqueDisambiguatedHash(
        contentHash: String,
        timestampMs: Long,
        usedHashes: Set<String>,
        fallbackKey: String
    ): String {
        var candidate = disambiguatedHash(contentHash, timestampMs)
        var attempt = 0L
        while (candidate != null && (candidate == contentHash || candidate in usedHashes)) {
            attempt++
            candidate = disambiguatedHash(candidate, timestampMs + attempt)
            if (attempt > 8L) break
        }
        if (candidate != null && candidate != contentHash && candidate !in usedHashes) return candidate
        var fallback = "$contentHash#$fallbackKey"
        var n = 0
        while (fallback in usedHashes) {
            n++
            fallback = "$contentHash#$fallbackKey#$n"
        }
        return fallback
    }

    fun insertTransaction(tx: StoredTransaction): Long = synchronized(writeLock) {
        insertRow(writableDatabase, tx)
    }

    fun insertTransactionsBatch(txs: List<StoredTransaction>): List<Long> = synchronized(writeLock) {
        if (txs.isEmpty()) return emptyList()
        val db = writableDatabase
        val ids = ArrayList<Long>(txs.size)
        db.beginTransaction()
        try {
            for (tx in txs) {
                ids.add(insertRow(db, tx))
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

    fun getAllLive(): List<StoredTransaction> = queryTransactions("WHERE is_deleted = 0 ")

    /** Returns every row including soft-deleted tombstones (used by auto-backup so restore does not resurrect deleted SMS). */
    fun getAllIncludingDeleted(): List<StoredTransaction> = queryTransactions("")

    private fun queryTransactions(whereClause: String): List<StoredTransaction> {
        val out = mutableListOf<StoredTransaction>()
        readableDatabase.rawQuery(
            "SELECT id, amount_paise, merchant, category, is_income, upi_ref, balance_paise, account_mask, bank_name, needs_review, payment_method, note, sender, timestamp_ms, content_hash, is_deleted, evidence_snippet, outcome_kind, confidence, review_reason, group_id, currency FROM transactions ${whereClause}ORDER BY timestamp_ms DESC",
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
                    isDeleted = c.getInt(15) != 0,
                    evidenceSnippet = if (c.isNull(16)) null else c.getString(16),
                    outcomeKind = if (c.isNull(17)) null else c.getString(17),
                    confidence = if (c.isNull(18)) null else c.getDouble(18),
                    reviewReason = if (c.isNull(19)) null else c.getString(19),
                    groupId = if (c.isNull(20)) null else c.getString(20),
                    currency = if (c.isNull(21)) "INR" else c.getString(21).ifBlank { "INR" }
                )
            }
        }
        return out
    }

    /** COUNT(*) over live rows (kharcha-native seam; avoids materializing all rows). */
    fun countLive(): Int = readableDatabase.rawQuery(
        "SELECT COUNT(*) FROM transactions WHERE is_deleted = 0", null
    ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    /** COUNT(*) over live needs-review rows (kharcha-native seam). */
    fun countNeedsReview(): Int = readableDatabase.rawQuery(
        "SELECT COUNT(*) FROM transactions WHERE is_deleted = 0 AND needs_review != 0", null
    ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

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

    /**
     * Like [updateTransaction] but leaves needs_review untouched, so a
     * field edit cannot silently clear a pending review. There is no
     * native user_edited column (that flag is TS-only), so no other
     * column is written either. Returns false when no row matches [id].
     *
     * The predicate is by id only, with NO `is_deleted` filter: a caller that
     * holds a soft-deleted id (rename, undo) updates that row too. The app's
     * category-rename planner only ever sees live rows because the seam has no
     * full listing, so soft-deleted rows keep the old category there;
     * docs/PORT-GOAL.md records that gap.
     */
    fun updateTransactionPreservingReview(
        id: Long,
        merchant: String,
        category: String,
        note: String?,
        isIncome: Boolean? = null
    ): Boolean = synchronized(writeLock) {
        val cv = ContentValues().apply {
            put("merchant", merchant)
            put("category", category)
            put("note", note)
            if (isIncome != null) {
                put("is_income", if (isIncome) 1 else 0)
            }
        }
        writableDatabase.update("transactions", cv, "id = ?", arrayOf(id.toString())) > 0
    }

    /**
     * Amount-only editor save. The amount must pass [isValidAmountPaise]
     * (positive, JS-safe); invalid input writes nothing. Targets a live row
     * only. `needs_review` is deliberately left untouched (see the
     * KharchaRepository KDoc: JS `updateTx` clears it, this port's editor
     * treats a correction as non-review). Returns true iff a row updated.
     */
    fun updateTransactionAmount(id: Long, amountPaise: Long): Boolean = synchronized(writeLock) {
        if (!isValidAmountPaise(amountPaise)) {
            false
        } else {
            val cv = ContentValues().apply { put("amount_paise", amountPaise) }
            writableDatabase.update(
                "transactions", cv, "id = ? AND is_deleted = 0", arrayOf(id.toString())
            ) > 0
        }
    }

    fun wipeAllTransactions() = synchronized(writeLock) {
        val db = writableDatabase
        // K6/MEDIUM-3: the three DELETEs are one transaction so process death
        // mid-wipe cannot leave queued bodies behind a cleared ledger.
        // VACUUM cannot run inside a transaction, so it stays after commit.
        db.beginTransaction()
        try {
            db.execSQL("DELETE FROM transactions")
            // Wipe deletes queued unrecognized bodies too (before VACUUM
            // below, so no queued body lingers in freed pages).
            InboxQueue.clearInbox(db)
            // v7 sharp edge: card bills must die with the wipe, before VACUUM.
            CardBillStore.clearCardBills(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        KharchaCapturePipeline.clearUnrecognized()
        db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        db.execSQL("VACUUM")
    }

    /**
     * Soft-deletes one live row. Returns the number of rows actually changed
     * (0 or 1): the WHERE pins `is_deleted = 0`, so a missing id or a repeated
     * delete is an honest no-op instead of a phantom success that Undo cannot
     * restore. `KharchaRepository.softDelete` exposes only the throw/no-throw
     * result for single-row callers; batch callers use [softDeleteAll] through
     * the seam, so the ledger's batch report and its Undo set come from the
     * honest per-id aggregate.
     */
    fun softDelete(id: Long): Int = synchronized(writeLock) {
        val cv = ContentValues().apply { put("is_deleted", 1) }
        writableDatabase.update(
            "transactions", cv, "id = ? AND is_deleted = 0", arrayOf(id.toString())
        )
    }

    /**
     * Batch [softDelete] in ONE transaction. Returns the real outcome, never
     * the requested count: ids that are missing or already deleted land in
     * [SoftDeleteOutcome.unchangedIds], and a repeated id cannot inflate the
     * total because the second update matches 0 rows.
     */
    fun softDeleteAll(ids: Collection<Long>): SoftDeleteOutcome = synchronized(writeLock) {
        val counts = LinkedHashMap<Long, Int>()
        if (ids.isNotEmpty()) {
            val db = writableDatabase
            val cv = ContentValues().apply { put("is_deleted", 1) }
            db.beginTransaction()
            try {
                for (id in ids) {
                    val changed = db.update(
                        "transactions", cv, "id = ? AND is_deleted = 0", arrayOf(id.toString())
                    )
                    counts[id] = (counts[id] ?: 0) + changed
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        softDeleteOutcome(counts)
    }

    /**
     * Undo of [softDelete]: only a currently soft-deleted row flips back.
     * Returns true iff a row was restored, so a repeated undo cannot claim
     * success for an already-live id.
     */
    fun restoreTransaction(id: Long): Boolean = synchronized(writeLock) {
        val cv = ContentValues().apply { put("is_deleted", 0) }
        writableDatabase.update(
            "transactions", cv, "id = ? AND is_deleted = 1", arrayOf(id.toString())
        ) > 0
    }

    /**
     * Identity re-key for an account merge. Every row (live or soft-deleted)
     * whose stored bank/mask satisfies [matches] is rewritten to
     * [newBank]/[newMask] with parameterized updates inside one transaction.
     * The caller supplies the canonical match predicate because account-key
     * normalization lives in the logic module, which the engine cannot
     * depend on. Returns rows changed; any failure rolls the whole batch back.
     */
    fun rekeyAccount(
        newBank: String?,
        newMask: String?,
        matches: (bank: String?, mask: String?) -> Boolean,
    ): Int = synchronized(writeLock) {
        val db = writableDatabase
        var changed = 0
        db.beginTransaction()
        try {
            val ids = mutableListOf<Long>()
            db.rawQuery("SELECT id, bank_name, account_mask FROM transactions", null).use { c ->
                while (c.moveToNext()) {
                    val bank = if (c.isNull(1)) null else c.getString(1)
                    val mask = if (c.isNull(2)) null else c.getString(2)
                    if (matches(bank, mask)) ids += c.getLong(0)
                }
            }
            val cv = ContentValues().apply {
                if (newBank == null) putNull("bank_name") else put("bank_name", newBank)
                if (newMask == null) putNull("account_mask") else put("account_mask", newMask)
            }
            for (id in ids) {
                changed += db.update("transactions", cv, "id = ?", arrayOf(id.toString()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        changed
    }

    /**
     * Wholesale-replace normalization (restore/merge/undo): legacy payloads
     * may repeat a non-placeholder capture hash (pre-v3 rows were booked
     * twice), which the unique index would reject wholesale. Consolidate
     * like the v2->v3 migration: same-hash peers inside the ±5min window
     * (compatible refs) are one payment, live preferred over soft-deleted;
     * distinct repeats (far apart or distinct refs) keep their own rows
     * under disambiguated hashes so restore reports what it kept.
     * Placeholder hashes stay exempt. Explicit-id repeats get the same
     * treatment for the PK.
     */
    private fun consolidateForReplace(txs: List<StoredTransaction>): List<StoredTransaction> {
        val kept = mutableListOf<StoredTransaction>()
        val keptOriginalHash = mutableListOf<String>()
        val usedHashes = mutableSetOf<String>()
        val allHashes = txs.map { it.contentHash }
        val allTimestamps = txs.map { it.timestampMs }
        val allRefs = txs.map { it.upiRef }
        for (tx in txs) {
            if (tx.contentHash.isEmpty() || tx.contentHash == "0") {
                kept.add(tx)
                keptOriginalHash.add(tx.contentHash)
                continue
            }
            var duplicatePos = -1
            for (i in kept.indices) {
                if (keptOriginalHash[i] != tx.contentHash) continue
                val peer = kept[i]
                if (canMatchConsolidationPeers(
                        allHashes, allTimestamps, allRefs, tx.contentHash,
                        peer.timestampMs, peer.upiRef, tx.timestampMs, tx.upiRef
                    )
                ) {
                    duplicatePos = i
                    break
                }
            }
            if (duplicatePos >= 0) {
                val peer = kept[duplicatePos]
                if (peer.isDeleted && !tx.isDeleted) {
                    kept[duplicatePos] = tx.copy(contentHash = peer.contentHash)
                }
                continue
            }
            val stored = if (tx.contentHash in usedHashes) {
                tx.copy(
                    contentHash = uniqueDisambiguatedHash(
                        tx.contentHash, tx.timestampMs, usedHashes, tx.id.toString()
                    )
                )
            } else {
                tx
            }
            usedHashes.add(stored.contentHash)
            kept.add(stored)
            keptOriginalHash.add(tx.contentHash)
        }
        val out = mutableListOf<StoredTransaction>()
        val idPos = mutableMapOf<Long, Int>()
        for (tx in kept) {
            if (tx.id <= 0L) {
                out.add(tx)
                continue
            }
            val pos = idPos[tx.id]
            if (pos == null) {
                idPos[tx.id] = out.size
                out.add(tx)
            } else if (out[pos].isDeleted && !tx.isDeleted) {
                out[pos] = tx
            }
        }
        return out
    }

    fun replaceTransactions(txs: List<StoredTransaction>) = synchronized(writeLock) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("transactions", null, null)
            for (tx in consolidateForReplace(txs)) {
                db.insertOrThrow("transactions", null, toContentValues(tx))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Single-row upsert inside an already-open transaction (caller holds
     * writeLock). id<=0 goes through [insertRow] (its capture-hash
     * disambiguation included); explicit-id updates/inserts that collide
     * on the unique content_hash index retry once under the same derived
     * hash insertRow uses, so distinct payments keep their own rows. A
     * second collision (or any other constraint failure) propagates so
     * the caller's transaction rolls back as a whole.
     */
    private fun upsertRow(db: SQLiteDatabase, tx: StoredTransaction) {
        if (tx.id <= 0L) {
            insertRow(db, tx)
            return
        }
        val exists = db.rawQuery(
            "SELECT 1 FROM transactions WHERE id = ? LIMIT 1",
            arrayOf(tx.id.toString())
        ).use { it.moveToFirst() }
        try {
            if (exists) {
                db.update("transactions", toContentValues(tx), "id = ?", arrayOf(tx.id.toString()))
            } else {
                db.insertOrThrow("transactions", null, toContentValues(tx))
            }
        } catch (e: SQLiteConstraintException) {
            if (tx.contentHash.isEmpty() || tx.contentHash == "0") throw e
            val derived = disambiguatedHash(tx.contentHash, tx.timestampMs) ?: throw e
            val retried = tx.copy(contentHash = derived)
            if (exists) {
                db.update("transactions", toContentValues(retried), "id = ?", arrayOf(tx.id.toString()))
            } else {
                db.insertOrThrow("transactions", null, toContentValues(retried))
            }
        }
    }

    /**
     * Scoped bulk-rule patch: update ONLY supplied fields on matching ids.
     * Rows and columns not named by a patch are left untouched (including
     * native backfills, unrelated rows, and is_deleted). Returns the number
     * of existing rows updated. One transaction; any failure rolls back all.
     */
    fun applyRuleFieldsPatch(patches: List<StoredRuleFieldPatch>): Int = synchronized(writeLock) {
        val db = writableDatabase
        var applied = 0
        db.beginTransaction()
        try {
            for (patch in patches) {
                if (patch.id <= 0L) continue
                val cv = ContentValues().apply {
                    patch.merchant?.let { put("merchant", it) }
                    patch.category?.let { put("category", it) }
                    patch.needsReview?.let { put("needs_review", if (it) 1 else 0) }
                }
                if (cv.size() == 0) continue
                applied += db.update("transactions", cv, "id = ?", arrayOf(patch.id.toString()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        applied
    }

    /**
     * Atomic ledger patch: upsert [rows] and delete [deleteIds] in ONE
     * transaction under writeLock. Every row not named by either list is
     * left untouched, including rows inserted after the caller's snapshot
     * (unlike [replaceTransactions], which rewrites the whole table). Ids
     * present in [rows] win over [deleteIds]; deletes run first so an
     * upsert can take a hash freed by this same patch. Any row failure
     * rolls the whole patch back — no partial apply. Returns the applied
     * count (rows upserted + rows actually deleted). Every persisted
     * StoredTransaction field is written exactly as given; the TS-only
     * userEdited flag has no native column and is not stored here.
     */
    fun applyLedgerPatch(rows: List<StoredTransaction>, deleteIds: List<Long>): Int =
        synchronized(writeLock) {
            val db = writableDatabase
            val payloadIds = rows.mapNotNull { if (it.id > 0L) it.id else null }.toSet()
            var applied = 0
            db.beginTransaction()
            try {
                for (id in deleteIds.distinct()) {
                    if (id <= 0L || id in payloadIds) continue
                    applied += db.delete("transactions", "id = ?", arrayOf(id.toString()))
                }
                for (tx in rows) {
                    upsertRow(db, tx)
                    applied += 1
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            applied
        }

    fun insertCardBill(bill: StoredCardBill): Long =
        CardBillStore.insertCardBill(writableDatabase, bill)

    fun getCardBills(limit: Int): List<StoredCardBill> =
        CardBillStore.listCardBills(readableDatabase, limit)

    fun setInboxOutcome(id: Long, kind: String?, reason: String?) = synchronized(writeLock) {
        val cv = ContentValues().apply {
            if (kind != null) put("kind", kind) else putNull("kind")
            if (reason != null) put("reason", reason) else putNull("reason")
        }
        writableDatabase.update("unrecognized_inbox", cv, "id = ?", arrayOf(id.toString()))
    }
}

/**
 * Parsed-fields-only card-bill store (v7 §2). Dedupe key is the memo unique
 * index; the pre-check uses `IS` so rows with NULL figures (distinct under
 * a plain UNIQUE index in SQLite) still dedupe across drain rescans.
 */
object CardBillStore {

    private const val MAX_LIST_LIMIT = 200
    private val lock = Any()

    fun insertCardBill(db: SQLiteDatabase, bill: StoredCardBill): Long = synchronized(lock) {
        val clauses = mutableListOf("sender = ?")
        val args = mutableListOf(bill.sender)
        fun addNullable(column: String, value: String?) {
            if (value == null) {
                clauses += "$column IS NULL"
            } else {
                clauses += "$column = ?"
                args += value
            }
        }
        addNullable("account_mask", bill.accountMask)
        addNullable("total_due_paise", bill.totalDuePaise?.toString())
        addNullable("min_due_paise", bill.minDuePaise?.toString())
        addNullable("due_ms", bill.dueMs?.toString())
        clauses += "received_ms = ?"
        args += bill.receivedMs.toString()
        db.rawQuery(
            "SELECT id FROM card_bills WHERE ${clauses.joinToString(" AND ")} LIMIT 1",
            args.toTypedArray()
        ).use { c ->
            if (c.moveToFirst()) return c.getLong(0)
        }
        val cv = ContentValues().apply {
            put("sender", bill.sender)
            if (bill.bankName != null) put("bank_name", bill.bankName) else putNull("bank_name")
            if (bill.accountMask != null) put("account_mask", bill.accountMask) else putNull("account_mask")
            if (bill.totalDuePaise != null) put("total_due_paise", bill.totalDuePaise) else putNull("total_due_paise")
            if (bill.minDuePaise != null) put("min_due_paise", bill.minDuePaise) else putNull("min_due_paise")
            if (bill.dueMs != null) put("due_ms", bill.dueMs) else putNull("due_ms")
            put("received_ms", bill.receivedMs)
        }
        db.insertWithOnConflict("card_bills", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun listCardBills(db: SQLiteDatabase, limit: Int): List<StoredCardBill> {
        val clamped = limit.coerceIn(1, MAX_LIST_LIMIT)
        val out = mutableListOf<StoredCardBill>()
        db.rawQuery(
            "SELECT id, sender, bank_name, account_mask, total_due_paise, min_due_paise, due_ms, received_ms FROM card_bills ORDER BY received_ms DESC, id DESC LIMIT ?",
            arrayOf(clamped.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out += StoredCardBill(
                    id = c.getLong(0),
                    sender = c.getString(1),
                    bankName = if (c.isNull(2)) null else c.getString(2),
                    accountMask = if (c.isNull(3)) null else c.getString(3),
                    totalDuePaise = if (c.isNull(4)) null else c.getLong(4),
                    minDuePaise = if (c.isNull(5)) null else c.getLong(5),
                    dueMs = if (c.isNull(6)) null else c.getLong(6),
                    receivedMs = c.getLong(7)
                )
            }
        }
        return out
    }

    fun clearCardBills(db: SQLiteDatabase) = synchronized(lock) {
        db.delete("card_bills", null, null)
        Unit
    }
}

/**
 * Honest outcome of a soft-delete batch. SQLite's UPDATE reports a matched row
 * even when the written value is unchanged, so the batch statements pin
 * `is_deleted = 0` and only a positive count lands in [deletedIds]: those are
 * the rows Undo can really restore.
 */
data class SoftDeleteOutcome(val deletedIds: List<Long>, val unchangedIds: List<Long>) {
    val changedCount: Int get() = deletedIds.size
    val unchangedCount: Int get() = unchangedIds.size
}

/**
 * Splits per-id UPDATE counts into rows that really changed and no-ops.
 * Insertion order is preserved, so a batch report follows the requested ids.
 */
fun softDeleteOutcome(counts: Map<Long, Int>): SoftDeleteOutcome =
    SoftDeleteOutcome(
        deletedIds = counts.filterValues { it > 0 }.keys.toList(),
        unchangedIds = counts.filterValues { it <= 0 }.keys.toList(),
    )

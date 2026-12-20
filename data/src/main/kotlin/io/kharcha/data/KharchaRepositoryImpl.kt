package io.kharcha.data

import android.content.Context
import io.kharcha.engine.InboxItem
import io.kharcha.engine.InboxQueue
import io.kharcha.engine.KharchaDb
import io.kharcha.engine.KharchaNotificationListenerService
import io.kharcha.engine.StoredCardBill
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * [KharchaRepository] over the existing `KharchaDb` (SQLite v7, PORT_PLAN §4).
 * Android glue only — all mapping/counting decisions live in
 * [RepositoryPureLogic.kt] so they are JVM-testable.
 */
class KharchaRepositoryImpl(
    context: Context,
    private val settingsStore: SettingsStore = SettingsStore(context),
) : KharchaRepository {

    private val appContext: Context = context.applicationContext
    private val db: KharchaDb = KharchaDb.getInstance(appContext)

    /** Persisted-counter writes only; see [updateTransaction]. */
    private val counterScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** `getAllLive()` already filters `is_deleted = 0`; [liveOnly] is a cheap guard. */
    override fun liveTransactions(): List<StoredTransaction> = liveOnly(db.getAllLive())

    override fun transactionCount(): Int = db.countLive()

    override fun needsReviewCount(): Int = db.countNeedsReview()

    override fun cardBills(limit: Int): List<StoredCardBill> = db.getCardBills(limit)

    /**
     * Rows pass through [normalizedForInsert]: the DB stores `contentHash`
     * verbatim (no computation in `insertTransaction`/`insertTransactionsBatch`),
     * so blank hashes become the manual-entry placeholder "0" and real hashes
     * are preserved.
     */
    override fun insertTransactions(rows: List<StoredTransaction>): List<Long> =
        db.insertTransactionsBatch(rows.map { it.normalizedForInsert() })

    /**
     * JS `updateTx` classification site: `wasNeedsReview`/`fieldChanged`
     * come from a pre-read of the live row (JS `prev.find(...)`), the kind
     * from [correctionKindForUpdate], and the persisted counter increments
     * only after the DB write succeeds (JS applied optimistically and
     * rolled back on native failure; here there is nothing to roll back).
     * Quirks vs JS: the pre-read+update pair is not atomic (no shared lock
     * with the engine write), and the counter increment is fire-and-forget
     * on [counterScope] because this seam is synchronous while
     * [SettingsStore] writes are suspend — process death between the DB
     * write and the DataStore edit loses the count. Two rapid saves cannot
     * lose an increment: each edit is an atomic read-modify-write and +1s
     * commute.
     */
    override fun updateTransaction(
        id: Long,
        merchant: String,
        category: String,
        note: String?,
        isIncome: Boolean?,
    ): Boolean {
        val current = db.getAllLive().firstOrNull { it.id == id }
        val kind = correctionKindForUpdate(current, merchant, category, note, isIncome)
        val updated = db.updateTransaction(id, merchant, category, note, isIncome) > 0
        if (updated && kind != null) {
            counterScope.launch {
                runCatching { settingsStore.incrementCorrectionEvent(kind) }
            }
        }
        return updated
    }

    /** No classification by design — see the interface KDoc. */
    override fun updateTransactionPreservingReview(
        id: Long,
        merchant: String,
        category: String,
        note: String?,
        isIncome: Boolean?,
    ): Boolean = db.updateTransactionPreservingReview(id, merchant, category, note, isIncome)

    override fun unrecognizedInbox(limit: Int): List<InboxItem> =
        InboxQueue.listUnrecognized(db.readableDatabase, limit)

    /**
     * Delegates verbatim: KharchaDb writes the `kind`/`reason` columns
     * (null -> SQL NULL) and returns the affected-row count, which this
     * Unit seam discards. Row `status` is untouched.
     */
    override fun setInboxOutcome(id: Long, kind: String?, reason: String?) {
        db.setInboxOutcome(id, kind, reason)
    }

    override fun setInboxStatus(id: Long, status: String) {
        InboxQueue.setInboxStatus(db.writableDatabase, id, status)
    }

    override fun softDelete(id: Long) {
        db.softDelete(id)
    }

    override fun wipeAll() = db.wipeAllTransactions()

    /**
     * Engine semantics (KharchaEngineModule parity): true only when the
     * service is actually CONNECTED — enabled-but-disconnected reports
     * false (the JS "Reconnecting…" state), unlike a Settings.Secure
     * substring check.
     */
    override fun isNotificationListenerBound(): Boolean =
        KharchaNotificationListenerService.isBound()
}

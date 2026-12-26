package io.kharcha.data

import android.content.Context
import io.kharcha.engine.InboxItem
import io.kharcha.engine.InboxQueue
import io.kharcha.engine.KharchaCapturePipeline
import io.kharcha.engine.KharchaDb
import io.kharcha.engine.KharchaNotificationListenerService
import io.kharcha.engine.SoftDeleteOutcome
import io.kharcha.engine.StoredCardBill
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.AccountIdentityInput
import io.kharcha.logic.AccountKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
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
        db.insertTransactionsBatch(rows.map { it.normalizedForInsert() }).also { ids ->
            if (ids.isNotEmpty()) KharchaCapturePipeline.noteTransactionChanged()
        }

    /**
     * Backup restore: rows already carry the ids the backup recorded, so they
     * are not renormalized (the table is emptied first, and keeping ids keeps
     * goal links valid). The engine call is one SQLite transaction.
     */
    override fun replaceTransactions(rows: List<StoredTransaction>) {
        db.replaceTransactions(rows)
        KharchaCapturePipeline.noteTransactionChanged()
    }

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
        if (updated) {
            KharchaCapturePipeline.noteTransactionChanged()
        }
        if (updated && kind != null) {
            counterScope.launch {
                runCatching { settingsStore.incrementCorrectionEvent(kind) }
                    .onFailure { if (it is CancellationException) throw it }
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
    ): Boolean = db.updateTransactionPreservingReview(id, merchant, category, note, isIncome).also {
        if (it) KharchaCapturePipeline.noteTransactionChanged()
    }

    override fun updateTransactionAmount(id: Long, amountPaise: Long): Boolean =
        db.updateTransactionAmount(id, amountPaise).also {
            if (it) KharchaCapturePipeline.noteTransactionChanged()
        }

    override fun restoreTransaction(id: Long): Boolean = db.restoreTransaction(id).also {
        if (it) KharchaCapturePipeline.noteTransactionChanged()
    }

    /**
     * Parses both keys with the ported [AccountKey] canonicalizer, then asks
     * [KharchaDb.rekeyAccount] to rewrite every matching row (deleted ones
     * included). Invalid keys and canonical self-merges are no-ops, exactly
     * like JS `mergeAccountTxs`.
     */
    override fun rekeyAccount(oldKey: String, newKey: String): Int {
        val from = rekeyIdentity(oldKey) ?: return 0
        val to = rekeyIdentity(newKey) ?: return 0
        if (from.canonicalKey == to.canonicalKey) return 0
        return db.rekeyAccount(newBank = to.bank, newMask = to.mask) { bank, mask ->
            transactionBelongsToAccount(bank, mask, from.canonicalKey)
        }.also { count ->
            if (count > 0) KharchaCapturePipeline.noteTransactionChanged()
        }
    }

    override fun unrecognizedInbox(limit: Int): List<InboxItem> =
        InboxQueue.listUnrecognized(db.readableDatabase, limit)

    /**
     * Delegates verbatim: KharchaDb writes the `kind`/`reason` columns
     * (null -> SQL NULL) and returns the affected-row count, which this
     * Unit seam discards. Row `status` is untouched.
     */
    override fun setInboxOutcome(id: Long, kind: String?, reason: String?) {
        db.setInboxOutcome(id, kind, reason)
        KharchaCapturePipeline.noteUnrecognizedChanged()
    }

    override fun setInboxStatus(id: Long, status: String) {
        InboxQueue.setInboxStatus(db.writableDatabase, id, status)
        KharchaCapturePipeline.noteUnrecognizedChanged()
    }

    override fun softDelete(id: Long) {
        db.softDelete(id)
        KharchaCapturePipeline.noteTransactionChanged()
    }

    /** One transaction in [KharchaDb.softDeleteAll]; the outcome is already honest. */
    override fun softDeleteAll(ids: List<Long>): SoftDeleteOutcome = db.softDeleteAll(ids).also {
        if (it.deletedIds.isNotEmpty()) KharchaCapturePipeline.noteTransactionChanged()
    }

    override fun wipeAll() {
        db.wipeAllTransactions()
        KharchaCapturePipeline.noteTransactionChanged()
        KharchaCapturePipeline.noteUnrecognizedChanged()
    }

    /**
     * Engine semantics (KharchaEngineModule parity): true only when the
     * service is actually CONNECTED — enabled-but-disconnected reports
     * false (the JS "Reconnecting…" state), unlike a Settings.Secure
     * substring check.
     */
    override fun isNotificationListenerBound(): Boolean =
        KharchaNotificationListenerService.isBound()

    override val transactionRevisions: Flow<Long> = KharchaCapturePipeline.transactionRevisions

    override val cardBillRevisions: Flow<Long> = KharchaCapturePipeline.cardBillRevisions

    override val unrecognizedRevisions: Flow<Long> = KharchaCapturePipeline.unrecognizedRevisions
}

/** Canonical identity of an account key, plus the normalized bank/mask to write. */
internal data class RekeyIdentity(val canonicalKey: String, val bank: String, val mask: String)

/**
 * Canonicalizes a user-supplied `bank|mask` key with the ported [AccountKey]
 * helpers. Null for unparseable keys (and for an empty identity), so callers
 * can treat invalid input as a no-op instead of writing junk.
 */
internal fun rekeyIdentity(key: String?): RekeyIdentity? {
    val parsed = AccountKey.parseAccountKey(key) ?: return null
    val canonical = AccountKey.accountKeyFor(AccountIdentityInput(parsed.bank, parsed.mask)) ?: return null
    return RekeyIdentity(canonicalKey = canonical, bank = parsed.bank, mask = parsed.mask)
}

/** True when a stored row's bank/mask identity is exactly [sourceCanonicalKey]. */
internal fun transactionBelongsToAccount(
    bank: String?,
    mask: String?,
    sourceCanonicalKey: String,
): Boolean = AccountKey.accountKeyFor(AccountIdentityInput(bank, mask)) == sourceCanonicalKey

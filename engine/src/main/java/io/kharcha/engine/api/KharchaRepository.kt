package io.kharcha.engine.api

import io.kharcha.engine.InboxItem
import io.kharcha.engine.SoftDeleteOutcome
import io.kharcha.engine.StoredCardBill
import io.kharcha.engine.StoredTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** JS `Number.MAX_SAFE_INTEGER`: the largest paise value JS round-trips exactly. */
const val MAX_SAFE_AMOUNT_PAISE: Long = 9_007_199_254_740_991L

/** True for a positive, JS-safe whole number of paise (the JS `updateTx` amount gate). */
fun isValidAmountPaise(amountPaise: Long): Boolean = amountPaise in 1..MAX_SAFE_AMOUNT_PAISE

/**
 * The seam (PORT_PLAN §3): plain-Kotlin replacement for the Expo bridge
 * contract in `kharcha/modules/kharcha-engine/index.ts`. UI and data
 * layers depend only on this interface; the implementation wraps
 * `KharchaDb` (same SQLite schema v7, same `kharcha_core.db`).
 */
interface KharchaRepository {
    /** All live (non-deleted) transactions, newest first — `KharchaDb.getAllLive()` order. */
    fun liveTransactions(): List<StoredTransaction>

    fun transactionCount(): Int

    fun needsReviewCount(): Int

    fun cardBills(limit: Int = 200): List<StoredCardBill>

    fun insertTransactions(rows: List<StoredTransaction>): List<Long>

    /**
     * Wholesale replace of the transactions table (backup restore): deletes
     * every row, then inserts [rows] in one SQLite transaction. Ids are kept
     * so goal `linkedTxIds` and other id references survive a restore. A
     * constraint failure rolls the whole replace back and throws.
     */
    fun replaceTransactions(rows: List<StoredTransaction>)

    /**
     * Editor save (JS `updateTx`): writes merchant/category/note/isIncome
     * and clears `needs_review`. `isIncome == null` leaves the stored flag
     * untouched. Returns true iff a row was updated.
     *
     * Correction counters: the implementation classifies the save from a
     * pre-read of the live row (`wasNeedsReview`, any-field-changed) and,
     * on a successful update with a non-null kind, increments the persisted
     * persisted correction counters. The seam carries no amount, so
     * JS's amount-change/userEdited/merchant-learning side effects are NOT
     * part of this call.
     */
    fun updateTransaction(id: Long, merchant: String, category: String, note: String?, isIncome: Boolean?): Boolean

    /**
     * Like [updateTransaction] but leaves `needs_review` untouched, so a
     * field edit cannot silently clear a pending review. No correction
     * classification/increment: this is not a review outcome (the row stays
     * flagged for a later clearing save). Returns true iff a row updated.
     */
    fun updateTransactionPreservingReview(id: Long, merchant: String, category: String, note: String?, isIncome: Boolean?): Boolean

    /**
     * Amount-only editor save. [amountPaise] must pass [isValidAmountPaise]
     * (positive and JS-safe); invalid input writes nothing and returns false.
     * Only a live row is targeted.
     *
     * `needs_review` is PRESERVED. JS `updateTx` clears it on every editor
     * save, but this port's editor treats a field correction as a non-review
     * outcome (the same policy as [updateTransactionPreservingReview]), so an
     * amount edit cannot silently clear a pending review. Returns true iff a
     * row was updated.
     */
    fun updateTransactionAmount(id: Long, amountPaise: Long): Boolean

    /**
     * Undo of [softDelete]: clears `is_deleted` on a soft-deleted row.
     * Returns true iff a deleted row was actually restored; a live or
     * unknown id reports false instead of claiming success.
     */
    fun restoreTransaction(id: Long): Boolean

    /**
     * Re-keys every transaction (live or soft-deleted) whose canonical
     * `(bank_name, account_mask)` identity equals [oldKey] onto [newKey]'s
     * bank/mask. Both keys go through the ported `AccountKey` canonicalizer;
     * an unparseable key or equal canonical keys is a no-op returning 0.
     * Returns the number of rows changed (used to report an account merge).
     */
    fun rekeyAccount(oldKey: String, newKey: String): Int

    /**
     * Unrecognized-inbox rows, newest first, limit clamped by the queue
     * (1..200). Items carry sender/body/receivedMs/status — the queue
     * listing does not select kind/reason.
     */
    fun unrecognizedInbox(limit: Int): List<InboxItem>

    /**
     * Writes the inbox row's `kind`/`reason` outcome columns (null clears
     * to SQL NULL). NOTE: this does NOT change the row's `status`
     * (pending/taught/dismissed) — KharchaDb.setInboxOutcome semantics,
     * matching the capture pipeline's parse-outcome stamping.
     */
    fun setInboxOutcome(id: Long, kind: String?, reason: String?)

    /**
     * Transitions an inbox row's `status` (`pending` / `taught` / `dismissed`).
     */
    fun setInboxStatus(id: Long, status: String)

    /**
     * Soft-deletes one live row. A missing or already-deleted id is a no-op:
     * this returns Unit, so it carries no success signal. Batch callers that
     * must report honestly use [softDeleteAll].
     */
    fun softDelete(id: Long)

    /**
     * Batch soft-delete in one transaction. Returns the real outcome, never
     * the requested count: [SoftDeleteOutcome.deletedIds] are the rows that
     * actually changed (the only ids Undo can restore) and missing/already
     * deleted ids land in [SoftDeleteOutcome.unchangedIds]. A repeated id
     * cannot inflate the total. Any storage failure rolls the batch back and
     * throws.
     */
    fun softDeleteAll(ids: List<Long>): SoftDeleteOutcome

    fun wipeAll()

    /** Notification-listener bound state (Settings "Active/Reconnecting…" parity). */
    fun isNotificationListenerBound(): Boolean

    /** Monotonic revision emitted when realtime capture persists a transaction. */
    val transactionRevisions: Flow<Long> get() = emptyFlow()

    /** Monotonic revision emitted when realtime capture persists a card bill. */
    val cardBillRevisions: Flow<Long> get() = emptyFlow()

    /** Monotonic revision emitted when the unrecognized inbox changes. */
    val unrecognizedRevisions: Flow<Long> get() = emptyFlow()
}

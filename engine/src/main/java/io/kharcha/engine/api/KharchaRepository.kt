package io.kharcha.engine.api

import io.kharcha.engine.InboxItem
import io.kharcha.engine.StoredCardBill
import io.kharcha.engine.StoredTransaction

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

    fun softDelete(id: Long)

    fun wipeAll()

    /** Notification-listener bound state (Settings "Active/Reconnecting…" parity). */
    fun isNotificationListenerBound(): Boolean
}

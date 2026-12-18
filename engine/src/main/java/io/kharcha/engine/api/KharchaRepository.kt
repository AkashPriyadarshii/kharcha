package io.kharcha.engine.api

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

    fun softDelete(id: Long)

    fun wipeAll()

    /** Notification-listener bound state (Settings "Active/Reconnecting…" parity). */
    fun isNotificationListenerBound(): Boolean
}

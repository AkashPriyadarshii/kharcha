package io.kharcha.data

import android.content.Context
import android.provider.Settings
import io.kharcha.engine.KharchaDb
import io.kharcha.engine.StoredCardBill
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository

/**
 * [KharchaRepository] over the existing `KharchaDb` (SQLite v7, PORT_PLAN §4).
 * Android glue only — all mapping/counting decisions live in
 * [RepositoryPureLogic.kt] so they are JVM-testable.
 */
class KharchaRepositoryImpl(context: Context) : KharchaRepository {

    private val appContext: Context = context.applicationContext
    private val db: KharchaDb = KharchaDb.getInstance(appContext)

    /** `getAllLive()` already filters `is_deleted = 0`; [liveOnly] is a cheap guard. */
    override fun liveTransactions(): List<StoredTransaction> = liveOnly(db.getAllLive())

    override fun transactionCount(): Int = liveTransactions().size

    override fun needsReviewCount(): Int = needsReviewCountOf(db.getAllLive())

    override fun cardBills(limit: Int): List<StoredCardBill> = db.getCardBills(limit)

    /**
     * Rows pass through [normalizedForInsert]: the DB stores `contentHash`
     * verbatim (no computation in `insertTransaction`/`insertTransactionsBatch`),
     * so blank hashes become the manual-entry placeholder "0" and real hashes
     * are preserved.
     */
    override fun insertTransactions(rows: List<StoredTransaction>): List<Long> =
        db.insertTransactionsBatch(rows.map { it.normalizedForInsert() })

    override fun softDelete(id: Long) {
        db.softDelete(id)
    }

    override fun wipeAll() = db.wipeAllTransactions()

    override fun isNotificationListenerBound(): Boolean {
        val setting = Settings.Secure.getString(
            appContext.contentResolver, "enabled_notification_listeners"
        )
        return isNotificationListenerBoundIn(setting, appContext.packageName)
    }
}

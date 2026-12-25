package io.kharcha.nativeapp.screenshot

import io.kharcha.engine.InboxItem
import io.kharcha.engine.SoftDeleteOutcome
import io.kharcha.engine.StoredCardBill
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.engine.api.isValidAmountPaise
import io.kharcha.logic.AccountIdentityInput
import io.kharcha.logic.AccountKey

/**
 * TEST/PREVIEW DATA ONLY — clearly fake rows for screenshot and unit tests.
 * Lives under `src/test/` so it never ships in release DEX.
 */
class FakeKharchaRepository : KharchaRepository {
    private fun row(
        id: Long,
        amountPaise: Long,
        merchant: String,
        category: String,
        isIncome: Boolean,
        daysAgoMs: Long,
        needsReview: Boolean = false,
        reviewReason: String? = null,
    ): StoredTransaction =
        StoredTransaction(
            id = id,
            amountPaise = amountPaise,
            merchant = merchant,
            category = category,
            isIncome = isIncome,
            upiRef = null,
            balancePaise = null,
            accountMask = null,
            bankName = null,
            needsReview = needsReview,
            reviewReason = reviewReason,
            paymentMethod = "UPI",
            note = null,
            sender = "PREVIEW",
            timestampMs = PREVIEW_NOW_MS - daysAgoMs,
            contentHash = "preview-$id",
            isDeleted = false,
        )

    // Mutable preview state so wave-3 actions (approve/fix/delete/save) are
    // exercisable in tests; semantics mirror engine KharchaDb (update clears
    // needs_review, preserving variant leaves it, hash "0" rows never dedupe).
    private val rows = mutableListOf(
        row(1L, 45_000L, "Swiggy", "Food", isIncome = false, daysAgoMs = 0L),
        row(2L, 1_200_000L, "Salary — Acme", "Income", isIncome = true, daysAgoMs = 86_400_000L),
        row(3L, 12_550L, "Uber", "Travel", isIncome = false, daysAgoMs = 2 * 86_400_000L, needsReview = true, reviewReason = "uncorroborated"),
        // Worst-case preview rows (aiforui /break-ui): 48-char unbroken merchant,
        // ₹0 amount, missing category, and 999,999,999 paise must not clip/overlap.
        row(4L, 999_999_999L, "AMAZONMARKETPLACEPRIVATELIMITEDPURCHASE", "Shopping", isIncome = false, daysAgoMs = 3 * 86_400_000L),
        row(5L, 0L, "Zero-value reversal", "", isIncome = true, daysAgoMs = 4 * 86_400_000L),
    )

    private val inbox = mutableListOf(
        InboxItem(
            id = 11L,
            sender = "VMHDFCBK",
            body = "Preview: could not read this prepaid card message.",
            receivedMs = PREVIEW_NOW_MS - 86_400_000L,
            status = "pending",
        ),
    )

    private var nextId = 100L

    override fun liveTransactions(): List<StoredTransaction> = rows.filter { !it.isDeleted }
    override fun transactionCount(): Int = rows.count { !it.isDeleted }
    override fun needsReviewCount(): Int = rows.count { !it.isDeleted && it.needsReview }
    override fun cardBills(limit: Int): List<StoredCardBill> = emptyList()
    override fun insertTransactions(rows: List<StoredTransaction>): List<Long> =
        rows.map { incoming ->
            val stored = incoming.copy(id = nextId++, isDeleted = false)
            this.rows.add(0, stored)
            stored.id
        }
    override fun replaceTransactions(rows: List<StoredTransaction>) {
        this.rows.clear()
        this.rows.addAll(rows)
        nextId = (rows.maxOfOrNull { it.id } ?: 0L) + 1
    }
    override fun softDelete(id: Long) {
        val index = rows.indexOfFirst { it.id == id }
        if (index >= 0) rows[index] = rows[index].copy(isDeleted = true)
    }
    override fun softDeleteAll(ids: List<Long>): SoftDeleteOutcome {
        val deleted = mutableListOf<Long>()
        val unchanged = mutableListOf<Long>()
        for (id in ids) {
            val index = rows.indexOfFirst { it.id == id && !it.isDeleted }
            if (index >= 0) {
                rows[index] = rows[index].copy(isDeleted = true)
                deleted += id
            } else {
                unchanged += id
            }
        }
        return SoftDeleteOutcome(deletedIds = deleted, unchangedIds = unchanged)
    }
    override fun restoreTransaction(id: Long): Boolean {
        val index = rows.indexOfFirst { it.id == id && it.isDeleted }
        if (index < 0) return false
        rows[index] = rows[index].copy(isDeleted = false)
        return true
    }
    override fun updateTransactionAmount(id: Long, amountPaise: Long): Boolean {
        if (!isValidAmountPaise(amountPaise)) return false
        val index = rows.indexOfFirst { it.id == id && !it.isDeleted }
        if (index < 0) return false
        rows[index] = rows[index].copy(amountPaise = amountPaise)
        return true
    }
    override fun rekeyAccount(oldKey: String, newKey: String): Int {
        val from = AccountKey.parseAccountKey(oldKey) ?: return 0
        val to = AccountKey.parseAccountKey(newKey) ?: return 0
        val source = AccountKey.accountKeyFor(AccountIdentityInput(from.bank, from.mask)) ?: return 0
        val target = AccountKey.accountKeyFor(AccountIdentityInput(to.bank, to.mask)) ?: return 0
        if (source == target) return 0
        var changed = 0
        for (i in rows.indices) {
            val row = rows[i]
            val key = AccountKey.accountKeyFor(AccountIdentityInput(row.bankName, row.accountMask))
            if (key == source) {
                rows[i] = row.copy(bankName = to.bank, accountMask = to.mask)
                changed++
            }
        }
        return changed
    }
    override fun wipeAll() {
        rows.clear()
        inbox.clear()
    }
    override fun isNotificationListenerBound(): Boolean = false

    override fun updateTransaction(id: Long, merchant: String, category: String, note: String?, isIncome: Boolean?): Boolean =
        applyUpdate(id, merchant, category, note, isIncome, clearReview = true)

    override fun updateTransactionPreservingReview(id: Long, merchant: String, category: String, note: String?, isIncome: Boolean?): Boolean =
        applyUpdate(id, merchant, category, note, isIncome, clearReview = false)

    private fun applyUpdate(id: Long, merchant: String, category: String, note: String?, isIncome: Boolean?, clearReview: Boolean): Boolean {
        val index = rows.indexOfFirst { it.id == id && !it.isDeleted }
        if (index < 0) return false
        val current = rows[index]
        rows[index] = current.copy(
            merchant = merchant,
            category = category,
            note = note,
            isIncome = isIncome ?: current.isIncome,
            needsReview = if (clearReview) false else current.needsReview,
        )
        return true
    }

    override fun unrecognizedInbox(limit: Int): List<InboxItem> =
        inbox.filter { it.status == "pending" }.take(limit.coerceAtLeast(1))

    override fun setInboxOutcome(id: Long, kind: String?, reason: String?) {
        // Real KharchaDb.setInboxOutcome updates kind/reason only, not status.
    }

    override fun setInboxStatus(id: Long, status: String) {
        val index = inbox.indexOfFirst { it.id == id }
        if (index >= 0) inbox[index] = inbox[index].copy(status = status)
    }

    private companion object {
        // 19 Dec 2026, deterministic for previews.
        const val PREVIEW_NOW_MS = 179_772_480_000L
    }
}

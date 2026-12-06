package expo.modules.kharchaengine

import android.content.Context
import uniffi.kharcha_core.CaptureDecision
import uniffi.kharcha_core.RuleCondition
import uniffi.kharcha_core.SmartRule
import uniffi.kharcha_core.applySmartRules
import uniffi.kharcha_core.checkCapture
import uniffi.kharcha_core.parseCapture

object KharchaCapturePipeline {

    private val BUILTIN_RULES = listOf(
        SmartRule("b1", RuleCondition.Contains("swiggy instamart"), "Groceries", "Swiggy Instamart", 10),
        SmartRule("b2", RuleCondition.Contains("zepto"), "Groceries", "Zepto", 10),
        SmartRule("b3", RuleCondition.Contains("blinkit"), "Groceries", "Blinkit", 10),
        SmartRule("b4", RuleCondition.Contains("swiggy"), "Food", "Swiggy", 5),
        SmartRule("b5", RuleCondition.Contains("zomato"), "Food", "Zomato", 5),
        SmartRule("b6", RuleCondition.Contains("netflix"), "Subscriptions", "Netflix", 8),
        SmartRule("b7", RuleCondition.Contains("spotify"), "Subscriptions", "Spotify", 8),
        SmartRule("b8", RuleCondition.Contains("uber"), "Travel", "Uber", 5),
        SmartRule("b9", RuleCondition.Contains("ola"), "Travel", "Ola", 5),
        SmartRule("b10", RuleCondition.Contains("amazon"), "Shopping", "Amazon", 4)
    )

    @Synchronized
    fun ingest(context: Context, body: String, sender: String, timestampMs: Long): StoredTransaction? {
        val hit = parseCapture(body, sender, timestampMs) ?: return null
        val db = KharchaDb.getInstance(context.applicationContext)
        val livePairs = db.queryLiveRowsForDedupe(hit.payment.upiRef, hit.timestampMs)
        val existingRows = livePairs.map { it.second }

        val decision = checkCapture(
            candidateRef = hit.payment.upiRef,
            amountPaise = hit.payment.amountPaise,
            isIncome = hit.payment.isIncome,
            txnMs = hit.timestampMs,
            candidateHash = hit.contentHash,
            existing = existingRows
        )

        return when (decision) {
            is CaptureDecision.Skip -> {
                if (decision.backfillRef && hit.payment.upiRef != null && livePairs.isNotEmpty()) {
                    db.backfillUpiRef(livePairs.first().first, hit.payment.upiRef!!)
                }
                null
            }
            is CaptureDecision.Insert -> {
                val ruleMatch = applySmartRules(hit.payment.merchant, BUILTIN_RULES)
                val merchant = ruleMatch?.normalizedMerchant ?: hit.payment.merchant
                val category = if (hit.payment.isIncome) "Income" else (ruleMatch?.category ?: "Other")
                val row = StoredTransaction(
                    id = 0L,
                    amountPaise = hit.payment.amountPaise,
                    merchant = merchant,
                    category = category,
                    isIncome = hit.payment.isIncome,
                    upiRef = hit.payment.upiRef,
                    balancePaise = hit.payment.balancePaise,
                    accountMask = hit.payment.accountMask,
                    bankName = hit.payment.bankName,
                    needsReview = hit.payment.needsReview,
                    paymentMethod = hit.payment.paymentMethod,
                    note = hit.payment.note,
                    sender = hit.sender,
                    timestampMs = hit.timestampMs,
                    contentHash = hit.contentHash.toString(),
                    isDeleted = false
                )
                val id = db.insertTransaction(row)
                row.copy(id = id)
            }
        }
    }
}

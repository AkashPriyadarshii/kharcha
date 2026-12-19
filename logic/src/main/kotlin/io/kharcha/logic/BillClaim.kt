package io.kharcha.logic

import java.util.Locale

data class BillClaimTxLike(
    val id: String? = null,
    val merchant: String,
    val amountPaise: Long,
    val isIncome: Boolean,
    val category: String,
    val timestampMs: Long,
    val isDeleted: Boolean? = null,
)

enum class BillClaimKind { EXACT, PRICE_CHANGE }

data class BillChargeClaim(
    val kind: BillClaimKind,
    val txId: String,
    val dueMs: Long,
    val amountPaise: Long,
    val expectedPaise: Long? = null,
)

sealed interface BillClaim {
    val txId: String
    val dueMs: Long

    data class Exact(
        override val txId: String,
        override val dueMs: Long,
        val amountPaise: Long,
    ) : BillClaim

    data class PriceChange(
        override val txId: String,
        override val dueMs: Long,
        val expectedPaise: Long,
        val actualPaise: Long,
    ) : BillClaim
}

object BillClaims {
    const val BAND_MS: Long = 5 * 86_400_000L

    private fun normalizeMerchant(merchant: String): String =
        JsCompat.collapseWhitespace(JsCompat.trimJs(merchant).lowercase(Locale.ROOT))

    private fun occurrencesInWindow(bill: TrackedBill, nowMs: Long): List<Long> {
        if (BillSchedule.isBillEnded(bill)) return emptyList()
        return BillSchedule.occurrencesBetween(bill, nowMs - BAND_MS, nowMs + BAND_MS)
    }

    private fun candidateDueMs(bill: TrackedBill, nowMs: Long, chargeMs: Long?): Long? {
        val occurrences = occurrencesInWindow(bill, nowMs)
        if (occurrences.isEmpty()) return null
        if (chargeMs == null) return occurrences.last()
        var best = occurrences[0]
        var bestDistance = absDiff(best, chargeMs)
        for (dueMs in occurrences) {
            val distance = absDiff(dueMs, chargeMs)
            if (distance < bestDistance) {
                best = dueMs
                bestDistance = distance
            }
        }
        return best
    }

    private fun isEligibleCharge(tx: BillClaimTxLike): Boolean =
        !tx.isIncome && tx.isDeleted != true && tx.category != "Transfer" && tx.amountPaise > 0L

    private data class IndexedTx(val tx: BillClaimTxLike, val index: Int)
    private data class ClaimPair(val dueMs: Long, val entry: IndexedTx)

    private fun comparePairs(a: ClaimPair, b: ClaimPair): Int {
        val byDistance = absDiff(a.entry.tx.timestampMs, a.dueMs)
            .compareTo(absDiff(b.entry.tx.timestampMs, b.dueMs))
        if (byDistance != 0) return byDistance
        if (a.dueMs != b.dueMs) return a.dueMs.compareTo(b.dueMs)
        if (a.entry.tx.timestampMs != b.entry.tx.timestampMs) {
            return a.entry.tx.timestampMs.compareTo(b.entry.tx.timestampMs)
        }
        return a.entry.index.compareTo(b.entry.index)
    }

    private fun absDiff(a: Long, b: Long): java.math.BigInteger =
        java.math.BigInteger.valueOf(a).subtract(java.math.BigInteger.valueOf(b)).abs()

    private fun isSameAmount(expectedPaise: Long, actualPaise: Long): Boolean {
        val hi = maxOf(expectedPaise, actualPaise)
        val lo = minOf(expectedPaise, actualPaise)
        if (hi <= 0L) return true
        // BigInteger: (hi-lo)*100 / hi*5 wrap in Long for paise > ~9e16 (JS floats don't).
        val diff100 = java.math.BigInteger.valueOf(hi - lo).multiply(java.math.BigInteger.valueOf(100))
        val hi5 = java.math.BigInteger.valueOf(hi).multiply(java.math.BigInteger.valueOf(5))
        return diff100 <= hi5
    }

    private fun isPriceChangeBand(expectedPaise: Long, actualPaise: Long): Boolean {
        if (expectedPaise <= 0L) return false
        if (isSameAmount(expectedPaise, actualPaise)) return false
        val two = java.math.BigInteger.valueOf(2)
        return java.math.BigInteger.valueOf(actualPaise).multiply(two) >= java.math.BigInteger.valueOf(expectedPaise) &&
            java.math.BigInteger.valueOf(expectedPaise).multiply(two) >= java.math.BigInteger.valueOf(actualPaise)
    }

    private fun claimPairs(
        bill: TrackedBill,
        txs: List<IndexedTx>,
        claimed: Set<Int>,
        nowMs: Long,
        matches: (BillClaimTxLike) -> Boolean,
    ): List<ClaimPair> {
        val wanted = normalizeMerchant(bill.merchant)
        val pairs = mutableListOf<ClaimPair>()
        for (entry in txs) {
            if (entry.index in claimed) continue
            if (!isEligibleCharge(entry.tx)) continue
            if (normalizeMerchant(entry.tx.merchant) != wanted) continue
            if (!matches(entry.tx)) continue
            val dueMs = candidateDueMs(bill, nowMs, entry.tx.timestampMs) ?: continue
            if (absDiff(entry.tx.timestampMs, dueMs) > java.math.BigInteger.valueOf(BAND_MS)) continue
            pairs.add(ClaimPair(dueMs, entry))
        }
        pairs.sortWith { a, b -> comparePairs(a, b) }
        return pairs
    }

    private fun findExactPair(
        bill: TrackedBill, txs: List<IndexedTx>, claimed: Set<Int>, nowMs: Long,
    ): ClaimPair? =
        claimPairs(bill, txs, claimed, nowMs) { it.amountPaise == bill.amountPaise }.firstOrNull()

    private fun findPriceChangePair(
        bill: TrackedBill, txs: List<IndexedTx>, claimed: Set<Int>, nowMs: Long,
    ): ClaimPair? =
        claimPairs(bill, txs, claimed, nowMs) { isPriceChangeBand(bill.amountPaise, it.amountPaise) }.firstOrNull()

    fun findBillClaim(
        bill: TrackedBill,
        txs: List<BillClaimTxLike>,
        nowMs: Long,
    ): BillClaim? {
        val indexed = txs.mapIndexed { index, tx -> IndexedTx(tx, index) }
        val unclaimed = emptySet<Int>()

        val exact = findExactPair(bill, indexed, unclaimed, nowMs)
        if (exact != null) {
            return BillClaim.Exact(exact.entry.tx.id ?: "", exact.dueMs, exact.entry.tx.amountPaise)
        }
        val repriced = findPriceChangePair(bill, indexed, unclaimed, nowMs)
        if (repriced != null) {
            return BillClaim.PriceChange(
                repriced.entry.tx.id ?: "", repriced.dueMs, bill.amountPaise, repriced.entry.tx.amountPaise,
            )
        }
        return null
    }

    fun claimChargesForBills(
        bills: List<TrackedBill>,
        txs: List<BillClaimTxLike>,
        nowMs: Long,
    ): Map<String, BillChargeClaim> {
        val indexed = txs.mapIndexed { index, tx -> IndexedTx(tx, index) }
        val claimed = mutableSetOf<Int>()
        val result = LinkedHashMap<String, BillChargeClaim>()

        val pending = mutableListOf<Pair<TrackedBill, Long>>()
        for (bill in bills) {
            val occurrences = occurrencesInWindow(bill, nowMs)
            if (occurrences.isNotEmpty()) pending.add(bill to occurrences[0])
        }
        pending.sortWith { a, b ->
            val c = a.second.compareTo(b.second)
            if (c != 0) c else JsCompat.localeCompare(a.first.id, b.first.id)
        }

        for ((bill, _) in pending) {
            val exact = findExactPair(bill, indexed, claimed, nowMs)
            if (exact != null) {
                claimed.add(exact.entry.index)
                result[bill.id] = BillChargeClaim(
                    BillClaimKind.EXACT, exact.entry.tx.id ?: "", exact.dueMs, exact.entry.tx.amountPaise,
                )
            }
        }

        for ((bill, _) in pending) {
            if (result.containsKey(bill.id)) continue
            val repriced = findPriceChangePair(bill, indexed, claimed, nowMs)
            if (repriced != null) {
                claimed.add(repriced.entry.index)
                result[bill.id] = BillChargeClaim(
                    BillClaimKind.PRICE_CHANGE, repriced.entry.tx.id ?: "", repriced.dueMs,
                    repriced.entry.tx.amountPaise, expectedPaise = bill.amountPaise,
                )
            }
        }

        return result
    }
}

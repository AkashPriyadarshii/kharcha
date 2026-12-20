package io.kharcha.logic

import java.math.BigInteger
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.floor

data class InsightTxLike(
    val id: String? = null,
    val merchant: String? = null,
    val amountPaise: Long,
    val isIncome: Boolean,
    val category: String,
    val timestampMs: Long,
    val isDeleted: Boolean = false,
    val paymentMethod: String? = null,
)

data class CategorySpike(
    val category: String,
    val currentPaise: Long,
    val usualPaise: Long,
    val excessPaise: Long,
    val pctOver: Long,
)

data class LargeTransactionFlag(
    val txId: String? = null,
    val merchant: String,
    val category: String,
    val amountPaise: Long,
    val medianPaise: Long,
    val multiple: Long,
)

data class LargeTransactionOptions(
    val currentMonthOnly: Boolean = true,
    val excludeMerchants: Set<String>? = null,
)

data class MerchantOutlierFlag(
    val txId: String? = null,
    val merchant: String,
    val category: String,
    val amountPaise: Long,
    val medianPaise: Long,
    val multiple: Long,
    val excessPaise: Long,
    val modifiedZ: Double?,
)

data class MerchantOutlierOptions(
    val excludeMerchants: Set<String>? = null,
)

data class TrackedBillLike(
    val id: String,
    val merchant: String,
    val amountPaise: Long,
    val cadence: BillCadence,
    val nextDueMs: Long,
    val lastPaidMs: Long? = null,
    val paymentsMade: Int,
    val totalPayments: Int? = null,
    val active: Boolean,
)

data class BillDueFact(
    val billId: String,
    val merchant: String,
    val amountPaise: Long,
    val dueMs: Long,
)

data class CardUseInput(
    val key: String,
    val bankName: String,
    val mask: String,
    val creditLimitPaise: Long?,
    val derivedBalancePaise: Long?,
)

data class CardUseFact(
    val key: String,
    val label: String,
    val utilizationPctFloored: Long,
    val owedPaise: Long,
    val creditLimitPaise: Long,
)

object InsightFacts {
    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
    private const val BILLS_DUE_WINDOW_MS = 3L * 86_400_000L
    private val MERCHANT_OUTLIER_EXCLUDED_CATEGORIES = setOf("Rent", "Loan", "Transfer")
    private val WHITESPACE_RE = Regex("\\s+")

    private fun isCounted(tx: InsightTxLike, nowMs: Long): Boolean =
        !tx.isIncome &&
            !tx.isDeleted &&
            tx.category != "Transfer" &&
            tx.paymentMethod != "TRANSFER" &&
            tx.timestampMs <= nowMs &&
            tx.amountPaise > 0L

    private fun monthKeyOf(ms: Long): Int {
        val dt = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
        return dt.year * 12 + (dt.monthValue - 1)
    }

    private fun normalizeMerchant(merchant: String): String =
        merchant.trim().lowercase().replace(WHITESPACE_RE, " ")

    private fun roundHalfUpDiv(numerator: Long, denominator: Long): Long {
        if (denominator == 0L) return 0L
        return Math.round(numerator.toDouble() / denominator.toDouble())
    }

    private fun meanOrNull(values: List<Long>): Long? {
        if (values.isEmpty()) return null
        val sum = values.sum()
        return roundHalfUpDiv(sum, values.size.toLong())
    }

    private fun median(values: List<Long>): Long? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            roundHalfUpDiv(sorted[mid - 1] + sorted[mid], 2L)
        }
    }

    fun detectCategorySpikes(txs: List<InsightTxLike>, nowMs: Long): List<CategorySpike> {
        val currentKey = monthKeyOf(nowMs)
        val currentByCategory = linkedMapOf<String, Long>()
        val priorByCategory = listOf(linkedMapOf<String, Long>(), linkedMapOf(), linkedMapOf())
        val priorTotals = LongArray(3)

        for (tx in txs) {
            if (!isCounted(tx, nowMs)) continue
            val key = monthKeyOf(tx.timestampMs)
            if (key == currentKey) {
                currentByCategory[tx.category] = (currentByCategory[tx.category] ?: 0L) + tx.amountPaise
            } else {
                val back = currentKey - key
                if (back in 1..3) {
                    val idx = back - 1
                    val map = priorByCategory[idx]
                    map[tx.category] = (map[tx.category] ?: 0L) + tx.amountPaise
                    priorTotals[idx] += tx.amountPaise
                }
            }
        }

        val spikes = mutableListOf<CategorySpike>()
        for ((category, currentPaise) in currentByCategory) {
            if (category == "Other" || category.isEmpty()) continue
            val baselineIdx = mutableListOf<Int>()
            val baselineSpends = mutableListOf<Long>()
            for (i in 0 until 3) {
                val spend = priorByCategory[i][category]
                if (spend != null && spend > 0L) {
                    baselineIdx.add(i)
                    baselineSpends.add(spend)
                }
            }
            if (baselineSpends.size < 2) continue
            val usualPaise = meanOrNull(baselineSpends) ?: continue
            if (usualPaise <= 0L) continue
            if (2L * currentPaise < 3L * usualPaise) continue
            val excessPaise = currentPaise - usualPaise
            if (excessPaise <= 0L) continue
            val meanTotalPaise = meanOrNull(baselineIdx.map { priorTotals[it] }) ?: continue
            if (meanTotalPaise <= 0L) continue
            if (20L * excessPaise < meanTotalPaise) continue
            spikes.add(
                CategorySpike(
                    category = category,
                    currentPaise = currentPaise,
                    usualPaise = usualPaise,
                    excessPaise = excessPaise,
                    pctOver = roundHalfUpDiv(excessPaise * 100L, usualPaise),
                ),
            )
        }

        spikes.sortWith(
            compareByDescending<CategorySpike> { it.pctOver }
                .thenByDescending { it.excessPaise }
                .thenBy { it.category },
        )
        return spikes.take(3)
    }

    fun detectLargeTransactions(
        txs: List<InsightTxLike>,
        nowMs: Long,
        currentMonthOnly: Boolean = true,
        excludeMerchants: Set<String>? = null,
    ): List<LargeTransactionFlag> = detectLargeTransactions(
        txs = txs,
        nowMs = nowMs,
        options = LargeTransactionOptions(currentMonthOnly, excludeMerchants),
    )

    fun detectLargeTransactions(
        txs: List<InsightTxLike>,
        nowMs: Long,
        options: LargeTransactionOptions,
    ): List<LargeTransactionFlag> {
        val excluded = options.excludeMerchants?.mapTo(mutableSetOf()) { normalizeMerchant(it) } ?: emptySet()
        val currentKey = monthKeyOf(nowMs)

        val groups = linkedMapOf<String, MutableList<InsightTxLike>>()
        for (tx in txs) {
            if (!isCounted(tx, nowMs)) continue
            if (options.currentMonthOnly && monthKeyOf(tx.timestampMs) != currentKey) continue
            if (tx.merchant != null && normalizeMerchant(tx.merchant) in excluded) continue
            groups.getOrPut(tx.category) { mutableListOf() }.add(tx)
        }

        val flags = mutableListOf<LargeTransactionFlag>()
        for ((category, group) in groups) {
            if (group.size < 5) continue
            val medianPaise = median(group.map { it.amountPaise }) ?: continue
            if (medianPaise <= 0L) continue
            for (tx in group) {
                if (tx.amountPaise > 3L * medianPaise) {
                    flags.add(
                        LargeTransactionFlag(
                            txId = tx.id,
                            merchant = tx.merchant ?: "",
                            category = category,
                            amountPaise = tx.amountPaise,
                            medianPaise = medianPaise,
                            multiple = floor(tx.amountPaise.toDouble() / medianPaise.toDouble()).toLong(),
                        ),
                    )
                }
            }
        }

        flags.sortWith(
            compareByDescending<LargeTransactionFlag> { it.amountPaise }
                .thenBy { it.category }
                .thenBy { it.merchant },
        )
        return flags
    }

    fun detectMerchantOutliers(
        txs: List<InsightTxLike>,
        nowMs: Long,
        options: MerchantOutlierOptions? = null,
    ): List<MerchantOutlierFlag> {
        val excluded = options?.excludeMerchants?.mapTo(mutableSetOf()) { normalizeMerchant(it) } ?: emptySet()
        val groups = linkedMapOf<String, MutableList<InsightTxLike>>()
        for (tx in txs) {
            if (!isCounted(tx, nowMs)) continue
            if (tx.category in MERCHANT_OUTLIER_EXCLUDED_CATEGORIES) continue
            val merchant = tx.merchant?.trim() ?: ""
            if (merchant.isEmpty()) continue
            val key = normalizeMerchant(merchant)
            if (key in excluded) continue
            groups.getOrPut(key) { mutableListOf() }.add(tx)
        }

        val flags = mutableListOf<MerchantOutlierFlag>()
        for (group in groups.values) {
            if (group.size < 9) continue
            for (candidate in group) {
                val baseline = group.filter { it !== candidate }
                if (baseline.size < 8) continue
                val amounts = baseline.map { it.amountPaise }
                val medianPaise = median(amounts) ?: continue
                if (medianPaise <= 0L) continue
                if (candidate.amountPaise <= 3L * medianPaise) continue
                val excessPaise = candidate.amountPaise - medianPaise
                if (excessPaise < 50_000L) continue
                val deviations = amounts.map { abs(it - medianPaise) }
                val mad = median(deviations) ?: 0L
                var modifiedZ: Double? = null
                if (mad > 0L) {
                    modifiedZ = (0.6745 * (candidate.amountPaise - medianPaise).toDouble()) / mad.toDouble()
                    if (modifiedZ <= 3.5) continue
                }
                flags.add(
                    MerchantOutlierFlag(
                        txId = candidate.id,
                        merchant = candidate.merchant?.trim() ?: "",
                        category = candidate.category,
                        amountPaise = candidate.amountPaise,
                        medianPaise = medianPaise,
                        multiple = floor(candidate.amountPaise.toDouble() / medianPaise.toDouble()).toLong(),
                        excessPaise = excessPaise,
                        modifiedZ = modifiedZ,
                    ),
                )
            }
        }

        flags.sortWith(
            compareByDescending<MerchantOutlierFlag> { it.amountPaise }
                .thenBy { it.merchant }
                .thenBy { it.category },
        )
        return flags
    }

    private fun isUsableBill(bill: TrackedBillLike): Boolean {
        if (bill.id.trim().isEmpty()) return false
        if (bill.merchant.trim().isEmpty()) return false
        if (bill.amountPaise !in 1L..MAX_SAFE_INTEGER) return false
        if (bill.nextDueMs <= 0L) return false
        if (!bill.active) return false
        if (bill.paymentsMade < 0) return false
        if (bill.totalPayments != null && bill.totalPayments < 0) return false
        return true
    }

    fun detectBillsDueFacts(bills: List<TrackedBillLike>, nowMs: Long): List<BillDueFact> {
        val endMs = nowMs + BILLS_DUE_WINDOW_MS
        val facts = mutableListOf<BillDueFact>()
        for (bill in bills) {
            if (!isUsableBill(bill)) continue
            val fullBill = TrackedBill(
                id = bill.id,
                merchant = bill.merchant,
                amountPaise = bill.amountPaise,
                cadence = bill.cadence,
                nextDueMs = bill.nextDueMs,
                lastPaidMs = bill.lastPaidMs,
                paymentsMade = bill.paymentsMade,
                totalPayments = bill.totalPayments,
                fundingAccountKey = null,
                active = bill.active,
                note = null,
            )
            if (BillSchedule.isBillEnded(fullBill)) continue
            val dueMs = BillSchedule.occurrencesBetween(fullBill, nowMs, endMs).firstOrNull { it > nowMs }
                ?: continue
            facts.add(
                BillDueFact(
                    billId = bill.id,
                    merchant = bill.merchant.trim(),
                    amountPaise = bill.amountPaise,
                    dueMs = dueMs,
                ),
            )
        }
        facts.sortWith(
            compareBy<BillDueFact> { it.dueMs }
                .thenBy { it.merchant }
                .thenBy { it.billId },
        )
        return facts.take(3)
    }

    private fun cardLabel(bankName: String, mask: String): String {
        val bank = bankName.trim()
        val cleanMask = mask.trim()
        return when {
            bank.isNotEmpty() && cleanMask.isNotEmpty() -> "$bank ••$cleanMask"
            bank.isNotEmpty() -> bank
            cleanMask.isNotEmpty() -> "••$cleanMask"
            else -> "Card"
        }
    }

    fun detectCardUseFacts(inputs: List<CardUseInput>): List<CardUseFact> {
        val hundred = BigInteger.valueOf(100L)
        val eighty = BigInteger.valueOf(80L)
        val facts = mutableListOf<CardUseFact>()
        for (input in inputs) {
            if (input.key.trim().isEmpty()) continue
            val limit = input.creditLimitPaise ?: continue
            if (limit !in 1L..MAX_SAFE_INTEGER) continue
            val balance = input.derivedBalancePaise ?: continue
            if (balance !in -MAX_SAFE_INTEGER..MAX_SAFE_INTEGER) continue
            val owed = if (balance < 0L) -balance else 0L
            if (owed <= 0L) continue
            val owedBig = BigInteger.valueOf(owed)
            val limitBig = BigInteger.valueOf(limit)
            if (owedBig.multiply(hundred) < eighty.multiply(limitBig)) continue
            facts.add(
                CardUseFact(
                    key = input.key,
                    label = cardLabel(input.bankName, input.mask),
                    utilizationPctFloored = owedBig.multiply(hundred).divide(limitBig).toLong(),
                    owedPaise = owed,
                    creditLimitPaise = limit,
                ),
            )
        }
        facts.sortWith(
            compareByDescending<CardUseFact> { it.utilizationPctFloored }
                .thenByDescending { it.owedPaise }
                .thenBy { it.label }
                .thenBy { it.key },
        )
        return facts.take(3)
    }
}

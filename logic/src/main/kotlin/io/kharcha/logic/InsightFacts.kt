package io.kharcha.logic

import java.math.BigInteger
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId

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
    val paymentsMade: Long,
    val totalPayments: Long? = null,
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
    private const val MIN_JS_DATE_MS = -8_640_000_000_000_000L
    private const val MAX_JS_DATE_MS = 8_640_000_000_000_000L
    private const val BILLS_DUE_WINDOW_MS = 3L * 86_400_000L
    private val MERCHANT_OUTLIER_EXCLUDED_CATEGORIES = setOf("Rent", "Loan", "Transfer")
    private val BIG_TWO = BigInteger.valueOf(2L)
    private val BIG_THREE = BigInteger.valueOf(3L)
    private val BIG_TWENTY = BigInteger.valueOf(20L)
    private val BIG_EIGHTY = BigInteger.valueOf(80L)
    private val BIG_HUNDRED = BigInteger.valueOf(100L)
    private val BIG_FIFTY_THOUSAND = BigInteger.valueOf(50_000L)

    private fun isCounted(tx: InsightTxLike, nowMs: Long): Boolean =
        !tx.isIncome &&
            !tx.isDeleted &&
            tx.category != "Transfer" &&
            tx.paymentMethod != "TRANSFER" &&
            tx.timestampMs <= nowMs &&
            tx.amountPaise > 0L

    private fun monthKeyOf(ms: Long): Long? {
        if (ms !in MIN_JS_DATE_MS..MAX_JS_DATE_MS) return null
        return try {
            val dt = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
            dt.year.toLong() * 12L + (dt.monthValue - 1)
        } catch (_: DateTimeException) {
            null
        }
    }

    private fun normalizeMerchant(merchant: String): String = JsCompat.normalizeSpaced(merchant)

    private fun floorDiv(a: BigInteger, b: BigInteger): BigInteger {
        val (q, r) = a.divideAndRemainder(b)
        return if (r.signum() != 0 && (r.signum() xor b.signum()) < 0) q.subtract(BigInteger.ONE) else q
    }

    private fun roundHalfUpDiv(numerator: BigInteger, denominator: BigInteger): BigInteger {
        if (denominator.signum() == 0) return BigInteger.ZERO
        return floorDiv(numerator.multiply(BIG_TWO).add(denominator), denominator.multiply(BIG_TWO))
    }

    /**
     * Kotlin-only representational guard: a JS number can exceed Long's range,
     * so an exact BigInteger that does not fit saturates instead of wrapping to
     * a sign-flipped value. Whenever the oracle's number fits in Long (always
     * up to 2^53), the result is exact and identical.
     */
    private fun toLongClamped(v: BigInteger): Long = when {
        v > BigInteger.valueOf(Long.MAX_VALUE) -> Long.MAX_VALUE
        v < BigInteger.valueOf(Long.MIN_VALUE) -> Long.MIN_VALUE
        else -> v.toLong()
    }

    private fun meanOrNull(values: List<BigInteger>): BigInteger? {
        if (values.isEmpty()) return null
        var sum = BigInteger.ZERO
        for (v in values) sum = sum.add(v)
        return floorDiv(sum, BigInteger.valueOf(values.size.toLong()))
    }

    private fun medianBig(values: List<BigInteger>): BigInteger? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            floorDiv(sorted[mid - 1].add(sorted[mid]).add(BigInteger.ONE), BIG_TWO)
        }
    }

    private fun median(values: List<Long>): Long? =
        medianBig(values.map { BigInteger.valueOf(it) })?.toLong()

    fun detectCategorySpikes(txs: List<InsightTxLike>, nowMs: Long): List<CategorySpike> {
        val currentKey = monthKeyOf(nowMs) ?: return emptyList()
        val currentByCategory = linkedMapOf<String, BigInteger>()
        val priorByCategory = listOf(
            linkedMapOf<String, BigInteger>(),
            linkedMapOf(),
            linkedMapOf(),
        )
        val priorTotals = Array(3) { BigInteger.ZERO }

        for (tx in txs) {
            if (!isCounted(tx, nowMs)) continue
            val key = monthKeyOf(tx.timestampMs) ?: continue
            val amount = BigInteger.valueOf(tx.amountPaise)
            if (key == currentKey) {
                currentByCategory[tx.category] = (currentByCategory[tx.category] ?: BigInteger.ZERO).add(amount)
            } else {
                val back = currentKey - key
                if (back in 1L..3L) {
                    val idx = (back - 1L).toInt()
                    val map = priorByCategory[idx]
                    map[tx.category] = (map[tx.category] ?: BigInteger.ZERO).add(amount)
                    priorTotals[idx] = priorTotals[idx].add(amount)
                }
            }
        }

        val spikes = mutableListOf<CategorySpike>()
        for ((category, currentBig) in currentByCategory) {
            if (category == "Other" || category.isEmpty()) continue
            val baselineIdx = mutableListOf<Int>()
            val baselineSpends = mutableListOf<BigInteger>()
            for (i in 0 until 3) {
                val spend = priorByCategory[i][category]
                if (spend != null && spend.signum() > 0) {
                    baselineIdx.add(i)
                    baselineSpends.add(spend)
                }
            }
            if (baselineSpends.size < 2) continue
            val usualBig = meanOrNull(baselineSpends) ?: continue
            if (usualBig.signum() <= 0) continue
            if (BIG_TWO.multiply(currentBig) < BIG_THREE.multiply(usualBig)) continue
            val excessBig = currentBig.subtract(usualBig)
            if (excessBig.signum() <= 0) continue
            val meanTotalBig = meanOrNull(baselineIdx.map { priorTotals[it] }) ?: continue
            if (meanTotalBig.signum() <= 0) continue
            if (BIG_TWENTY.multiply(excessBig) < meanTotalBig) continue
            spikes.add(
                CategorySpike(
                    category = category,
                    currentPaise = toLongClamped(currentBig),
                    usualPaise = toLongClamped(usualBig),
                    excessPaise = toLongClamped(excessBig),
                    pctOver = toLongClamped(roundHalfUpDiv(excessBig.multiply(BIG_HUNDRED), usualBig)),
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
        val currentKey = if (options.currentMonthOnly) monthKeyOf(nowMs) ?: return emptyList() else null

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
            val medianBig = BigInteger.valueOf(medianPaise)
            val threeMedian = BIG_THREE.multiply(medianBig)
            for (tx in group) {
                val amountBig = BigInteger.valueOf(tx.amountPaise)
                if (amountBig > threeMedian) {
                    flags.add(
                        LargeTransactionFlag(
                            txId = tx.id,
                            merchant = tx.merchant ?: "",
                            category = category,
                            amountPaise = tx.amountPaise,
                            medianPaise = medianPaise,
                            multiple = amountBig.divide(medianBig).toLong(),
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
            val merchant = tx.merchant?.let { JsCompat.trimJs(it) } ?: ""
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
                val candidateBig = BigInteger.valueOf(candidate.amountPaise)
                val medianBig = BigInteger.valueOf(medianPaise)
                if (candidateBig <= BIG_THREE.multiply(medianBig)) continue
                val excessBig = candidateBig.subtract(medianBig)
                if (excessBig < BIG_FIFTY_THOUSAND) continue
                val deviations = amounts.map { BigInteger.valueOf(it).subtract(medianBig).abs() }
                val mad = medianBig(deviations) ?: BigInteger.ZERO
                var modifiedZ: Double? = null
                if (mad.signum() > 0) {
                    modifiedZ = (0.6745 * excessBig.toDouble()) / mad.toDouble()
                    if (modifiedZ <= 3.5) continue
                }
                flags.add(
                    MerchantOutlierFlag(
                        txId = candidate.id,
                        merchant = candidate.merchant?.let { JsCompat.trimJs(it) } ?: "",
                        category = candidate.category,
                        amountPaise = candidate.amountPaise,
                        medianPaise = medianPaise,
                        multiple = candidateBig.divide(medianBig).toLong(),
                        excessPaise = excessBig.toLong(),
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
        if (JsCompat.trimJs(bill.id).isEmpty()) return false
        if (JsCompat.trimJs(bill.merchant).isEmpty()) return false
        if (bill.amountPaise !in 1L..MAX_SAFE_INTEGER) return false
        if (bill.nextDueMs !in 1L..MAX_JS_DATE_MS) return false
        if (!bill.active) return false
        if (bill.paymentsMade < 0) return false
        if (bill.totalPayments != null && bill.totalPayments < 0) return false
        return true
    }

    fun detectBillsDueFacts(bills: List<TrackedBillLike>, nowMs: Long): List<BillDueFact> {
        if (nowMs !in MIN_JS_DATE_MS..MAX_JS_DATE_MS) return emptyList()
        val endMs = if (nowMs > MAX_JS_DATE_MS - BILLS_DUE_WINDOW_MS) {
            MAX_JS_DATE_MS
        } else {
            nowMs + BILLS_DUE_WINDOW_MS
        }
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
                    merchant = JsCompat.trimJs(bill.merchant),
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
        val bank = JsCompat.trimJs(bankName)
        val cleanMask = JsCompat.trimJs(mask)
        return when {
            bank.isNotEmpty() && cleanMask.isNotEmpty() -> "$bank ••$cleanMask"
            bank.isNotEmpty() -> bank
            cleanMask.isNotEmpty() -> "••$cleanMask"
            else -> "Card"
        }
    }

    fun detectCardUseFacts(inputs: List<CardUseInput>): List<CardUseFact> {
        val facts = mutableListOf<CardUseFact>()
        for (input in inputs) {
            if (JsCompat.trimJs(input.key).isEmpty()) continue
            val limit = input.creditLimitPaise ?: continue
            if (limit !in 1L..MAX_SAFE_INTEGER) continue
            val balance = input.derivedBalancePaise ?: continue
            if (balance !in -MAX_SAFE_INTEGER..MAX_SAFE_INTEGER) continue
            val owed = if (balance < 0L) -balance else 0L
            if (owed <= 0L) continue
            val owedBig = BigInteger.valueOf(owed)
            val limitBig = BigInteger.valueOf(limit)
            if (owedBig.multiply(BIG_HUNDRED) < BIG_EIGHTY.multiply(limitBig)) continue
            facts.add(
                CardUseFact(
                    key = input.key,
                    label = cardLabel(input.bankName, input.mask),
                    utilizationPctFloored = owedBig.multiply(BIG_HUNDRED).divide(limitBig).toLong(),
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

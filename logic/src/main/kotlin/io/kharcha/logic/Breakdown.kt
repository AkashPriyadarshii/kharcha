package io.kharcha.logic

import java.math.BigInteger

/**
 * Pure category breakdown for a half-open range [fromMs, toMs).
 *
 * Counting rules mirror periodReview.ts / forecast.ts exactly:
 * - expense only (!isIncome) — refunds recorded as income contribute
 *   nothing and never net against spend here (documented divergence,
 *   never silently netted);
 * - both Transfer guards: category !== 'Transfer' (applied to the
 *   trimmed category, so ' Transfer ' is excluded too) and
 *   paymentMethod !== 'TRANSFER';
 * - !isDeleted, finite safe-integer amountPaise > 0;
 * - fromMs <= timestampMs < toMs (from inclusive, to exclusive).
 *
 * Category key is tx.category trimmed. '' (blank/missing at runtime)
 * folds into the 'Other' bucket; the literal 'Other' shares it and is
 * flagged isUncategorized=true so rows still reconcile:
 * sum(rows.spendPaise) == totalPaise.
 *
 * Overflow guard: if any bucket sum or the total leaves the safe-integer
 * range ([JsCompat.MAX_SAFE_LONG]), the whole breakdown is empty.
 * Shares are floored integer percents via BigInteger (spend*100/total),
 * so floored shares never sum above 100.
 *
 * Rollup (`parentByCategory`, child -> parent): a categorised row
 * resolves transitively to its root and is bucketed there. Map keys and
 * values are trimmed; an uncategorised source never rolls up; a parent
 * resolving to '' / 'Other' / 'Transfer' or a cycle/self-parent aborts
 * the rollup for that source (it keeps its own bucket); map entries for
 * categories that never appear create no phantom rows; no opts or an
 * empty map is identical to the plain breakdown.
 */
data class BreakdownTxLike(
    val amountPaise: Long,
    val isIncome: Boolean,
    val category: String,
    val paymentMethod: String? = null,
    val isDeleted: Boolean = false,
    val timestampMs: Long,
)

data class CategoryBreakdownRow(
    val category: String,
    val spendPaise: Long,
    val sharePctFloored: Long,
    val txCount: Int,
    val isUncategorized: Boolean,
)

data class CategoryBreakdown(val rows: List<CategoryBreakdownRow>, val totalPaise: Long)

data class TopCategoryShare(val category: String, val sharePctFloored: Long)

data class CategoryBreakdownOpts(val parentByCategory: Map<String, String>? = null)

private data class Bucket(
    val category: String,
    val spendPaise: Long,
    val txCount: Int,
    val isUncategorized: Boolean,
)

object Breakdown {
    // JS Number.isSafeInteger for a Kotlin Long (Long is always finite/integral).
    private fun isSafeInteger(v: Long): Boolean =
        v >= -JsCompat.MAX_SAFE_LONG && v <= JsCompat.MAX_SAFE_LONG

    // JS Number((BigInt(part) * 100n) / BigInt(total)): truncating division, both > 0.
    private fun flooredSharePct(part: Long, total: Long): Long =
        BigInteger.valueOf(part)
            .multiply(BigInteger.valueOf(100L))
            .divide(BigInteger.valueOf(total))
            .toLong()

    private fun normalizeParentMap(parentByCategory: Map<String, String>?): Map<String, String>? {
        if (parentByCategory == null) return null
        // LinkedHashMap.put keeps the first insertion position on a trimmed-key
        // collision and overwrites the value, exactly like JS Map.set.
        val normalized = LinkedHashMap<String, String>()
        for ((key, value) in parentByCategory) {
            normalized[JsCompat.trimJs(key)] = JsCompat.trimJs(value)
        }
        return normalized
    }

    /** Resolves a categorised tx category to its rollup root; any invalid step returns the original. */
    private fun resolveRollupRoot(category: String, parentByCategory: Map<String, String>): String {
        val seen = HashSet<String>()
        seen.add(category)
        var current = category
        while (true) {
            if (!parentByCategory.containsKey(current)) return current
            val rawParent = parentByCategory[current] ?: return category
            val parent = JsCompat.trimJs(rawParent)
            if (parent.isEmpty() || parent == "Other" || parent == "Transfer") return category
            if (seen.contains(parent)) return category
            seen.add(parent)
            current = parent
        }
    }

    fun buildCategoryBreakdown(
        txs: List<BreakdownTxLike>,
        fromMs: Long,
        toMs: Long,
        opts: CategoryBreakdownOpts? = null,
    ): CategoryBreakdown {
        val empty = CategoryBreakdown(emptyList(), 0L)
        // Long is always finite, so JS's !Number.isFinite bounds guard has no analogue.
        if (toMs <= fromMs) return empty

        val buckets = LinkedHashMap<String, Bucket>()
        val parentByCategory = normalizeParentMap(opts?.parentByCategory)
        val resolvedRoots = HashMap<String, String>()
        var totalPaise = 0L

        for (tx in txs) {
            if (tx.isIncome || tx.isDeleted) continue
            val trimmed = JsCompat.trimJs(tx.category)
            if (trimmed == "Transfer" || tx.paymentMethod == "TRANSFER") continue
            if (!isSafeInteger(tx.amountPaise) || tx.amountPaise <= 0L) continue
            if (tx.timestampMs < fromMs || tx.timestampMs >= toMs) continue

            val sourceUncategorized = trimmed.isEmpty() || trimmed == "Other"
            var category = if (sourceUncategorized) "Other" else trimmed
            if (!sourceUncategorized && parentByCategory != null) {
                category = resolvedRoots[category]
                    ?: resolveRollupRoot(category, parentByCategory).also { resolvedRoots[category] = it }
            }
            // The flag follows the bucket actually credited: rolled spend lands
            // in the parent's (categorised) bucket, never in 'Other'.
            val isUncategorized = category == "Other"
            val prev = buckets[category]
            val spendPaise = (prev?.spendPaise ?: 0L) + tx.amountPaise
            val txCount = (prev?.txCount ?: 0) + 1
            buckets[category] = Bucket(
                category = category,
                spendPaise = spendPaise,
                txCount = txCount,
                isUncategorized = prev?.isUncategorized ?: isUncategorized,
            )
            totalPaise += tx.amountPaise

            if (!isSafeInteger(spendPaise) || !isSafeInteger(totalPaise)) return empty
        }

        val rows = buckets.values.map { bucket ->
            CategoryBreakdownRow(
                category = bucket.category,
                spendPaise = bucket.spendPaise,
                sharePctFloored =
                    if (totalPaise > 0L) flooredSharePct(bucket.spendPaise, totalPaise) else 0L,
                txCount = bucket.txCount,
                isUncategorized = bucket.isUncategorized,
            )
        }.sortedWith { a, b ->
            // JS: b.spendPaise - a.spendPaise || category code-unit compare.
            val bySpend = b.spendPaise.compareTo(a.spendPaise)
            if (bySpend != 0) bySpend else a.category.compareTo(b.category)
        }

        return CategoryBreakdown(rows, totalPaise)
    }

    /** First (largest) row of a breakdown, or null when there are no rows or the total is 0. */
    fun topCategoryShare(breakdown: CategoryBreakdown?): TopCategoryShare? {
        if (breakdown == null || breakdown.rows.isEmpty()) return null
        if (!isSafeInteger(breakdown.totalPaise) || breakdown.totalPaise <= 0L) return null
        val first = breakdown.rows[0]
        if (first.category.isEmpty()) return null
        val sharePctFloored = when {
            isSafeInteger(first.sharePctFloored) -> first.sharePctFloored
            isSafeInteger(first.spendPaise) -> flooredSharePct(first.spendPaise, breakdown.totalPaise)
            else -> 0L
        }
        return TopCategoryShare(first.category, sharePctFloored)
    }
}

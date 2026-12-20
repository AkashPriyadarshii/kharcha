package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1:1 port of kharcha `src/utils/breakdown.test.mjs` (18 tests).
 *
 * EXCLUDED sub-cases (typed Kotlin API, JS guards have no analogue):
 *  - fractional / NaN / ±Infinity numbers for amountPaise, timestampMs,
 *    fromMs or toMs: these fields are `Long`, which is always finite and
 *    integral. The JS rows/loop values for them are listed at each site.
 *  - null / non-object tx entries, non-string category or paymentMethod,
 *    and a non-array `txs` / `breakdown.rows`: unrepresentable in the
 *    typed [BreakdownTxLike] / `List` API.
 *  - `Object.freeze` on input: Kotlin data classes and `List` are
 *    immutable; the no-mutation assertions are kept on the list contents.
 *  - a parent map with non-string keys/values, a throwing Map, or a
 *    Map-like object without has/get: the try/catch and typeof guards in
 *    normalizeParentMap / resolveRollupRoot have no Kotlin analogue with
 *    `Map<String, String>`.
 */
class BreakdownTest {
    private val from = 1_000_000L
    private val to = 2_000_000L
    private val mid = 1_500_000L
    private val empty = CategoryBreakdown(emptyList(), 0L)

    private fun tx(
        amountPaise: Long = 100L,
        isIncome: Boolean = false,
        category: String = "Food",
        paymentMethod: String? = "UPI",
        isDeleted: Boolean = false,
        timestampMs: Long = mid,
    ): BreakdownTxLike = BreakdownTxLike(
        amountPaise = amountPaise,
        isIncome = isIncome,
        category = category,
        paymentMethod = paymentMethod,
        isDeleted = isDeleted,
        timestampMs = timestampMs,
    )

    @Test
    fun `rows reconcile to the paise against total on a mixed fixture`() {
        val txs = listOf(
            tx(amountPaise = 300, category = "Food", timestampMs = from),
            tx(amountPaise = 200, category = " Food ", timestampMs = to - 1),
            tx(amountPaise = 500, category = "Travel"),
            tx(amountPaise = 250, category = ""),
            tx(amountPaise = 50, category = "Other"),
            // Excluded rows must contribute nothing.
            tx(amountPaise = 9999, category = "Food", isIncome = true),
            tx(amountPaise = 9999, category = "Transfer"),
            tx(amountPaise = 9999, category = "Food", paymentMethod = "TRANSFER"),
            tx(amountPaise = 9999, category = "Food", isDeleted = true),
            tx(amountPaise = 9999, category = "Food", timestampMs = from - 1),
            tx(amountPaise = 9999, category = "Food", timestampMs = to),
        )
        val result = Breakdown.buildCategoryBreakdown(txs, from, to)
        assertEquals(1300L, result.totalPaise)
        assertEquals(result.totalPaise, result.rows.sumOf { it.spendPaise })
        assertEquals(
            listOf(
                CategoryBreakdownRow("Food", 500, 38, 2, false),
                CategoryBreakdownRow("Travel", 500, 38, 1, false),
                CategoryBreakdownRow("Other", 300, 23, 2, true),
            ),
            result.rows,
        )
    }

    @Test
    fun `shares floored via BigInt (1-3 gives 33, sum at most 100)`() {
        val txs = listOf(
            tx(amountPaise = 100, category = "Alpha"),
            tx(amountPaise = 100, category = "Beta"),
            tx(amountPaise = 100, category = "Gamma"),
        )
        val result = Breakdown.buildCategoryBreakdown(txs, from, to)
        assertEquals(300L, result.totalPaise)
        assertEquals(listOf(33L, 33L, 33L), result.rows.map { it.sharePctFloored })
        assertTrue(result.rows.sumOf { it.sharePctFloored } <= 100L)
    }

    @Test
    fun `sort spend desc, tie category asc (locale-independent)`() {
        val txs = listOf(
            tx(amountPaise = 100, category = "Beta"),
            tx(amountPaise = 100, category = "Alpha"),
            tx(amountPaise = 200, category = "Gamma"),
            tx(amountPaise = 100, category = "alpha"),
        )
        val result = Breakdown.buildCategoryBreakdown(txs, from, to)
        assertEquals(listOf("Gamma", "Alpha", "Beta", "alpha"), result.rows.map { it.category })
    }

    @Test
    fun `empty blank and literal Other merge into one flagged Other bucket`() {
        val txs = listOf(
            tx(amountPaise = 100, category = ""),
            tx(amountPaise = 50, category = "   "),
            tx(amountPaise = 25, category = "Other"),
            tx(amountPaise = 25, category = " Other "),
            tx(amountPaise = 400, category = "Food"),
        )
        val result = Breakdown.buildCategoryBreakdown(txs, from, to)
        assertEquals(600L, result.totalPaise)
        val other = result.rows.find { it.category == "Other" }
        assertEquals(
            CategoryBreakdownRow("Other", 200, 33, 4, true),
            other,
        )
        assertEquals(false, result.rows.find { it.category == "Food" }?.isUncategorized)
    }

    @Test
    fun `Transfer category and TRANSFER paymentMethod both excluded`() {
        val txs = listOf(
            tx(amountPaise = 100, category = "Food"),
            tx(amountPaise = 700, category = "Transfer"),
            tx(amountPaise = 800, category = "Other", paymentMethod = "TRANSFER"),
            tx(amountPaise = 900, category = "Food", paymentMethod = "TRANSFER"),
        )
        val result = Breakdown.buildCategoryBreakdown(txs, from, to)
        assertEquals(
            CategoryBreakdown(
                rows = listOf(CategoryBreakdownRow("Food", 100, 100, 1, false)),
                totalPaise = 100L,
            ),
            result,
        )
    }

    @Test
    fun `income and deleted rows excluded`() {
        val txs = listOf(
            tx(amountPaise = 100, category = "Food"),
            tx(amountPaise = 5000, category = "Food", isIncome = true),
            tx(amountPaise = 6000, category = "Food", isDeleted = true),
        )
        val result = Breakdown.buildCategoryBreakdown(txs, from, to)
        assertEquals(100L, result.totalPaise)
        assertEquals(1, result.rows[0].txCount)
    }

    @Test
    fun `range is half-open - from inclusive, to exclusive`() {
        val txs = listOf(
            tx(amountPaise = 10, category = "Before", timestampMs = from - 1),
            tx(amountPaise = 20, category = "Food", timestampMs = from),
            tx(amountPaise = 30, category = "Food", timestampMs = to - 1),
            tx(amountPaise = 40, category = "Food", timestampMs = to),
            tx(amountPaise = 50, category = "After", timestampMs = to + 1),
        )
        val result = Breakdown.buildCategoryBreakdown(txs, from, to)
        assertEquals(
            listOf(CategoryBreakdownRow("Food", 50, 100, 2, false)),
            result.rows,
        )
        assertEquals(50L, result.totalPaise)
    }

    @Test
    fun `invalid range gives empty breakdown`() {
        val txs = listOf(tx())
        assertEquals(empty, Breakdown.buildCategoryBreakdown(txs, to, from))
        assertEquals(empty, Breakdown.buildCategoryBreakdown(txs, from, from))
        // EXCLUDED: Number.NaN / POSITIVE_INFINITY / NEGATIVE_INFINITY bounds
        // are not Kotlin Longs; the !Number.isFinite guard has no analogue.
    }

    @Test
    fun `non-safe non-positive fractional amounts and bad timestamps contribute nothing`() {
        val txs = listOf(
            tx(amountPaise = 100, category = "Food"),
            tx(amountPaise = 0, category = "Food"),
            tx(amountPaise = -5, category = "Food"),
            // EXCLUDED: amountPaise 1.5 / NaN / POSITIVE_INFINITY (not Longs).
            tx(amountPaise = 1L shl 53, category = "Food"), // 2^53: Long but not a JS safe integer
            // EXCLUDED: timestampMs Number.NaN (not a Long).
        )
        val result = Breakdown.buildCategoryBreakdown(txs, from, to)
        assertEquals(100L, result.totalPaise)
        assertEquals(1, result.rows[0].txCount)
    }

    @Test
    fun `safe-integer overflow gives empty rows and zero total`() {
        val max = JsCompat.MAX_SAFE_LONG
        val acrossCategories = listOf(
            tx(amountPaise = max, category = "Alpha"),
            tx(amountPaise = max, category = "Beta"),
        )
        assertEquals(empty, Breakdown.buildCategoryBreakdown(acrossCategories, from, to))

        val sameCategory = listOf(
            tx(amountPaise = max, category = "Alpha"),
            tx(amountPaise = max, category = "Alpha"),
        )
        assertEquals(empty, Breakdown.buildCategoryBreakdown(sameCategory, from, to))
    }

    @Test
    fun `frozen input is not mutated`() {
        // Object.freeze is unrepresentable; data classes are immutable, so the
        // snapshot comparison covers the "input untouched" contract.
        val txs = listOf(
            tx(amountPaise = 100, category = "Beta"),
            tx(amountPaise = 100, category = "Alpha"),
        )
        val snapshot = txs.map { it.copy() }
        val result = Breakdown.buildCategoryBreakdown(txs, from, to)
        assertEquals(listOf("Alpha", "Beta"), result.rows.map { it.category })
        assertEquals(snapshot, txs)
        assertEquals(listOf("Beta", "Alpha"), txs.map { it.category })
    }

    @Test
    fun `topCategoryShare first row, includes Other when it tops, null when empty or total 0`() {
        val normal = Breakdown.buildCategoryBreakdown(
            listOf(tx(amountPaise = 300, category = "Food"), tx(amountPaise = 100, category = "Travel")),
            from,
            to,
        )
        assertEquals(TopCategoryShare("Food", 75), Breakdown.topCategoryShare(normal))

        val otherTops = Breakdown.buildCategoryBreakdown(
            listOf(tx(amountPaise = 300, category = ""), tx(amountPaise = 100, category = "Food")),
            from,
            to,
        )
        assertEquals(TopCategoryShare("Other", 75), Breakdown.topCategoryShare(otherTops))

        assertNull(Breakdown.topCategoryShare(Breakdown.buildCategoryBreakdown(emptyList(), from, to)))
        assertNull(Breakdown.topCategoryShare(CategoryBreakdown(emptyList(), 0L)))
        assertNull(
            Breakdown.topCategoryShare(
                CategoryBreakdown(
                    rows = listOf(CategoryBreakdownRow("Food", 0, 0, 1, false)),
                    totalPaise = 0L,
                ),
            ),
        )
    }

    @Test
    fun `rollup child and grandchild spend rolls into the parent row (transitive)`() {
        val txs = listOf(
            tx(amountPaise = 300, category = "Food"),
            tx(amountPaise = 200, category = "Pets"),
            tx(amountPaise = 100, category = "Toys"),
            tx(amountPaise = 400, category = "Travel"),
        )
        val parentByCategory = mapOf("Pets" to "Food", "Toys" to "Pets")
        val result = Breakdown.buildCategoryBreakdown(
            txs, from, to, CategoryBreakdownOpts(parentByCategory),
        )
        assertEquals(1000L, result.totalPaise)
        assertEquals(result.totalPaise, result.rows.sumOf { it.spendPaise })
        assertEquals(
            listOf(
                CategoryBreakdownRow("Food", 600, 60, 3, false),
                CategoryBreakdownRow("Travel", 400, 40, 1, false),
            ),
            result.rows,
        )
    }

    @Test
    fun `rollup shares are floored on rolled totals (sum at most 100)`() {
        val txs = listOf(
            tx(amountPaise = 100, category = "Alpha"),
            tx(amountPaise = 100, category = "Beta"),
            tx(amountPaise = 100, category = "BetaChild"),
        )
        val parentByCategory = mapOf("BetaChild" to "Beta")
        val result = Breakdown.buildCategoryBreakdown(
            txs, from, to, CategoryBreakdownOpts(parentByCategory),
        )
        assertEquals(300L, result.totalPaise)
        assertEquals(
            listOf(
                CategoryBreakdownRow("Beta", 200, 66, 2, false),
                CategoryBreakdownRow("Alpha", 100, 33, 1, false),
            ),
            result.rows,
        )
        assertTrue(result.rows.sumOf { it.sharePctFloored } <= 100L)
    }

    @Test
    fun `rollup parent name is trimmed and uncategorized follows the parent bucket`() {
        val txs = listOf(
            tx(amountPaise = 100, category = "Food"),
            tx(amountPaise = 100, category = "Pets"),
            tx(amountPaise = 50, category = ""),
            tx(amountPaise = 25, category = "Other"),
        )
        val parentByCategory = mapOf("Pets" to " Food ")
        val result = Breakdown.buildCategoryBreakdown(
            txs, from, to, CategoryBreakdownOpts(parentByCategory),
        )
        assertEquals(
            listOf(
                CategoryBreakdownRow("Food", 200, 72, 2, false),
                CategoryBreakdownRow("Other", 75, 27, 2, true),
            ),
            result.rows,
        )
    }

    @Test
    fun `rollup unknown Other cyclic parents are ignored, no phantom rows`() {
        val txs = listOf(
            tx(amountPaise = 100, category = "Food"),
            tx(amountPaise = 50, category = "Pets"),
            tx(amountPaise = 30, category = "Alpha"),
            tx(amountPaise = 20, category = "Beta"),
        )
        val parentByCategory = mapOf(
            "Ghost" to "Nowhere", // category never appears -> no phantom 'Nowhere' row
            "Pets" to "Other", // rollup never targets the uncategorized bucket
            "Alpha" to "Beta", // Alpha <-> Beta cycle -> both keep their own rows
            "Beta" to "Alpha",
        )
        val result = Breakdown.buildCategoryBreakdown(
            txs, from, to, CategoryBreakdownOpts(parentByCategory),
        )
        assertEquals(200L, result.totalPaise)
        assertEquals(
            listOf(
                CategoryBreakdownRow("Food", 100, 50, 1, false),
                CategoryBreakdownRow("Pets", 50, 25, 1, false),
                CategoryBreakdownRow("Alpha", 30, 15, 1, false),
                CategoryBreakdownRow("Beta", 20, 10, 1, false),
            ),
            result.rows,
        )
    }

    @Test
    fun `rollup padded child keys and padded chain values resolve after trim`() {
        val txs = listOf(
            tx(amountPaise = 100, category = "Food"),
            tx(amountPaise = 200, category = "Pets"),
            tx(amountPaise = 50, category = "Toys"),
        )
        val parentByCategory = mapOf(
            " Pets " to " Food ",
            " Toys " to " Pets ",
        )
        val result = Breakdown.buildCategoryBreakdown(
            txs, from, to, CategoryBreakdownOpts(parentByCategory),
        )
        assertEquals(
            listOf(CategoryBreakdownRow("Food", 350, 100, 3, false)),
            result.rows,
        )
    }

    @Test
    fun `no opts or empty map is identical to the plain breakdown`() {
        val txs = listOf(
            tx(amountPaise = 100, category = "Pets"),
            tx(amountPaise = 100, category = "Food"),
            tx(amountPaise = 50, category = ""),
        )
        val plain = Breakdown.buildCategoryBreakdown(txs, from, to)
        assertEquals(plain, Breakdown.buildCategoryBreakdown(txs, from, to, CategoryBreakdownOpts()))
        assertEquals(
            plain,
            Breakdown.buildCategoryBreakdown(
                txs, from, to, CategoryBreakdownOpts(parentByCategory = emptyMap()),
            ),
        )
        assertEquals(
            plain,
            Breakdown.buildCategoryBreakdown(
                txs, from, to, CategoryBreakdownOpts(parentByCategory = null),
            ),
        )
    }
}

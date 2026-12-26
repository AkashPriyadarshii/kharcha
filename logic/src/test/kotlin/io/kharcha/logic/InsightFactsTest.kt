package io.kharcha.logic

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightFactsTest {
    private fun d(y: Int, m: Int, day: Int, h: Int = 12): Long =
        LocalDateTime.of(y, m, day, h, 0, 0)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

    private val now = d(2026, 4, 15) // Apr 15 2026
    private val mar = d(2026, 3, 5)
    private val feb = d(2026, 2, 5)
    private val jan = d(2026, 1, 5)
    private val dec = d(2025, 12, 5)
    private val apr = d(2026, 4, 5)
    private val dayMs = 86_400_000L
    private val maxJsDateMs = 8_640_000_000_000_000L
    private val minJsDateMs = -8_640_000_000_000_000L

    private fun t(
        ms: Long,
        paise: Long,
        category: String = "Food",
        id: String? = null,
        merchant: String? = "Shop",
        isIncome: Boolean = false,
        isDeleted: Boolean = false,
        paymentMethod: String? = null,
    ): InsightTxLike = InsightTxLike(
        id = id,
        merchant = merchant,
        amountPaise = paise,
        isIncome = isIncome,
        category = category,
        timestampMs = ms,
        isDeleted = isDeleted,
        paymentMethod = paymentMethod,
    )

    private fun foodGroup(bigAmt: Long, id: String = "big", merchant: String? = "BigShop"): List<InsightTxLike> = listOf(
        t(apr, 1000L, "Food", id = "a", merchant = "A"),
        t(apr, 1000L, "Food", id = "b", merchant = "B"),
        t(apr, 1000L, "Food", id = "c", merchant = "C"),
        t(apr, 1000L, "Food", id = "d", merchant = "D"),
        t(apr, bigAmt, "Food", id = id, merchant = merchant),
    )

    private fun bill(
        id: String = "b1",
        merchant: String = "Electric",
        amountPaise: Long = 150_000L,
        cadence: BillCadence = BillCadence.MONTHLY,
        nextDueMs: Long = now + dayMs,
        lastPaidMs: Long? = null,
        paymentsMade: Long = 0,
        totalPayments: Long? = null,
        active: Boolean = true,
    ): TrackedBillLike = TrackedBillLike(
        id = id,
        merchant = merchant,
        amountPaise = amountPaise,
        cadence = cadence,
        nextDueMs = nextDueMs,
        lastPaidMs = lastPaidMs,
        paymentsMade = paymentsMade,
        totalPayments = totalPayments,
        active = active,
    )

    private fun card(
        key: String = "hdfc|1234",
        bankName: String = "HDFC",
        mask: String = "1234",
        creditLimitPaise: Long? = 100_000L,
        derivedBalancePaise: Long? = -80_000L,
    ): CardUseInput = CardUseInput(
        key = key,
        bankName = bankName,
        mask = mask,
        creditLimitPaise = creditLimitPaise,
        derivedBalancePaise = derivedBalancePaise,
    )

    private val merchantBase: List<InsightTxLike> =
        listOf(9000L, 10000L, 10000L, 11000L, 9500L, 10500L, 10000L, 9800L).mapIndexed { i, p ->
            t(mar - i * dayMs, p, "Food", id = "b$i", merchant = "Cafe Day")
        }

    // --- detectCategorySpikes ---

    @Test
    fun `spike fires at exactly 1_5x usual with material excess`() {
        val txs = listOf(t(mar, 10000L), t(feb, 10000L), t(apr, 15000L))
        assertEquals(
            listOf(CategorySpike("Food", 15000L, 10000L, 5000L, 50L)),
            InsightFacts.detectCategorySpikes(txs, now),
        )
    }

    @Test
    fun `spike no fire at 1_49x nor 1 paise below 1_5x`() {
        val base = listOf(t(mar, 10000L), t(feb, 10000L))
        assertEquals(emptyList<CategorySpike>(), InsightFacts.detectCategorySpikes(base + t(apr, 14900L), now))
        assertEquals(emptyList<CategorySpike>(), InsightFacts.detectCategorySpikes(base + t(apr, 14999L), now))
    }

    @Test
    fun `spike mean over 3 differing baselines, pctOver rounds half-up`() {
        val txs = listOf(t(jan, 10000L), t(feb, 20000L), t(mar, 30000L), t(apr, 30000L))
        assertEquals(
            listOf(CategorySpike("Food", 30000L, 20000L, 10000L, 50L)),
            InsightFacts.detectCategorySpikes(txs, now),
        )
        val roundTxs = listOf(t(mar, 10000L), t(feb, 10000L), t(apr, 15555L))
        assertEquals(56L, InsightFacts.detectCategorySpikes(roundTxs, now)[0].pctOver) // 55.55 -> 56
    }

    @Test
    fun `spike meanOrNull floors non-exact baseline mean instead of rounding half-up`() {
        // Sum 30002 / 3 = 10000.666... -> JS Math.floor gives 10000 (not 10001).
        // At current 15000, 2*15000 >= 3*10000 fires; rounding to 10001 would miss it.
        val txs = listOf(t(jan, 10002L), t(feb, 10000L), t(mar, 10000L), t(apr, 15000L))
        assertEquals(
            listOf(CategorySpike("Food", 15000L, 10000L, 5000L, 50L)),
            InsightFacts.detectCategorySpikes(txs, now),
        )
        // Also verify 2-element half remainder: sum 20001 / 2 = 10000.5 -> floors to 10000.
        val twoBase = listOf(t(mar, 10001L), t(feb, 10000L), t(apr, 15000L))
        assertEquals(
            listOf(CategorySpike("Food", 15000L, 10000L, 5000L, 50L)),
            InsightFacts.detectCategorySpikes(twoBase, now),
        )
    }

    @Test
    fun `spike no fire with fewer than 2 baselines`() {
        assertEquals(emptyList<CategorySpike>(), InsightFacts.detectCategorySpikes(listOf(t(mar, 10000L), t(apr, 99999L)), now))
        assertEquals(emptyList<CategorySpike>(), InsightFacts.detectCategorySpikes(listOf(t(apr, 99999L)), now))
        // Zero-paise rows are not activity: still no baseline.
        assertEquals(
            emptyList<CategorySpike>(),
            InsightFacts.detectCategorySpikes(listOf(t(mar, 0L), t(feb, 0L), t(apr, 99999L)), now),
        )
    }

    @Test
    fun `spike baselines only from the 3 immediately prior months`() {
        // Dec + Jan activity, nothing in Feb/Mar: only 1 baseline inside the window.
        val txs = listOf(t(dec, 10000L), t(jan, 10000L), t(apr, 15000L))
        assertEquals(emptyList<CategorySpike>(), InsightFacts.detectCategorySpikes(txs, now))
    }

    @Test
    fun `spike materiality boundary - excess exactly 5 pct fires, 1 paise below does not`() {
        // Food usual 10000; Rent 190000 in each baseline month -> mean total 200000, 5% = 10000.
        val base = listOf(t(mar, 10000L), t(feb, 10000L), t(mar, 190000L, "Rent"), t(feb, 190000L, "Rent"))
        assertEquals(emptyList<CategorySpike>(), InsightFacts.detectCategorySpikes(base + t(apr, 19999L), now))
        assertEquals(
            listOf(CategorySpike("Food", 20000L, 10000L, 10000L, 100L)),
            InsightFacts.detectCategorySpikes(base + t(apr, 20000L), now),
        )
    }

    @Test
    fun `spike Other and empty category are excluded as candidates`() {
        val txs = listOf(
            t(mar, 10000L, "Other"), t(feb, 10000L, "Other"), t(apr, 20000L, "Other"),
            t(mar, 10000L, ""), t(feb, 10000L, ""), t(apr, 20000L, ""),
        )
        assertEquals(emptyList<CategorySpike>(), InsightFacts.detectCategorySpikes(txs, now))
    }

    @Test
    fun `spike deleted Transfer income future rows never count`() {
        val txs = listOf(
            t(mar, 10000L), t(feb, 10000L),
            t(mar, 100000L, "Food", isDeleted = true),
            t(apr, 15000L),
            t(apr, 100000L, "Food", isDeleted = true),
            t(apr, 100000L, "Transfer"),
            t(apr, 100000L, "Food", isIncome = true),
            t(d(2026, 4, 20), 100000L),
        )
        assertEquals(
            listOf(CategorySpike("Food", 15000L, 10000L, 5000L, 50L)),
            InsightFacts.detectCategorySpikes(txs, now),
        )
    }

    @Test
    fun `spike paymentMethod TRANSFER rows never inflate current or baseline spend`() {
        val txs = listOf(
            t(mar, 10000L), t(feb, 10000L),
            t(mar, 100000L, "Food", paymentMethod = "TRANSFER"),
            t(apr, 100000L, "Food", paymentMethod = "TRANSFER"),
            t(apr, 15000L),
        )
        assertEquals(
            listOf(CategorySpike("Food", 15000L, 10000L, 5000L, 50L)),
            InsightFacts.detectCategorySpikes(txs, now),
        )
    }

    @Test
    fun `spike capped at 3, sorted by pctOver desc`() {
        val cats = listOf("A" to 30000L, "B" to 40000L, "C" to 20000L, "D" to 25000L)
        val txs = mutableListOf<InsightTxLike>()
        for ((c, _) in cats) {
            txs.add(t(mar, 10000L, c))
            txs.add(t(feb, 10000L, c))
        }
        for ((c, amt) in cats) {
            txs.add(t(apr, amt, c))
        }
        val out = InsightFacts.detectCategorySpikes(txs, now)
        assertEquals(listOf("B", "A", "D"), out.map { it.category })
        assertEquals(listOf(300L, 200L, 150L), out.map { it.pctOver })
    }

    @Test
    fun `spike current sum beyond Long saturates instead of wrapping negative`() {
        val out = InsightFacts.detectCategorySpikes(
            listOf(
                t(mar, 1_000_000_000_000_000_000L),
                t(feb, 1_000_000_000_000_000_000L),
                t(apr, 5_000_000_000_000_000_000L),
                t(apr, 5_000_000_000_000_000_000L),
            ),
            now,
        )
        assertEquals(1, out.size)
        // Oracle's current is 1e19, past Long.MAX: saturate, never a negative wrap.
        assertEquals(Long.MAX_VALUE, out[0].currentPaise)
        assertEquals(1_000_000_000_000_000_000L, out[0].usualPaise)
        // 9e18 still fits Long, so it stays exact.
        assertEquals(9_000_000_000_000_000_000L, out[0].excessPaise)
        assertEquals(900L, out[0].pctOver)
    }

    @Test
    fun `spike pctOver beyond Long saturates`() {
        val out = InsightFacts.detectCategorySpikes(
            listOf(t(mar, 1L), t(feb, 1L), t(apr, 1_000_000_000_000_000_000L)),
            now,
        )
        assertEquals(1, out.size)
        assertEquals(1L, out[0].usualPaise)
        assertEquals(999_999_999_999_999_999L, out[0].excessPaise)
        assertEquals(Long.MAX_VALUE, out[0].pctOver)
    }

    // --- detectLargeTransactions ---

    @Test
    fun `large-tx exactly 3x median does not fire, 1 paise above fires with multiple 3`() {
        assertEquals(emptyList<LargeTransactionFlag>(), InsightFacts.detectLargeTransactions(foodGroup(3000L), now))
        assertEquals(
            listOf(LargeTransactionFlag("big", "BigShop", "Food", 3001L, 1000L, 3L)),
            InsightFacts.detectLargeTransactions(foodGroup(3001L), now),
        )
    }

    @Test
    fun `large-tx fewer than 5 in group never fires and excluded rows do not reach 5`() {
        val plain = listOf(
            t(apr, 1000L), t(apr, 1000L), t(apr, 1000L),
            t(apr, 3001L, "Food", id = "big", merchant = "BigShop"),
        )
        assertEquals(emptyList<LargeTransactionFlag>(), InsightFacts.detectLargeTransactions(plain, now))
        assertEquals(
            emptyList<LargeTransactionFlag>(),
            InsightFacts.detectLargeTransactions(plain + t(apr, 1000L, "Food", isDeleted = true), now),
        )
    }

    @Test
    fun `large-tx deleted Transfer income future rows are not candidates and not in the pool`() {
        val txs = foodGroup(3001L) + listOf(
            t(apr, 99999L, "Food", id = "del", isDeleted = true),
            t(apr, 99999L, "Transfer", id = "tr"),
            t(apr, 99999L, "Food", id = "inc", isIncome = true),
            t(d(2026, 4, 20), 99999L, "Food", id = "fut"),
        )
        assertEquals(
            listOf(LargeTransactionFlag("big", "BigShop", "Food", 3001L, 1000L, 3L)),
            InsightFacts.detectLargeTransactions(txs, now),
        )
    }

    @Test
    fun `large-tx even-count median is half-up mean of middles`() {
        fun mk(bigAmt: Long) = listOf(
            t(apr, 900L), t(apr, 1000L), t(apr, 1000L), t(apr, 1001L), t(apr, 1100L),
            t(apr, bigAmt, "Food", id = "big", merchant = "BigShop"),
        )
        assertEquals(emptyList<LargeTransactionFlag>(), InsightFacts.detectLargeTransactions(mk(3003L), now))
        assertEquals(
            listOf(LargeTransactionFlag("big", "BigShop", "Food", 3004L, 1001L, 3L)),
            InsightFacts.detectLargeTransactions(mk(3004L), now),
        )
    }

    @Test
    fun `large-tx currentMonthOnly defaults to current month and false scans all history`() {
        val old = listOf(
            t(mar, 1000L, "Food", id = "a"), t(mar, 1000L, "Food", id = "b"),
            t(mar, 1000L, "Food", id = "c"), t(mar, 1000L, "Food", id = "d"),
            t(mar, 3001L, "Food", id = "old", merchant = "OldShop"),
        )
        assertEquals(emptyList<LargeTransactionFlag>(), InsightFacts.detectLargeTransactions(old, now))
        assertEquals(
            listOf(LargeTransactionFlag("old", "OldShop", "Food", 3001L, 1000L, 3L)),
            InsightFacts.detectLargeTransactions(old, now, false),
        )
        assertEquals(
            listOf(LargeTransactionFlag("old", "OldShop", "Food", 3001L, 1000L, 3L)),
            InsightFacts.detectLargeTransactions(old, now, LargeTransactionOptions(currentMonthOnly = false)),
        )
    }

    @Test
    fun `large-tx excludeMerchants removes rows from pool and candidates`() {
        assertEquals(
            emptyList<LargeTransactionFlag>(),
            InsightFacts.detectLargeTransactions(foodGroup(3001L), now, true, setOf("BigShop")),
        )
        assertEquals(
            emptyList<LargeTransactionFlag>(),
            InsightFacts.detectLargeTransactions(foodGroup(3001L), now, true, setOf("bigshop")),
        )
        val txs = listOf(
            t(apr, 1000L, "Food", id = "sub", merchant = "SubMerchant"),
            t(apr, 1000L, "Food", id = "a", merchant = "A"),
            t(apr, 1000L, "Food", id = "b", merchant = "B"),
            t(apr, 1000L, "Food", id = "c", merchant = "C"),
            t(apr, 3001L, "Food", id = "big", merchant = "BigShop"),
        )
        assertEquals(
            listOf(LargeTransactionFlag("big", "BigShop", "Food", 3001L, 1000L, 3L)),
            InsightFacts.detectLargeTransactions(txs, now),
        )
        assertEquals(
            emptyList<LargeTransactionFlag>(),
            InsightFacts.detectLargeTransactions(txs, now, true, setOf("SubMerchant")),
        )
    }

    @Test
    fun `large-tx paymentMethod TRANSFER rows are neither pool nor candidate`() {
        fun other(paise: Long, id: String? = null, merchant: String? = "Shop", paymentMethod: String? = null) =
            t(apr, paise, "Other", id = id, merchant = merchant, paymentMethod = paymentMethod)
        val base = listOf(
            other(1000L, id = "a"), other(1000L, id = "b"), other(1000L, id = "c"), other(1000L, id = "d"),
        )
        val transfer = other(3001L, id = "tr", paymentMethod = "TRANSFER")
        assertEquals(emptyList<LargeTransactionFlag>(), InsightFacts.detectLargeTransactions(base + transfer, now))
        val ordinary = other(3001L, id = "big", merchant = "BigShop")
        assertEquals(
            listOf(LargeTransactionFlag("big", "BigShop", "Other", 3001L, 1000L, 3L)),
            InsightFacts.detectLargeTransactions(base + ordinary, now),
        )
    }

    @Test
    fun `large-tx sorted by amount desc, multiple floored`() {
        val txs = listOf(
            t(apr, 1000L, "Food", id = "f1"), t(apr, 1000L, "Food", id = "f2"),
            t(apr, 1000L, "Food", id = "f3"), t(apr, 1000L, "Food", id = "f4"),
            t(apr, 4001L, "Food", id = "bigFood", merchant = "FoodBig"),
            t(apr, 2000L, "Travel", id = "t1"), t(apr, 2000L, "Travel", id = "t2"),
            t(apr, 2000L, "Travel", id = "t3"), t(apr, 2000L, "Travel", id = "t4"),
            t(apr, 10001L, "Travel", id = "bigTravel", merchant = "TravelBig"),
        )
        assertEquals(
            listOf(
                LargeTransactionFlag("bigTravel", "TravelBig", "Travel", 10001L, 2000L, 5L),
                LargeTransactionFlag("bigFood", "FoodBig", "Food", 4001L, 1000L, 4L),
            ),
            InsightFacts.detectLargeTransactions(txs, now),
        )
    }

    @Test
    fun `large-tx missing merchant and id tolerated`() {
        fun raw(paise: Long) = InsightTxLike(amountPaise = paise, isIncome = false, category = "Food", timestampMs = apr)
        val txs = listOf(raw(1000L), raw(1000L), raw(1000L), raw(1000L), raw(3001L))
        val out = InsightFacts.detectLargeTransactions(txs, now)
        assertEquals(1, out.size)
        assertEquals("", out[0].merchant)
        assertNull(out[0].txId)
        assertEquals(3001L, out[0].amountPaise)
    }

    // --- detectBillsDueFacts ---

    @Test
    fun `bills-due flags an occurrence inside the 3-day window`() {
        assertEquals(
            listOf(BillDueFact("b1", "Electric", 150_000L, now + dayMs)),
            InsightFacts.detectBillsDueFacts(listOf(bill()), now),
        )
    }

    @Test
    fun `bills-due window is open now to closed plus 3d`() {
        assertEquals(emptyList<BillDueFact>(), InsightFacts.detectBillsDueFacts(listOf(bill(nextDueMs = now)), now))
        assertEquals(emptyList<BillDueFact>(), InsightFacts.detectBillsDueFacts(listOf(bill(nextDueMs = now - 1L)), now))
        assertEquals(
            emptyList<BillDueFact>(),
            InsightFacts.detectBillsDueFacts(listOf(bill(nextDueMs = now + 3L * dayMs + 1L)), now),
        )
        assertEquals(
            listOf(BillDueFact("b1", "Electric", 150_000L, now + 3L * dayMs)),
            InsightFacts.detectBillsDueFacts(listOf(bill(nextDueMs = now + 3L * dayMs)), now),
        )
    }

    @Test
    fun `bills-due anchored occurrences step past anchor into window`() {
        val pastAnchor = bill(nextDueMs = d(2026, 3, 16))
        assertEquals(
            listOf(BillDueFact("b1", "Electric", 150_000L, d(2026, 4, 16))),
            InsightFacts.detectBillsDueFacts(listOf(pastAnchor), now),
        )
        val weeklyOut = bill(cadence = BillCadence.WEEKLY, nextDueMs = now - 10L * dayMs)
        assertEquals(emptyList<BillDueFact>(), InsightFacts.detectBillsDueFacts(listOf(weeklyOut), now))
        val weeklyIn = bill(cadence = BillCadence.WEEKLY, nextDueMs = now - 11L * dayMs)
        assertEquals(
            listOf(BillDueFact("b1", "Electric", 150_000L, now - 11L * dayMs + 14L * dayMs)),
            InsightFacts.detectBillsDueFacts(listOf(weeklyIn), now),
        )
    }

    @Test
    fun `bills-due inactive and ended bills never flag`() {
        assertEquals(emptyList<BillDueFact>(), InsightFacts.detectBillsDueFacts(listOf(bill(active = false)), now))
        assertEquals(
            emptyList<BillDueFact>(),
            InsightFacts.detectBillsDueFacts(listOf(bill(paymentsMade = 2L, totalPayments = 2L)), now),
        )
        assertEquals(
            emptyList<BillDueFact>(),
            InsightFacts.detectBillsDueFacts(listOf(bill(paymentsMade = 3L, totalPayments = 2L)), now),
        )
        assertEquals(1, InsightFacts.detectBillsDueFacts(listOf(bill(paymentsMade = 1L, totalPayments = 2L)), now).size)
    }

    @Test
    fun `bills-due invalid bill rows are skipped, valid rows still flag`() {
        val invalid = listOf(
            bill(id = "bad-id", amountPaise = 0L),
            bill(id = "bad-amt-neg", amountPaise = -5L),
            bill(id = "bad-merchant", merchant = "   "),
            bill(id = "bad-due-zero", nextDueMs = 0L),
            bill(id = ""),
            bill(id = "bad-payments", paymentsMade = -1L),
        )
        assertEquals(emptyList<BillDueFact>(), InsightFacts.detectBillsDueFacts(invalid, now))
        assertEquals(
            listOf(BillDueFact("ok", "Electric", 150_000L, now + dayMs)),
            InsightFacts.detectBillsDueFacts(invalid + bill(id = "ok"), now),
        )
    }

    @Test
    fun `bills-due sorted by due asc, capped at 3, one flag per bill`() {
        val bills = listOf(
            bill(id = "late", merchant = "Late", nextDueMs = now + 3L * dayMs),
            bill(id = "early", merchant = "Early", nextDueMs = now + 1L * dayMs, cadence = BillCadence.WEEKLY),
            bill(id = "mid", merchant = "Mid", nextDueMs = now + 2L * dayMs),
            bill(id = "latest", merchant = "Latest", nextDueMs = now + 3L * dayMs, amountPaise = 1L),
        )
        val out = InsightFacts.detectBillsDueFacts(bills, now)
        assertEquals(listOf("early", "mid", "late"), out.map { it.billId })
        assertEquals(1, out.count { it.billId == "early" })
    }

    // --- detectCardUseFacts ---

    @Test
    fun `card-use flags at exactly 80 pct utilization`() {
        assertEquals(emptyList<CardUseFact>(), InsightFacts.detectCardUseFacts(listOf(card(derivedBalancePaise = -79_000L))))
        assertEquals(emptyList<CardUseFact>(), InsightFacts.detectCardUseFacts(listOf(card(derivedBalancePaise = -79_999L))))
        assertEquals(
            listOf(CardUseFact("hdfc|1234", "HDFC ••1234", 80L, 80_000L, 100_000L)),
            InsightFacts.detectCardUseFacts(listOf(card())),
        )
    }

    @Test
    fun `card-use positive and zero derived balance never flag`() {
        assertEquals(emptyList<CardUseFact>(), InsightFacts.detectCardUseFacts(listOf(card(derivedBalancePaise = 50_000L))))
        assertEquals(emptyList<CardUseFact>(), InsightFacts.detectCardUseFacts(listOf(card(derivedBalancePaise = 0L))))
        assertEquals(emptyList<CardUseFact>(), InsightFacts.detectCardUseFacts(listOf(card(derivedBalancePaise = 1L))))
    }

    @Test
    fun `card-use null or invalid limit or derived balance never flags`() {
        assertEquals(emptyList<CardUseFact>(), InsightFacts.detectCardUseFacts(listOf(card(creditLimitPaise = null))))
        assertEquals(emptyList<CardUseFact>(), InsightFacts.detectCardUseFacts(listOf(card(derivedBalancePaise = null))))
        assertEquals(emptyList<CardUseFact>(), InsightFacts.detectCardUseFacts(listOf(card(creditLimitPaise = 0L))))
        assertEquals(emptyList<CardUseFact>(), InsightFacts.detectCardUseFacts(listOf(card(creditLimitPaise = -100L))))
        assertEquals(emptyList<CardUseFact>(), InsightFacts.detectCardUseFacts(listOf(card(key = "  "))))
    }

    @Test
    fun `card-use utilization floors and scales past 100 pct with BigInt boundary`() {
        assertEquals(85L, InsightFacts.detectCardUseFacts(listOf(card(derivedBalancePaise = -85_555L)))[0].utilizationPctFloored)
        assertEquals(
            listOf(CardUseFact("hdfc|1234", "HDFC ••1234", 150L, 150_000L, 100_000L)),
            InsightFacts.detectCardUseFacts(listOf(card(derivedBalancePaise = -150_000L))),
        )
        val bigLimit = 1_000_000_000_000_000L
        val bigOwed80 = (bigLimit * 4L) / 5L
        assertEquals(
            emptyList<CardUseFact>(),
            InsightFacts.detectCardUseFacts(listOf(card(creditLimitPaise = bigLimit, derivedBalancePaise = -(bigOwed80 - 1L)))),
        )
        assertEquals(
            80L,
            InsightFacts.detectCardUseFacts(listOf(card(creditLimitPaise = bigLimit, derivedBalancePaise = -bigOwed80)))[0].utilizationPctFloored,
        )
    }

    @Test
    fun `card-use label trims parts and falls back to Card`() {
        fun labelOf(bankName: String, mask: String) =
            InsightFacts.detectCardUseFacts(listOf(card(bankName = bankName, mask = mask)))[0].label
        assertEquals("HDFC ••1234", labelOf(" HDFC ", " 1234 "))
        assertEquals("HDFC", labelOf("HDFC", ""))
        assertEquals("••1234", labelOf("", "1234"))
        assertEquals("Card", labelOf(" ", " "))
    }

    @Test
    fun `card-use sorted by utilization desc, capped at 3`() {
        val cards = listOf(
            card(key = "a|1", bankName = "A", mask = "1", derivedBalancePaise = -85_000L),
            card(key = "b|2", bankName = "B", mask = "2", derivedBalancePaise = -95_000L),
            card(key = "c|3", bankName = "C", mask = "3", derivedBalancePaise = -90_000L),
            card(key = "d|4", bankName = "D", mask = "4", derivedBalancePaise = -81_000L),
        )
        val out = InsightFacts.detectCardUseFacts(cards)
        assertEquals(listOf("b|2", "c|3", "a|1"), out.map { it.key })
        assertEquals(listOf(95L, 90L, 85L), out.map { it.utilizationPctFloored })
    }

    // --- detectMerchantOutliers ---

    @Test
    fun `merchant-outlier MAD z gt 3_5 AND gt 3x median AND excess ge 500 flags`() {
        val out = InsightFacts.detectMerchantOutliers(
            merchantBase + t(apr, 200000L, "Food", id = "big", merchant = "Cafe Day"),
            now,
        )
        assertEquals(1, out.size)
        assertEquals("big", out[0].txId)
        assertEquals("Cafe Day", out[0].merchant)
        assertEquals(10000L, out[0].medianPaise)
        assertEquals(20L, out[0].multiple)
        assertEquals(190000L, out[0].excessPaise)
        assertTrue("modifiedZ=${out[0].modifiedZ}", out[0].modifiedZ!! > 3.5)
    }

    @Test
    fun `merchant-outlier excess below 500 and lt 3x median and lt 8 priors never flag`() {
        val lowExcess = InsightFacts.detectMerchantOutliers(
            merchantBase + t(apr, 31000L, "Food", id = "x", merchant = "Cafe Day"),
            now,
        )
        assertEquals(emptyList<MerchantOutlierFlag>(), lowExcess)
        val smallMultiple = InsightFacts.detectMerchantOutliers(
            merchantBase + t(apr, 29000L, "Food", id = "y", merchant = "Cafe Day"),
            now,
        )
        assertEquals(emptyList<MerchantOutlierFlag>(), smallMultiple)
        val thin = InsightFacts.detectMerchantOutliers(
            merchantBase.take(7) + t(apr, 200000L, "Food", id = "big", merchant = "Cafe Day"),
            now,
        )
        assertEquals(emptyList<MerchantOutlierFlag>(), thin)
    }

    @Test
    fun `merchant-outlier MAD=0 falls back to 3x-median rule`() {
        val flat = (0 until 8).map { i ->
            t(mar - i * dayMs, 10000L, "Subscriptions", id = "s$i", merchant = "StreamCo")
        }
        val out = InsightFacts.detectMerchantOutliers(
            flat + t(apr, 70000L, "Subscriptions", id = "big", merchant = "StreamCo"),
            now,
        )
        assertEquals(1, out.size)
        assertNull(out[0].modifiedZ)
        assertEquals(7L, out[0].multiple)
        assertEquals(
            emptyList<MerchantOutlierFlag>(),
            InsightFacts.detectMerchantOutliers(
                flat + t(apr, 25000L, "Subscriptions", id = "small", merchant = "StreamCo"),
                now,
            ),
        )
    }

    @Test
    fun `merchant-outlier Rent Loan Transfer excluded and blank never flag`() {
        fun big(
            category: String = "Food",
            merchant: String? = "Cafe Day",
        ) = t(apr, 500000L, category, id = "big", merchant = merchant)
        assertEquals(emptyList<MerchantOutlierFlag>(), InsightFacts.detectMerchantOutliers(merchantBase + big(category = "Rent"), now))
        assertEquals(emptyList<MerchantOutlierFlag>(), InsightFacts.detectMerchantOutliers(merchantBase + big(category = "Loan"), now))
        assertEquals(emptyList<MerchantOutlierFlag>(), InsightFacts.detectMerchantOutliers(merchantBase + big(category = "Transfer"), now))
        assertEquals(
            emptyList<MerchantOutlierFlag>(),
            InsightFacts.detectMerchantOutliers(
                merchantBase + big(),
                now,
                MerchantOutlierOptions(excludeMerchants = setOf("cafe day")),
            ),
        )
        assertEquals(emptyList<MerchantOutlierFlag>(), InsightFacts.detectMerchantOutliers(merchantBase + big(merchant = "  "), now))
    }

    // --- JS whitespace & extreme/overflow guards ---

    @Test
    fun `unicode NBSP whitespace trims and normalizes across detectors`() {
        assertEquals(
            emptyList<LargeTransactionFlag>(),
            InsightFacts.detectLargeTransactions(
                foodGroup(3001L, merchant = "\u00A0Big  \u00A0Shop\u00A0"),
                now,
                true,
                setOf(" big shop "),
            ),
        )
        val nbspBase = (0 until 8).map { i ->
            t(mar - i * dayMs, 10000L, "Food", id = "n$i", merchant = "Cafe\u00A0Day")
        }
        val nbspOut = InsightFacts.detectMerchantOutliers(
            nbspBase + t(apr, 70000L, "Food", id = "big", merchant = "\u00A0cafe  day\u00A0"),
            now,
        )
        assertEquals(1, nbspOut.size)
        assertEquals("cafe  day", nbspOut[0].merchant)
        assertEquals(
            emptyList<MerchantOutlierFlag>(),
            InsightFacts.detectMerchantOutliers(
                nbspBase + t(apr, 70000L, "Food", id = "big", merchant = "\u00A0cafe  day\u00A0"),
                now,
                MerchantOutlierOptions(excludeMerchants = setOf("\u00A0CAFE\u00A0DAY\u00A0")),
            ),
        )
        assertEquals(
            emptyList<BillDueFact>(),
            InsightFacts.detectBillsDueFacts(
                listOf(bill(id = "\u00A0"), bill(id = "m", merchant = "\u00A0")),
                now,
            ),
        )
        assertEquals(
            listOf(BillDueFact("b1", "Electric", 150_000L, now + dayMs)),
            InsightFacts.detectBillsDueFacts(listOf(bill(merchant = "\u00A0Electric\u00A0")), now),
        )
        assertEquals(
            emptyList<CardUseFact>(),
            InsightFacts.detectCardUseFacts(listOf(card(key = "\u00A0"))),
        )
        assertEquals(
            "HDFC ••1234",
            InsightFacts.detectCardUseFacts(listOf(card(bankName = "\u00A0HDFC\u00A0", mask = "\u00A01234\u00A0")))[0].label,
        )
    }

    @Test
    fun `extreme timestamps and BigInteger overflow guards behave safely`() {
        // Category spikes: out-of-range nowMs returns empty; out-of-range tx ignored.
        val baseSpikes = listOf(t(mar, 10000L), t(feb, 10000L), t(apr, 15000L))
        assertEquals(emptyList<CategorySpike>(), InsightFacts.detectCategorySpikes(baseSpikes, maxJsDateMs + 1L))
        assertEquals(emptyList<CategorySpike>(), InsightFacts.detectCategorySpikes(baseSpikes, minJsDateMs - 1L))
        assertEquals(emptyList<CategorySpike>(), InsightFacts.detectCategorySpikes(baseSpikes, Long.MAX_VALUE))
        assertEquals(emptyList<CategorySpike>(), InsightFacts.detectCategorySpikes(baseSpikes, Long.MIN_VALUE))
        assertEquals(
            listOf(CategorySpike("Food", 15000L, 10000L, 5000L, 50L)),
            InsightFacts.detectCategorySpikes(baseSpikes + t(minJsDateMs - 1L, 99999L), now),
        )

        // Category spikes: exact BigInteger sum, comparison, and roundHalfUpDiv at huge magnitudes.
        val bigSpikes = listOf(
            t(mar, 5_000_000_000_000_000_000L),
            t(feb, 5_000_000_000_000_000_000L),
            t(apr, 7_500_000_000_000_000_000L),
        )
        assertEquals(
            listOf(
                CategorySpike(
                    "Food",
                    7_500_000_000_000_000_000L,
                    5_000_000_000_000_000_000L,
                    2_500_000_000_000_000_000L,
                    50L,
                ),
            ),
            InsightFacts.detectCategorySpikes(bigSpikes, now),
        )
        // roundHalfUpDiv exact boundary where excess*100/usual is 50.5 - 2.5e-14 (50) vs 50.5 (51).
        val justBelowHalf = listOf(
            t(mar, 4_000_000_000_000_000L),
            t(feb, 4_000_000_000_000_000L),
            t(apr, 6_019_999_999_999_999L),
        )
        assertEquals(50L, InsightFacts.detectCategorySpikes(justBelowHalf, now)[0].pctOver)
        val exactHalf = listOf(
            t(mar, 4_000_000_000_000_000L),
            t(feb, 4_000_000_000_000_000L),
            t(apr, 6_020_000_000_000_000L),
        )
        assertEquals(51L, InsightFacts.detectCategorySpikes(exactHalf, now)[0].pctOver)

        // Large transactions: out-of-range nowMs with currentMonthOnly returns empty; 3*median does not overflow.
        assertEquals(emptyList<LargeTransactionFlag>(), InsightFacts.detectLargeTransactions(foodGroup(3001L), maxJsDateMs + 1L))
        assertEquals(emptyList<LargeTransactionFlag>(), InsightFacts.detectLargeTransactions(foodGroup(3001L), Long.MIN_VALUE))
        val bigLargeGroup = listOf(
            t(apr, 4_000_000_000_000_000_000L, "Food", id = "a"),
            t(apr, 4_000_000_000_000_000_000L, "Food", id = "b"),
            t(apr, 4_000_000_000_000_000_000L, "Food", id = "c"),
            t(apr, 4_000_000_000_000_000_000L, "Food", id = "d"),
            t(apr, 5_000_000_000_000_000_000L, "Food", id = "x"),
        )
        assertEquals(emptyList<LargeTransactionFlag>(), InsightFacts.detectLargeTransactions(bigLargeGroup, now))

        // Merchant outliers: 3*median does not overflow.
        val bigMerchantBase = (0 until 8).map { i ->
            t(mar - i * dayMs, 4_000_000_000_000_000_000L, "Food", id = "m$i", merchant = "BigCo")
        }
        assertEquals(
            emptyList<MerchantOutlierFlag>(),
            InsightFacts.detectMerchantOutliers(
                bigMerchantBase + t(apr, 5_000_000_000_000_000_000L, "Food", id = "x", merchant = "BigCo"),
                now,
            ),
        )

        // Bills due: out-of-range nowMs/nextDueMs handled safely without Long overflow on nowMs + 3d.
        assertEquals(emptyList<BillDueFact>(), InsightFacts.detectBillsDueFacts(listOf(bill()), maxJsDateMs + 1L))
        assertEquals(emptyList<BillDueFact>(), InsightFacts.detectBillsDueFacts(listOf(bill()), minJsDateMs - 1L))
        assertEquals(emptyList<BillDueFact>(), InsightFacts.detectBillsDueFacts(listOf(bill()), Long.MAX_VALUE))
        assertEquals(emptyList<BillDueFact>(), InsightFacts.detectBillsDueFacts(listOf(bill()), Long.MIN_VALUE))
        assertEquals(
            emptyList<BillDueFact>(),
            InsightFacts.detectBillsDueFacts(listOf(bill(nextDueMs = maxJsDateMs + 1L)), maxJsDateMs - 1000L),
        )
        assertEquals(
            listOf(BillDueFact("b1", "Electric", 150_000L, maxJsDateMs)),
            InsightFacts.detectBillsDueFacts(listOf(bill(nextDueMs = maxJsDateMs)), maxJsDateMs - 1000L),
        )
    }
}

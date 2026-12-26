package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 1:1 port of kharcha `src/utils/budgetRollover.test.mjs` (18 tests).
 *
 * EXCLUDED sub-cases (typed Kotlin API, JS dynamic guards have no analogue):
 *  - fractional / NaN / +Infinity numbers for basePaise, spentPaise,
 *    carryPaise, amountPaise, timestampMs or nowMs: these fields are `Long`,
 *    which is always finite and integral. Each site names the excluded value.
 *  - `undefined` for row fields / now / txs: Kotlin has no undefined; it maps
 *    to `null`, which is asserted (row fields are nullable where the JS test
 *    exercises it).
 *  - non-object values ('row', 42, 'prev', 'txs') and non-string category
 *    (42) / non-boolean rolloverEnabled ('yes'): unrepresentable in the typed
 *    data-class / List API.
 *  - null / 'junk' tx entries: `List<EffectiveBudgetTxLike>` has no null
 *    elements.
 */
class BudgetRolloverTest {
    private val max = 9_007_199_254_740_991L // Number.MAX_SAFE_INTEGER

    // Local time, 0-based months to match the JS Date helper verbatim.
    private fun at(y: Int, m: Int, day: Int, h: Int = 12, min: Int = 0, s: Int = 0, ms: Int = 0): Long =
        LocalDateTime.of(y, m + 1, day, h, min, s).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() + ms

    private fun dayStart(y: Int, m0: Int, day: Int): Long =
        LocalDateTime.of(y, m0 + 1, day, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private val now = at(2026, 2, 15)
    private val mar1 = dayStart(2026, 2, 1)
    private val apr1 = dayStart(2026, 3, 1)
    private val feb1 = dayStart(2026, 1, 1)

    private fun eTx(
        amountPaise: Long = 1000L,
        isIncome: Boolean = false,
        category: String = "Food",
        paymentMethod: String? = null,
        isDeleted: Boolean? = false,
        timestampMs: Long = at(2026, 2, 10),
    ) = EffectiveBudgetTxLike(amountPaise, isIncome, category, paymentMethod, isDeleted, timestampMs)

    private fun eRow(
        category: String = "Food",
        basePaise: Long = 10000L,
        rolloverEnabled: Boolean? = false,
        cycleStartDay: Int = 1,
        createdAtMs: Long? = at(2026, 0, 15),
    ) = EffectiveBudgetRowLike(category, basePaise, rolloverEnabled, cycleStartDay, createdAtMs)

    @Test
    fun `rolloverCarryPaise missing previous period carries 0 (null and undefined)`() {
        // JS undefined has no Kotlin value; it maps to null, asserted here.
        assertEquals(0L, BudgetRollover.rolloverCarryPaise(null))
    }

    @Test
    fun `rolloverCarryPaise unspent carries +, overspent carries -, exact spend carries 0`() {
        assertEquals(7000L, BudgetRollover.rolloverCarryPaise(RolloverPrev(10000L, 3000L)))
        assertEquals(-3000L, BudgetRollover.rolloverCarryPaise(RolloverPrev(10000L, 13000L)))
        assertEquals(0L, BudgetRollover.rolloverCarryPaise(RolloverPrev(10000L, 10000L)))
        // +-1 paise around the base.
        assertEquals(1L, BudgetRollover.rolloverCarryPaise(RolloverPrev(10000L, 9999L)))
        assertEquals(-1L, BudgetRollover.rolloverCarryPaise(RolloverPrev(10000L, 10001L)))
    }

    @Test
    fun `rolloverCarryPaise carry clamps to +-base (one period only, no accumulation beyond a single step)`() {
        // Upper end: spending nothing carries exactly +base.
        assertEquals(10000L, BudgetRollover.rolloverCarryPaise(RolloverPrev(10000L, 0L)))
        // Lower end: overspend beyond one whole base still carries only -base (single-step by construction).
        assertEquals(-10000L, BudgetRollover.rolloverCarryPaise(RolloverPrev(10000L, 20000L)))
        assertEquals(-10000L, BudgetRollover.rolloverCarryPaise(RolloverPrev(10000L, 25000L)))
        assertEquals(-10000L, BudgetRollover.rolloverCarryPaise(RolloverPrev(10000L, max)))
    }

    @Test
    fun `rolloverCarryPaise invalid previous fields return null (limit semantics - invalid base is never 0-carry)`() {
        for (badBase in listOf(0L, -100L, max + 1)) {
            assertNull(BudgetRollover.rolloverCarryPaise(RolloverPrev(basePaise = badBase, spentPaise = 0L)))
        }
        // EXCLUDED badBase 1.5 / NaN / +Infinity: unrepresentable in Long.
        for (badSpent in listOf(-1L, max + 1)) {
            assertNull(BudgetRollover.rolloverCarryPaise(RolloverPrev(basePaise = 10000L, spentPaise = badSpent)))
        }
        // EXCLUDED badSpent 1.5 / NaN / +Infinity: unrepresentable in Long.
        // Prev present but a field missing/invalid is NOT the missing-prev case.
        assertNull(BudgetRollover.rolloverCarryPaise(RolloverPrev()))
        assertNull(BudgetRollover.rolloverCarryPaise(RolloverPrev(basePaise = 10000L)))
        assertNull(BudgetRollover.rolloverCarryPaise(RolloverPrev(spentPaise = 100L)))
        // EXCLUDED 42 and 'prev': the parameter is typed RolloverPrev?.
    }

    @Test
    fun `rolloverCarryPaise MAX_SAFE_INTEGER boundaries stay exact`() {
        assertEquals(max, BudgetRollover.rolloverCarryPaise(RolloverPrev(max, 0L)))
        assertEquals(0L, BudgetRollover.rolloverCarryPaise(RolloverPrev(max, max)))
        assertEquals(1L, BudgetRollover.rolloverCarryPaise(RolloverPrev(max, max - 1)))
        assertEquals(-1L, BudgetRollover.rolloverCarryPaise(RolloverPrev(1L, max)))
        assertEquals(1L, BudgetRollover.rolloverCarryPaise(RolloverPrev(1L, 0L)))
    }

    @Test
    fun `effectiveLimitPaise base + carry, +-1 paise exact`() {
        assertEquals(17000L, BudgetRollover.effectiveLimitPaise(10000L, 7000L))
        assertEquals(7000L, BudgetRollover.effectiveLimitPaise(10000L, -3000L))
        assertEquals(10000L, BudgetRollover.effectiveLimitPaise(10000L, 0L))
        assertEquals(10001L, BudgetRollover.effectiveLimitPaise(10000L, 1L))
        assertEquals(9999L, BudgetRollover.effectiveLimitPaise(10000L, -1L))
    }

    @Test
    fun `effectiveLimitPaise floored at 0, never negative (carry may exceed a smaller new base)`() {
        assertEquals(0L, BudgetRollover.effectiveLimitPaise(10000L, -10000L))
        assertEquals(0L, BudgetRollover.effectiveLimitPaise(10000L, -10001L))
        assertEquals(0L, BudgetRollover.effectiveLimitPaise(10000L, -max))
        assertEquals(0L, BudgetRollover.effectiveLimitPaise(1L, -1L))
    }

    @Test
    fun `effectiveLimitPaise invalid base-carry returns null and sum above MAX_SAFE_INTEGER returns null`() {
        for (badBase in listOf(0L, -5L, max + 1)) {
            assertNull(BudgetRollover.effectiveLimitPaise(badBase, 0L))
        }
        // EXCLUDED badBase 1.5 / NaN / +Infinity: unrepresentable in Long.
        assertNull(BudgetRollover.effectiveLimitPaise(10000L, max + 1))
        // EXCLUDED badCarry 1.5 / NaN / +Infinity: unrepresentable in Long.
        assertNull(BudgetRollover.effectiveLimitPaise(10000L, null)) // undefined and null both map here
        assertNull(BudgetRollover.effectiveLimitPaise(max, 1L))
        assertNull(BudgetRollover.effectiveLimitPaise(max - 5, 10L))
        // Sums landing exactly on MAX_SAFE_INTEGER are still valid.
        assertEquals(max, BudgetRollover.effectiveLimitPaise(max, 0L))
        assertEquals(max, BudgetRollover.effectiveLimitPaise(max - 5, 5L))
    }

    @Test
    fun `rollover oracle agreement carry from one period applied to a new base reads one number everywhere`() {
        val carry = BudgetRollover.rolloverCarryPaise(RolloverPrev(10000L, 3000L))
        assertEquals(7000L, carry)
        assertEquals(15000L, BudgetRollover.effectiveLimitPaise(8000L, carry))
        val overCarry = BudgetRollover.rolloverCarryPaise(RolloverPrev(10000L, 13000L))
        assertEquals(5000L, BudgetRollover.effectiveLimitPaise(8000L, overCarry))
    }

    // --- computeEffectiveBudget -------------------------------------------------
    // Reference instants: now = 15 Mar 2026, cycleStartDay 1 -> window [1 Mar, 1 Apr), prev [1 Feb, 1 Mar).

    @Test
    fun `computeEffectiveBudget no rollover, base is effective, carry 0, prev window null, current spend only`() {
        val r = BudgetRollover.computeEffectiveBudget(
            eRow(),
            listOf(
                eTx(amountPaise = 3000L, timestampMs = at(2026, 2, 10)),
                eTx(amountPaise = 2000L, timestampMs = at(2026, 1, 10)), // prev window: ignored, no rollover
            ),
            now,
        )
        assertEquals(
            EffectiveBudget(10000L, 3000L, 0L, mar1, null, now - mar1, apr1 - mar1),
            r,
        )
    }

    @Test
    fun `computeEffectiveBudget rollover carries unspent prev window + and exposes prev window start`() {
        val r = BudgetRollover.computeEffectiveBudget(
            eRow(rolloverEnabled = true),
            listOf(
                eTx(amountPaise = 2000L, timestampMs = at(2026, 2, 10)),
                eTx(amountPaise = 3000L, timestampMs = at(2026, 1, 10)),
            ),
            now,
        )
        assertEquals(
            EffectiveBudget(17000L, 2000L, 7000L, mar1, feb1, now - mar1, apr1 - mar1),
            r,
        )
        // Parity pin: the prev window is derived exactly as Plan derives it.
        assertEquals(feb1, BudgetWindows.budgetWindowFor(mar1 - 1, 1)!!.startMs)
    }

    @Test
    fun `computeEffectiveBudget rollover carries overspent prev window - without flooring at a full base`() {
        val r = BudgetRollover.computeEffectiveBudget(
            eRow(rolloverEnabled = true),
            listOf(eTx(amountPaise = 13000L, timestampMs = at(2026, 1, 10))),
            now,
        )
        assertNotNull(r)
        assertEquals(-3000L, r!!.carryPaise)
        assertEquals(7000L, r.effectiveLimitPaise)
        assertEquals(0L, r.spentPaise)
    }

    @Test
    fun `computeEffectiveBudget lowered base floors effective to 0 (prev base unknown, current base assumed)`() {
        val r = BudgetRollover.computeEffectiveBudget(
            eRow(rolloverEnabled = true, basePaise = 5000L),
            listOf(
                eTx(amountPaise = 12000L, timestampMs = at(2026, 1, 10)),
                eTx(amountPaise = 1000L, timestampMs = at(2026, 2, 10)),
            ),
            now,
        )
        assertNotNull(r)
        assertEquals(-5000L, r!!.carryPaise)
        assertEquals(0L, r.effectiveLimitPaise)
        assertEquals(1000L, r.spentPaise)
        assertEquals(feb1, r.prevWindowStartMs)
    }

    @Test
    fun `computeEffectiveBudget row created this window gets no carry even with rollover on and prev spend present`() {
        val r = BudgetRollover.computeEffectiveBudget(
            eRow(rolloverEnabled = true, createdAtMs = at(2026, 2, 10)),
            listOf(
                eTx(amountPaise = 3000L, timestampMs = at(2026, 1, 10)),
                eTx(amountPaise = 2000L, timestampMs = at(2026, 2, 12)),
            ),
            now,
        )
        assertNotNull(r)
        assertEquals(0L, r!!.carryPaise)
        assertEquals(10000L, r.effectiveLimitPaise)
        assertEquals(2000L, r.spentPaise)
        assertNull(r.prevWindowStartMs)
        // Created exactly at the window start also predates nothing -> no carry.
        val atStart = BudgetRollover.computeEffectiveBudget(
            eRow(rolloverEnabled = true, createdAtMs = mar1),
            listOf(eTx(amountPaise = 3000L, timestampMs = at(2026, 1, 10))),
            now,
        )
        assertNotNull(atStart)
        assertEquals(0L, atStart!!.carryPaise)
        assertNull(atStart.prevWindowStartMs)
    }

    @Test
    fun `computeEffectiveBudget category isolation, trimmed match, Transfer guards, bounds, and counted-spend guards`() {
        val r = BudgetRollover.computeEffectiveBudget(
            eRow(rolloverEnabled = true, category = "  Food  "),
            listOf(
                // Counted current-window spend for Food (trimmed match on both sides).
                eTx(amountPaise = 1000L, timestampMs = mar1), // exactly window start: current, not prev
                eTx(amountPaise = 2000L, category = " Food ", timestampMs = at(2026, 2, 10)),
                eTx(amountPaise = 4000L, timestampMs = now), // exactly nowMs: counted
                // Counted prev-window spend.
                eTx(amountPaise = 3000L, timestampMs = feb1), // exactly prev start
                eTx(amountPaise = 500L, category = "Food  ", timestampMs = mar1 - 1), // last ms of prev
                // Excluded everywhere.
                eTx(amountPaise = 7000L, category = "Rent", timestampMs = at(2026, 2, 10)),
                eTx(amountPaise = 7000L, category = "Rent", timestampMs = at(2026, 1, 10)),
                eTx(amountPaise = 7000L, isIncome = true, timestampMs = at(2026, 2, 10)),
                eTx(amountPaise = 7000L, isDeleted = true, timestampMs = at(2026, 2, 10)),
                eTx(amountPaise = 7000L, category = "Transfer", timestampMs = at(2026, 2, 10)),
                eTx(amountPaise = 7000L, paymentMethod = "TRANSFER", timestampMs = at(2026, 2, 10)),
                eTx(amountPaise = 0L, timestampMs = at(2026, 2, 10)),
                eTx(amountPaise = -100L, timestampMs = at(2026, 2, 10)),
                // EXCLUDED amountPaise NaN: unrepresentable in Long.
                eTx(amountPaise = 7000L, timestampMs = at(2026, 2, 20)), // future-dated vs now: excluded
                // EXCLUDED timestampMs NaN: unrepresentable in Long.
                // EXCLUDED null and 'junk' entries: List<EffectiveBudgetTxLike> has no such elements.
            ),
            now,
        )
        assertNotNull(r)
        assertEquals(7000L, r!!.spentPaise) // 1000 + 2000 + 4000
        assertEquals(feb1, r.prevWindowStartMs)
        assertEquals(6500L, r.carryPaise) // prev 3500 unspent of base 10000
        assertEquals(16500L, r.effectiveLimitPaise)
    }

    @Test
    fun `computeEffectiveBudget non-1 cycleStartDay uses that cycle window for current and prev spend`() {
        // cycleStartDay 15, now 10 Mar -> window [15 Feb, 15 Mar), prev [15 Jan, 15 Feb).
        val now10 = at(2026, 2, 10)
        val r = BudgetRollover.computeEffectiveBudget(
            eRow(rolloverEnabled = true, cycleStartDay = 15, createdAtMs = at(2025, 11, 1)),
            listOf(
                eTx(amountPaise = 1000L, timestampMs = at(2026, 1, 20)), // current cycle
                eTx(amountPaise = 4000L, timestampMs = at(2026, 0, 20)), // prev cycle
                eTx(amountPaise = 9000L, timestampMs = at(2026, 2, 12)), // after now (10 Mar), still in window: excluded
            ),
            now10,
        )
        assertNotNull(r)
        assertEquals(dayStart(2026, 1, 15), r!!.windowStartMs)
        assertEquals(dayStart(2026, 0, 15), r.prevWindowStartMs)
        assertEquals(1000L, r.spentPaise)
        assertEquals(6000L, r.carryPaise)
        assertEquals(16000L, r.effectiveLimitPaise)
    }

    @Test
    fun `computeEffectiveBudget invalid row-now-txs to null, never a fabricated budget`() {
        val goodTxs = listOf(eTx())
        assertNull(BudgetRollover.computeEffectiveBudget(null, goodTxs, now))
        // EXCLUDED 'row': non-object, parameter is EffectiveBudgetRowLike?.
        for (badRow in listOf(
            eRow(category = ""),
            eRow(category = "   "),
            eRow(basePaise = 0L),
            eRow(basePaise = -100L),
            eRow(cycleStartDay = 0),
            eRow(cycleStartDay = 29),
            eRow(rolloverEnabled = null), // JS 'yes' and undefined: 'yes' excluded (not a Boolean)
            eRow(createdAtMs = null), // JS undefined
        )) {
            assertNull(BudgetRollover.computeEffectiveBudget(badRow, goodTxs, now))
        }
        // EXCLUDED row.category 42 (non-string), basePaise 1.5/NaN, cycleStartDay 1.5,
        // createdAtMs NaN/1.5: unrepresentable in the typed fields.
        assertNull(BudgetRollover.computeEffectiveBudget(eRow(), goodTxs, null)) // null and undefined
        // EXCLUDED nowMs NaN / +Infinity / 1.5: unrepresentable in Long.
        assertNull(BudgetRollover.computeEffectiveBudget(eRow(), null, now)) // null and undefined
        // EXCLUDED txs 'txs' / 42: non-array, parameter is List?.
    }

    @Test
    fun `computeEffectiveBudget spend overflow and effective-limit overflow to null`() {
        assertNull(
            BudgetRollover.computeEffectiveBudget(
                eRow(),
                listOf(eTx(amountPaise = max), eTx(amountPaise = 1L)),
                now,
            ),
        )
        // Prev spend 0 carries +base; base MAX + carry MAX overflows the safe range.
        assertNull(
            BudgetRollover.computeEffectiveBudget(
                eRow(rolloverEnabled = true, basePaise = max),
                emptyList(),
                now,
            ),
        )
    }
}

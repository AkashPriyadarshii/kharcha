package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountBalanceTest {
    private fun t(
        amountPaise: Long? = 1000L, isIncome: Boolean? = false, category: String? = "Food",
        bankName: String? = "Bank A", accountMask: String? = "1234", timestampMs: Long = 1000L,
        balancePaise: Long? = null, isDeleted: Boolean? = null, paymentMethod: String? = null, id: Any? = null,
    ) = BalanceTxLike(id, amountPaise, isIncome, category, timestampMs, isDeleted, bankName, accountMask, balancePaise, paymentMethod)

    @Test fun accountKeyOfCanonical() {
        assertEquals("bank a|1234", AccountBalance.accountKeyOf(t(bankName = "  Bank A ", accountMask = " 1234 ")))
        assertEquals("bank a|1234", AccountBalance.accountKeyOf(t(bankName = "BANK   A", accountMask = "acct 001234")))
        assertEquals("bank a|", AccountBalance.accountKeyOf(t(bankName = "Bank A", accountMask = null)))
        assertEquals("bank a|", AccountBalance.accountKeyOf(t(bankName = "Bank A", accountMask = "   ")))
        assertEquals("|1234", AccountBalance.accountKeyOf(t(bankName = "", accountMask = "1234")))
    }

    @Test fun accountKeyOfNullOnlyWhenBothEmpty() {
        assertNull(AccountBalance.accountKeyOf(t(bankName = "", accountMask = "")))
        assertNull(AccountBalance.accountKeyOf(t(bankName = "   ", accountMask = null)))
        assertNull(AccountBalance.accountKeyOf(t(bankName = null, accountMask = null)))
        assertNull(AccountBalance.accountKeyOf(t(bankName = null, accountMask = "  ")))
    }

    @Test fun deriveWalk() {
        val txs = listOf(
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(timestampMs = 2000L, amountPaise = 3000L, isIncome = false),
            t(timestampMs = 3000L, amountPaise = 5000L, isIncome = true),
            t(timestampMs = 4000L, amountPaise = 1000L, isIncome = false),
        )
        val key = "bank a|1234"
        assertEquals(10000L, AccountBalance.deriveBalanceAsOf(txs, key, 1000L))
        assertEquals(7000L, AccountBalance.deriveBalanceAsOf(txs, key, 2000L))
        assertEquals(12000L, AccountBalance.deriveBalanceAsOf(txs, key, 3500L))
        assertEquals(11000L, AccountBalance.deriveBalanceAsOf(txs, key, 4000L))
    }

    @Test fun deriveNoAnchor() {
        val key = "bank a|1234"
        assertNull(AccountBalance.deriveBalanceAsOf(emptyList(), key, 5000L))
        assertNull(AccountBalance.deriveBalanceAsOf(listOf(t(timestampMs = 1000L)), key, 5000L))
        assertNull(AccountBalance.deriveBalanceAsOf(listOf(t(timestampMs = 9000L, balancePaise = 1000L)), key, 5000L))
        assertNull(AccountBalance.deriveBalanceAsOf(listOf(t(timestampMs = 1000L, balancePaise = 1000L, isDeleted = true)), key, 5000L))
        assertNull(AccountBalance.deriveBalanceAsOf(listOf(t(timestampMs = 1000L, balancePaise = 1000L, accountMask = "9999")), key, 5000L))
        assertNull(AccountBalance.deriveBalanceAsOf(listOf(t(timestampMs = 1000L, balancePaise = 1000L)), "", 5000L))
    }

    @Test fun deriveSkipsTransferDeletedNonPositive() {
        val txs = listOf(
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(timestampMs = 2000L, amountPaise = 4000L, category = "Transfer"),
            t(timestampMs = 2100L, amountPaise = 4000L, isIncome = true, category = "Transfer"),
            t(timestampMs = 3000L, amountPaise = 7000L, isDeleted = true),
            t(timestampMs = 3100L, amountPaise = 0L, isIncome = true),
            t(timestampMs = 3200L, amountPaise = -5000L, isIncome = true),
            t(timestampMs = 4000L, amountPaise = 2000L),
        )
        assertEquals(8000L, AccountBalance.deriveBalanceAsOf(txs, "bank a|1234", 4000L))
    }

    @Test fun deriveSkipsTransferPaymentMethod() {
        val txs = listOf(
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(timestampMs = 2000L, amountPaise = 4000L, category = "Other", paymentMethod = "TRANSFER"),
            t(timestampMs = 2100L, amountPaise = 4000L, isIncome = true, category = "Other", paymentMethod = "TRANSFER"),
            t(timestampMs = 4000L, amountPaise = 2000L),
        )
        assertEquals(8000L, AccountBalance.deriveBalanceAsOf(txs, "bank a|1234", 4000L))
    }

    @Test fun deriveLatestAnchorAsOf() {
        val txs = listOf(
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(timestampMs = 2000L, amountPaise = 1000L),
            t(timestampMs = 3000L, balancePaise = 50000L, amountPaise = 0L),
            t(timestampMs = 4000L, amountPaise = 2000L, isIncome = true),
        )
        assertEquals(9000L, AccountBalance.deriveBalanceAsOf(txs, "bank a|1234", 2500L))
        assertEquals(52000L, AccountBalance.deriveBalanceAsOf(txs, "bank a|1234", 4000L))
    }

    @Test fun deriveMultipleAccounts() {
        val txs = listOf(
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(timestampMs = 1000L, bankName = "Bank B", accountMask = "5678", balancePaise = 20000L, amountPaise = 0L),
            t(timestampMs = 2000L, amountPaise = 3000L),
            t(timestampMs = 2000L, bankName = "Bank B", accountMask = "5678", amountPaise = 9000L, isIncome = true),
        )
        assertEquals(7000L, AccountBalance.deriveBalanceAsOf(txs, "bank a|1234", 3000L))
        assertEquals(29000L, AccountBalance.deriveBalanceAsOf(txs, "bank b|5678", 3000L))
    }

    @Test fun deriveUnsorted() {
        val ordered = listOf(
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(timestampMs = 2000L, amountPaise = 3000L),
            t(timestampMs = 3000L, amountPaise = 5000L, isIncome = true),
        )
        val shuffled = listOf(ordered[2], ordered[0], ordered[1])
        assertEquals(12000L, AccountBalance.deriveBalanceAsOf(shuffled, "bank a|1234", 3000L))
    }

    @Test fun deriveTieLaterInputAnchorWins() {
        val txs = listOf(
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(timestampMs = 1000L, balancePaise = 40000L, amountPaise = 0L),
            t(timestampMs = 1000L, amountPaise = 9999L),
            t(timestampMs = 2000L, amountPaise = 1000L),
        )
        assertEquals(39000L, AccountBalance.deriveBalanceAsOf(txs, "bank a|1234", 2000L))
    }

    @Test fun derivedByAccountBasic() {
        val txs = listOf(
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(timestampMs = 2000L, amountPaise = 2500L),
            t(timestampMs = 3000L, amountPaise = 500L, isIncome = true),
            t(timestampMs = 1000L, bankName = "Bank B", accountMask = "5678", balancePaise = -700L, amountPaise = 0L),
            t(timestampMs = 2000L, bankName = "Bank B", accountMask = "5678", amountPaise = 700L),
            t(timestampMs = 2000L, bankName = "Bank C", accountMask = "0000", amountPaise = 100L, isIncome = true),
            t(timestampMs = 1000L, bankName = "", accountMask = "", balancePaise = 55500L, amountPaise = 0L),
        )
        val map = AccountBalance.derivedBalancesByAccount(txs, 4000L)
        assertEquals(8000L, map["bank a|1234"])
        assertEquals(-1400L, map["bank b|5678"])
        assertFalse(map.containsKey("Bank C|0000"))
        assertEquals(2, map.size)
    }

    @Test fun derivedFallbackLatestSnapshot() {
        val txs = listOf(t(timestampMs = 9000L, balancePaise = 77700L, amountPaise = 0L))
        assertEquals(77700L, AccountBalance.derivedBalancesByAccount(txs, 1000L)["bank a|1234"])
    }

    @Test fun derivedMergesVariants() {
        val txs = listOf(
            t(timestampMs = 1000L, bankName = "Bank A", accountMask = "1234", balancePaise = 10000L, amountPaise = 0L),
            t(timestampMs = 2000L, bankName = "  BANK   a ", accountMask = "xx1234", amountPaise = 3000L),
        )
        val map = AccountBalance.derivedBalancesByAccount(txs, 3000L)
        assertEquals(1, map.size)
        assertEquals(7000L, map["bank a|1234"])
    }

    @Test fun derivedMaskOnlyGroup() {
        val txs = listOf(
            t(timestampMs = 1000L, bankName = "", accountMask = "1234", balancePaise = 55500L, amountPaise = 0L),
            t(timestampMs = 2000L, bankName = null, accountMask = "1234", amountPaise = 500L, isIncome = true),
        )
        assertEquals(56000L, AccountBalance.derivedBalancesByAccount(txs, 3000L)["|1234"])
    }

    @Test fun deriveAcceptsLegacyKey() {
        val txs = listOf(
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(timestampMs = 2000L, amountPaise = 3000L),
        )
        assertEquals(7000L, AccountBalance.deriveBalanceAsOf(txs, "Bank A|1234", 2000L))
    }

    @Test fun derivedEmpty() {
        assertTrue(AccountBalance.derivedBalancesByAccount(emptyList(), 1000L).isEmpty())
    }

    // Legacy oracle transcribed from JS test (pre-rewrite implementation).
    private fun legacySigned(tx: BalanceTxLike): Long {
        if (tx.isDeleted == true) return 0L
        if (tx.category == "Transfer" || tx.paymentMethod == "TRANSFER") return 0L
        val amount = tx.amountPaise ?: 0L
        if (amount <= 0L) return 0L
        return if (tx.isIncome == true) amount else -amount
    }

    private fun legacyDerive(txs: List<BalanceTxLike>, key: String, asOfMs: Long): Long? {
        if (key.isEmpty()) return null
        val parsed = AccountKey.parseAccountKey(key)
        val canonical = if (parsed != null) AccountKey.accountKeyFor(AccountIdentityInput(parsed.bank, parsed.mask)) ?: key else key
        data class Row(val tx: BalanceTxLike, val index: Int)
        val rows = txs.mapIndexed { i, tx -> Row(tx, i) }.filter { AccountBalance.accountKeyOf(it.tx) == canonical }
        var anchor: Row? = null
        for (row in rows) {
            if (row.tx.isDeleted == true || row.tx.balancePaise == null || row.tx.timestampMs > asOfMs) continue
            val a = anchor
            if (a == null || row.tx.timestampMs > a.tx.timestampMs ||
                (row.tx.timestampMs == a.tx.timestampMs && row.index > a.index)
            ) anchor = row
        }
        val anc = anchor ?: return null
        var balance = anc.tx.balancePaise!!
        for (row in rows) {
            if (row.tx.timestampMs <= anc.tx.timestampMs || row.tx.timestampMs > asOfMs) continue
            balance += legacySigned(row.tx)
        }
        return balance
    }

    private fun legacyDerived(txs: List<BalanceTxLike>, nowMs: Long): Map<String, Long> {
        val latest = LinkedHashMap<String, Triple<Long, Long, Int>>()
        txs.forEachIndexed { index, tx ->
            if (tx.isDeleted == true) return@forEachIndexed
            val key = AccountBalance.accountKeyOf(tx) ?: return@forEachIndexed
            val bal = tx.balancePaise ?: return@forEachIndexed
            val prev = latest[key]
            if (prev == null || tx.timestampMs > prev.second ||
                (tx.timestampMs == prev.second && index > prev.third)
            ) latest[key] = Triple(bal, tx.timestampMs, index)
        }
        val out = LinkedHashMap<String, Long>()
        for ((key, snap) in latest) out[key] = legacyDerive(txs, key, nowMs) ?: snap.first
        return out
    }

    private fun assertEquivalent(txs: List<BalanceTxLike>, nowMs: Long, label: String) {
        val actual = AccountBalance.derivedBalancesByAccount(txs, nowMs)
        val expected = legacyDerived(txs, nowMs)
        assertEquals("$label: size", expected.size, actual.size)
        assertEquals("$label: key order", expected.keys.toList(), actual.keys.toList())
        assertEquals("$label: values", expected, actual)
    }

    @Test fun equivalenceUnsortedTie() {
        val txs = listOf(
            t(timestampMs = 3000L, amountPaise = 500L, isIncome = true),
            t(timestampMs = 2000L, amountPaise = 3000L),
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(timestampMs = 1000L, balancePaise = 40000L, amountPaise = 0L),
            t(timestampMs = 1000L, amountPaise = 9999L),
        )
        assertEquivalent(txs, 3000L, "unsorted/tie")
        assertEquals(37500L, AccountBalance.derivedBalancesByAccount(txs, 3000L)["bank a|1234"])
    }

    @Test fun equivalenceKeyOrderFirstSnapshot() {
        val txs = listOf(
            t(timestampMs = 500L, bankName = "Bank B", accountMask = "5678", amountPaise = 100L, isIncome = true),
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(timestampMs = 1000L, bankName = "Bank B", accountMask = "5678", balancePaise = 20000L, amountPaise = 0L),
            t(timestampMs = 2000L, amountPaise = 3000L),
        )
        assertEquals(listOf("bank a|1234", "bank b|5678"), AccountBalance.derivedBalancesByAccount(txs, 3000L).keys.toList())
        assertEquivalent(txs, 3000L, "key-order")
    }

    @Test fun equivalenceFutureSnapshotFallback() {
        val txs = listOf(
            t(timestampMs = 9000L, balancePaise = 77700L, amountPaise = 0L),
            t(timestampMs = 9500L, amountPaise = 300L, isIncome = true),
        )
        for (nowMs in listOf(1000L, 0L, -1000L)) assertEquivalent(txs, nowMs, "fallback now=$nowMs")
        assertEquals(77700L, AccountBalance.derivedBalancesByAccount(txs, 1000L)["bank a|1234"])
    }

    @Test fun equivalenceMalformedRepresentable() {
        // JS NaN/Infinity/fractional rows excluded: unrepresentable in Long API.
        val txs = listOf(
            t(timestampMs = 2000L, amountPaise = null, isIncome = true),
            t(timestampMs = 2200L, amountPaise = -5L, isIncome = true),
            t(timestampMs = 2300L, amountPaise = 0L, isIncome = true),
            t(timestampMs = 2400L, amountPaise = 900L, isDeleted = true),
            t(timestampMs = 2500L, amountPaise = 900L, category = "Transfer"),
            t(timestampMs = 2600L, amountPaise = 900L, paymentMethod = "TRANSFER"),
            t(timestampMs = 1000L, balancePaise = 10000L, amountPaise = 0L),
            t(timestampMs = 2700L, amountPaise = 100L, isIncome = true),
        )
        assertEquivalent(txs, 4000L, "malformed")
        assertEquals(10100L, AccountBalance.derivedBalancesByAccount(txs, 4000L)["bank a|1234"])
    }

    private class Mulberry32(seed: Int) {
        private var state: Int = seed
        fun next(): Double {
            state += 0x6D2B79F5.toInt()
            var tt = state
            tt = (tt xor (tt ushr 15)) * (tt or 1)
            tt = tt xor (tt + ((tt xor (tt ushr 7)) * (tt or 61)))
            return (((tt xor (tt ushr 14)).toLong() and 0xFFFFFFFFL).toDouble() / 4294967296.0)
        }
    }

    @Test fun equivalenceSeeded200() {
        // JS pool values that are float/NaN/Infinity/undefined-typed dropped (see header note in commit).
        val rand = Mulberry32(0xc0ffee)
        fun <T> pick(pool: List<T>): T = pool[kotlin.math.floor(rand.next() * pool.size).toInt()]
        val bankPool: List<String?> = listOf("Bank A", "bank a", "  BANK   A ", "Bank B", "HDFC", "", null, "Bank|X%", "sbi")
        val maskPool: List<String?> = listOf("1234", "5678", "xx1234", "", null, "001234", "12", "abcd", "9999", " 5678 ")
        val tsPool = listOf(0L, 1000L, 2000L, 2000L, 3000L, 1000L, 4000L, -500L, 1500L)
        val balancePool: List<Long?> = listOf(null, 0L, 10000L, 50000L, -700L, 77700L, 2500L)
        val amountPool: List<Long?> = listOf(0L, 1000L, 2500L, 500L, -500L, 3000L, null, 100000000L)
        val categoryPool: List<String?> = listOf("Food", "Transfer", "Other", null, "transfer", "Salary")
        val payPool: List<String?> = listOf("CARD", "TRANSFER", "UPI", null, "transfer")
        val boolPool: List<Boolean?> = listOf(true, false, null)
        val deletedPool: List<Boolean?> = listOf(false, false, false, true, null)
        val nowPool = listOf(0L, 1000L, 2500L, 3000L, 4000L, -1000L)
        for (ledger in 0 until 200) {
            val n = kotlin.math.floor(rand.next() * 41).toInt()
            val txs = List(n) {
                BalanceTxLike(
                    amountPaise = pick(amountPool), isIncome = pick(boolPool), category = pick(categoryPool),
                    paymentMethod = pick(payPool), bankName = pick(bankPool), accountMask = pick(maskPool),
                    timestampMs = pick(tsPool), balancePaise = pick(balancePool), isDeleted = pick(deletedPool),
                )
            }
            assertEquivalent(txs, pick(nowPool), "seeded ledger $ledger")
        }
    }

    @Test(expected = ArithmeticException::class)
    fun deriveBalanceAsOfPositiveOverflowThrows() {
        val txs = listOf(
            t(timestampMs = 1000L, balancePaise = Long.MAX_VALUE, amountPaise = 0L),
            t(timestampMs = 2000L, amountPaise = 1L, isIncome = true),
        )
        AccountBalance.deriveBalanceAsOf(txs, "bank a|1234", 2000L)
    }

    @Test(expected = ArithmeticException::class)
    fun deriveBalanceAsOfNegativeUnderflowThrows() {
        val txs = listOf(
            t(timestampMs = 1000L, balancePaise = Long.MIN_VALUE, amountPaise = 0L),
            t(timestampMs = 2000L, amountPaise = 1L, isIncome = false),
        )
        AccountBalance.deriveBalanceAsOf(txs, "bank a|1234", 2000L)
    }

    @Test(expected = ArithmeticException::class)
    fun derivedBalancesByAccountPositiveOverflowThrows() {
        val txs = listOf(
            t(timestampMs = 1000L, balancePaise = Long.MAX_VALUE, amountPaise = 0L),
            t(timestampMs = 2000L, amountPaise = 1L, isIncome = true),
        )
        AccountBalance.derivedBalancesByAccount(txs, 2000L)
    }

    @Test(expected = ArithmeticException::class)
    fun derivedBalancesByAccountNegativeUnderflowThrows() {
        val txs = listOf(
            t(timestampMs = 1000L, balancePaise = Long.MIN_VALUE, amountPaise = 0L),
            t(timestampMs = 2000L, amountPaise = 1L, isIncome = false),
        )
        AccountBalance.derivedBalancesByAccount(txs, 2000L)
    }
}

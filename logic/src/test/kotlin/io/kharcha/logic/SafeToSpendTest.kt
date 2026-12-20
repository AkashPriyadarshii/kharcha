package io.kharcha.logic

import java.util.Calendar
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull

class SafeToSpendTest {
    private val maxSafe = 9_007_199_254_740_991L
    private val minSafe = -9_007_199_254_740_991L

    private fun localMs(y: Int, m0: Int, d: Int, h: Int = 12): Long =
        Calendar.getInstance().apply {
            clear()
            set(y, m0, d, h, 0, 0)
        }.timeInMillis

    @Test
    fun `plain case derived minus bills`() {
        assertEquals(
            SafeToSpendLite(7000L, SafeToSpendCap.BILLS, false),
            computeSafeToSpendLite(SafeToSpendLiteInput(10000L, 3000L, null)),
        )
        assertEquals(
            SafeToSpendLite(10000L, SafeToSpendCap.BALANCE, false),
            computeSafeToSpendLite(SafeToSpendLiteInput(10000L, 0L, null)),
        )
    }

    @Test
    fun `limit binds when strictly below base and does not bind when equal or above`() {
        assertEquals(
            SafeToSpendLite(4000L, SafeToSpendCap.LIMIT, false),
            computeSafeToSpendLite(SafeToSpendLiteInput(10000L, 0L, 4000L)),
        )
        assertEquals(
            SafeToSpendLite(5000L, SafeToSpendCap.LIMIT, false),
            computeSafeToSpendLite(SafeToSpendLiteInput(10000L, 3000L, 5000L)),
        )
        assertEquals(
            SafeToSpendLite(6999L, SafeToSpendCap.LIMIT, false),
            computeSafeToSpendLite(SafeToSpendLiteInput(10000L, 3000L, 6999L)),
        )
        assertEquals(
            SafeToSpendLite(7000L, SafeToSpendCap.BILLS, false),
            computeSafeToSpendLite(SafeToSpendLiteInput(10000L, 3000L, 7000L)),
        )
        assertEquals(
            SafeToSpendLite(10000L, SafeToSpendCap.BALANCE, false),
            computeSafeToSpendLite(SafeToSpendLiteInput(10000L, 0L, 10000L)),
        )
        assertEquals(
            SafeToSpendLite(7000L, SafeToSpendCap.BILLS, false),
            computeSafeToSpendLite(SafeToSpendLiteInput(10000L, 3000L, 7001L)),
        )
    }

    @Test
    fun `bills driving base negative clamp to 0 capped by bills`() {
        assertEquals(SafeToSpendLite(0L, SafeToSpendCap.BILLS, false), computeSafeToSpendLite(SafeToSpendLiteInput(1000L, 1500L, null)))
        assertEquals(SafeToSpendLite(0L, SafeToSpendCap.BILLS, false), computeSafeToSpendLite(SafeToSpendLiteInput(1000L, 1001L, null)))
        assertEquals(SafeToSpendLite(0L, SafeToSpendCap.BILLS, false), computeSafeToSpendLite(SafeToSpendLiteInput(1000L, 1000L, null)))
        assertEquals(SafeToSpendLite(1L, SafeToSpendCap.BILLS, false), computeSafeToSpendLite(SafeToSpendLiteInput(1000L, 999L, null)))
    }

    @Test
    fun `negative derived total means overdrawn wallets 0 capped by balance`() {
        assertEquals(SafeToSpendLite(0L, SafeToSpendCap.BALANCE, false), computeSafeToSpendLite(SafeToSpendLiteInput(-500L, 0L, null)))
        assertEquals(SafeToSpendLite(0L, SafeToSpendCap.BALANCE, false), computeSafeToSpendLite(SafeToSpendLiteInput(-500L, 100L, null)))
        assertEquals(SafeToSpendLite(0L, SafeToSpendCap.BALANCE, false), computeSafeToSpendLite(SafeToSpendLiteInput(-1L, 0L, 999999L)))
    }

    @Test
    fun `missing derived total yields null`() {
        assertNull(computeSafeToSpendLite(SafeToSpendLiteInput(null, 0L, null)))
        assertNull(computeSafeToSpendLite(null))
    }

    @Test
    fun `unknown or negative billsDue treated as 0 with partial true`() {
        assertEquals(SafeToSpendLite(5000L, SafeToSpendCap.BALANCE, true), computeSafeToSpendLite(SafeToSpendLiteInput(5000L, null, null)))
        assertEquals(SafeToSpendLite(2000L, SafeToSpendCap.LIMIT, true), computeSafeToSpendLite(SafeToSpendLiteInput(5000L, null, 2000L)))
        assertEquals(SafeToSpendLite(5000L, SafeToSpendCap.BALANCE, true), computeSafeToSpendLite(SafeToSpendLiteInput(5000L, -100L, null)))
        assertEquals(SafeToSpendLite(5000L, SafeToSpendCap.BALANCE, true), computeSafeToSpendLite(SafeToSpendLiteInput(5000L, -1L, null)))
    }

    @Test
    fun `negative and zero limit remaining`() {
        assertEquals(SafeToSpendLite(0L, SafeToSpendCap.LIMIT, false), computeSafeToSpendLite(SafeToSpendLiteInput(10000L, 0L, -1L)))
        assertEquals(SafeToSpendLite(0L, SafeToSpendCap.LIMIT, false), computeSafeToSpendLite(SafeToSpendLiteInput(10000L, 3000L, -500L)))
        assertEquals(SafeToSpendLite(0L, SafeToSpendCap.LIMIT, false), computeSafeToSpendLite(SafeToSpendLiteInput(10000L, 3000L, 0L)))
        assertEquals(SafeToSpendLite(0L, SafeToSpendCap.BILLS, false), computeSafeToSpendLite(SafeToSpendLiteInput(3000L, 3000L, 0L)))
    }

    @Test
    fun `MAX and MIN safe integer boundaries and overflow`() {
        assertEquals(SafeToSpendLite(maxSafe - 1L, SafeToSpendCap.BILLS, false), computeSafeToSpendLite(SafeToSpendLiteInput(maxSafe, 1L, null)))
        assertEquals(SafeToSpendLite(0L, SafeToSpendCap.BILLS, false), computeSafeToSpendLite(SafeToSpendLiteInput(maxSafe, maxSafe, null)))
        assertEquals(SafeToSpendLite(maxSafe - 1L, SafeToSpendCap.LIMIT, false), computeSafeToSpendLite(SafeToSpendLiteInput(maxSafe, 0L, maxSafe - 1L)))
        assertEquals(SafeToSpendLite(0L, SafeToSpendCap.BALANCE, false), computeSafeToSpendLite(SafeToSpendLiteInput(minSafe, 0L, null)))
        assertNull(computeSafeToSpendLite(SafeToSpendLiteInput(minSafe, 1L, null)))
        assertNull(computeSafeToSpendLite(SafeToSpendLiteInput(minSafe, maxSafe, null)))
    }

    @Test
    fun `unsafe integers beyond MAX_SAFE_INTEGER rejected per field`() {
        val unsafe = maxSafe + 1L
        assertNull(computeSafeToSpendLite(SafeToSpendLiteInput(unsafe, 0L, null)))
        assertEquals(SafeToSpendLite(5000L, SafeToSpendCap.BALANCE, true), computeSafeToSpendLite(SafeToSpendLiteInput(5000L, unsafe, null)))
        assertEquals(SafeToSpendLite(5000L, SafeToSpendCap.BALANCE, false), computeSafeToSpendLite(SafeToSpendLiteInput(5000L, 0L, unsafe)))
    }

    @Test
    fun `tie breaks balance beats limit and limit beats bills`() {
        assertEquals(SafeToSpendLite(0L, SafeToSpendCap.BALANCE, false), computeSafeToSpendLite(SafeToSpendLiteInput(-500L, 0L, -100L)))
        assertEquals(SafeToSpendLite(0L, SafeToSpendCap.LIMIT, false), computeSafeToSpendLite(SafeToSpendLiteInput(1000L, 1500L, -100L)))
        assertEquals(SafeToSpendLite(0L, SafeToSpendCap.BALANCE, true), computeSafeToSpendLite(SafeToSpendLiteInput(-500L, null, null)))
    }

    @Test
    fun `breakdown lines accounts in order bills sorted by dueMs then cap then total`() {
        val jan5 = localMs(2026, 0, 5, 12)
        val jan10 = localMs(2026, 0, 10, 12)
        val bd = computeSafeToSpendBreakdown(
            SafeToSpendBreakdownInput(
                derivedTotalPaise = 11000L,
                billsDuePaise = 6000L,
                monthlyLimitRemainingPaise = 4000L,
                accountLines = listOf(
                    SafeToSpendAccountLineInput("Bank A ••1234", 8000L, true),
                    SafeToSpendAccountLineInput("Card B ••9999", -3000L, false, "Card account — not spendable balance"),
                    SafeToSpendAccountLineInput("Wallet C", 6000L, true),
                    SafeToSpendAccountLineInput("Bank D", null, false, "No balance reported"),
                ),
                billLines = listOf(
                    SafeToSpendBillLineInput("Rent", 4000L, jan10),
                    SafeToSpendBillLineInput("Power", 2000L, jan5),
                ),
            ),
        )
        assertNotNull(bd)
        val nonNullBd = bd!!
        assertEquals(
            listOf(
                SafeToSpendLineKind.ACCOUNT,
                SafeToSpendLineKind.ACCOUNT,
                SafeToSpendLineKind.ACCOUNT,
                SafeToSpendLineKind.ACCOUNT,
                SafeToSpendLineKind.BILL,
                SafeToSpendLineKind.BILL,
                SafeToSpendLineKind.CAP,
                SafeToSpendLineKind.TOTAL,
            ),
            nonNullBd.lines.map { it.kind },
        )
        assertEquals(SafeToSpendBreakdownLine(SafeToSpendLineKind.BILL, "Power", 2000L, "5 Jan"), nonNullBd.lines[4])
        assertEquals(SafeToSpendBreakdownLine(SafeToSpendLineKind.BILL, "Rent", 4000L, "10 Jan"), nonNullBd.lines[5])
        assertEquals(SafeToSpendBreakdownLine(SafeToSpendLineKind.CAP, "Monthly limit remaining", 4000L, "Limiting"), nonNullBd.lines[6])
        assertEquals(SafeToSpendBreakdownLine(SafeToSpendLineKind.TOTAL, "Safe to spend", 4000L), nonNullBd.lines[7])
    }

    @Test
    fun `breakdown cap line unclamped notes and malformed entries`() {
        val overdrawn = computeSafeToSpendBreakdown(SafeToSpendBreakdownInput(-500L, 100L, 8000L))
        assertNotNull(overdrawn)
        assertEquals(
            SafeToSpendBreakdownLine(SafeToSpendLineKind.CAP, "Monthly limit remaining", 8000L, "Overdrawn before limit"),
            overdrawn!!.lines.find { it.kind == SafeToSpendLineKind.CAP },
        )

        val billsOver = computeSafeToSpendBreakdown(SafeToSpendBreakdownInput(1000L, 1500L, 8000L))
        assertNotNull(billsOver)
        assertEquals(
            SafeToSpendBreakdownLine(SafeToSpendLineKind.CAP, "Monthly limit remaining", 8000L, "Overdrawn before limit"),
            billsOver!!.lines.find { it.kind == SafeToSpendLineKind.CAP },
        )

        val malformed = computeSafeToSpendBreakdown(
            SafeToSpendBreakdownInput(
                derivedTotalPaise = 10000L,
                billsDuePaise = 1000L,
                monthlyLimitRemainingPaise = null,
                accountLines = listOf(null, SafeToSpendAccountLineInput(null, 100L, false)),
                billLines = listOf(
                    SafeToSpendBillLineInput("OutOfRange", 500L, 8_640_000_000_000_001L),
                    SafeToSpendBillLineInput("Rent", 1000L, localMs(2026, 0, 5, 12)),
                ),
            ),
        )
        assertNotNull(malformed)
        assertEquals(listOf("Rent"), malformed!!.lines.filter { it.kind == SafeToSpendLineKind.BILL }.map { it.label })
        assertEquals(SafeToSpendBreakdownLine(SafeToSpendLineKind.ACCOUNT, "Account", 100L, "Not counted"), malformed.lines[0])
    }

    // Excluded JS cases: NaN/Infinity/fractional paise (100.5, 10.5, 99.5) are unrepresentable as Kotlin Long.
}

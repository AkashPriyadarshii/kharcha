package io.kharcha.logic

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull

/**
 * Port of src/utils/safeToSpend.test.mjs (31 JS tests).
 *
 * Representable JS cases are merged into focused native tests (the JS file
 * splits some assertions across separate `test(...)` blocks). Excluded because
 * Kotlin's [Long] types make them unrepresentable: NaN/Infinity for any paise
 * field, fractional paise (100.5, 10.5, 99.5), `undefined` input, and
 * non-object/string detail entries ('junk'). `-0` has no Long equivalent, so
 * positiveZero is an identity here. Invalid limits are still exercised through
 * an out-of-safe-range Long (MAX_SAFE + 1), which [isSafePaise] rejects exactly
 * like JS rejects NaN/Infinity/fractional values.
 */
class SafeToSpendTest {
    private val maxSafe = 9_007_199_254_740_991L
    private val minSafe = -9_007_199_254_740_991L

    private fun localMs(y: Int, m0: Int, d: Int, h: Int = 12): Long =
        LocalDateTime.of(y, m0 + 1, d, h, 0, 0)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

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
    fun `null limit is uncapped and not partial`() {
        assertEquals(
            SafeToSpendLite(123456L, SafeToSpendCap.BALANCE, false),
            computeSafeToSpendLite(SafeToSpendLiteInput(123456L, 0L, null)),
        )
    }

    @Test
    fun `zero derived with zero bills is a real 0 capped by balance`() {
        assertEquals(
            SafeToSpendLite(0L, SafeToSpendCap.BALANCE, false),
            computeSafeToSpendLite(SafeToSpendLiteInput(0L, 0L, null)),
        )
        assertEquals(
            SafeToSpendLite(0L, SafeToSpendCap.BALANCE, true),
            computeSafeToSpendLite(SafeToSpendLiteInput(0L, null, null)),
        )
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
    fun `breakdown oracle fields equal lite oracle across fixtures, and null stays null`() {
        val fixtures = listOf(
            SafeToSpendBreakdownInput(10000L, 3000L, null),
            SafeToSpendBreakdownInput(10000L, 3000L, 5000L),
            SafeToSpendBreakdownInput(10000L, 3000L, 7000L),
            SafeToSpendBreakdownInput(1000L, 1500L, null),
            SafeToSpendBreakdownInput(-500L, 100L, -100L),
            SafeToSpendBreakdownInput(10000L, 3000L, -1L),
            SafeToSpendBreakdownInput(0L, 0L, 0L),
            SafeToSpendBreakdownInput(5000L, null, 2000L),
            SafeToSpendBreakdownInput(5000L, -100L, null),
            SafeToSpendBreakdownInput(maxSafe, 1L, null),
        )
        for (input in fixtures) {
            val lite = computeSafeToSpendLite(
                SafeToSpendLiteInput(
                    input.derivedTotalPaise,
                    input.billsDuePaise,
                    input.monthlyLimitRemainingPaise,
                ),
            )
            val breakdown = computeSafeToSpendBreakdown(input)
            assertNotNull(lite)
            assertNotNull(breakdown)
            assertEquals(lite!!.amountPaise, breakdown!!.amountPaise)
            assertEquals(lite.cappedBy, breakdown.cappedBy)
            assertEquals(lite.partial, breakdown.partial)
            val total = breakdown.lines.last()
            assertEquals(SafeToSpendBreakdownLine(SafeToSpendLineKind.TOTAL, "Safe to spend", lite.amountPaise), total)
        }
        for (input in listOf(
            SafeToSpendBreakdownInput(null, 0L, null),
            SafeToSpendBreakdownInput(minSafe, 1L, null),
            null,
        )) {
            val liteInput = input?.let {
                SafeToSpendLiteInput(it.derivedTotalPaise, it.billsDuePaise, it.monthlyLimitRemainingPaise)
            }
            assertNull(computeSafeToSpendLite(liteInput))
            assertNull(computeSafeToSpendBreakdown(input))
        }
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
        assertEquals(SafeToSpendBreakdownLine(SafeToSpendLineKind.ACCOUNT, "Bank A ••1234", 8000L), nonNullBd.lines[0])
        assertEquals(SafeToSpendBreakdownLine(SafeToSpendLineKind.ACCOUNT, "Card B ••9999", -3000L, "Card account — not spendable balance"), nonNullBd.lines[1])
        assertEquals(SafeToSpendBreakdownLine(SafeToSpendLineKind.ACCOUNT, "Wallet C", 6000L), nonNullBd.lines[2])
        assertEquals(SafeToSpendBreakdownLine(SafeToSpendLineKind.ACCOUNT, "Bank D", null, "No balance reported"), nonNullBd.lines[3])
        assertEquals(SafeToSpendBreakdownLine(SafeToSpendLineKind.BILL, "Power", 2000L, "5 Jan"), nonNullBd.lines[4])
        assertEquals(SafeToSpendBreakdownLine(SafeToSpendLineKind.BILL, "Rent", 4000L, "10 Jan"), nonNullBd.lines[5])
        assertEquals(SafeToSpendBreakdownLine(SafeToSpendLineKind.CAP, "Monthly limit remaining", 4000L, "Limiting"), nonNullBd.lines[6])
        assertEquals(SafeToSpendBreakdownLine(SafeToSpendLineKind.TOTAL, "Safe to spend", 4000L), nonNullBd.lines[7])
    }

    @Test
    fun `breakdown cap line amount is actual remaining unclamped not binding equal negative absent`() {
        fun capOf(input: SafeToSpendBreakdownInput) =
            computeSafeToSpendBreakdown(input)?.lines?.find { it.kind == SafeToSpendLineKind.CAP }

        assertEquals(
            SafeToSpendBreakdownLine(SafeToSpendLineKind.CAP, "Monthly limit remaining", 9000L, "Not limiting"),
            capOf(SafeToSpendBreakdownInput(10000L, 3000L, 9000L)),
        )
        assertEquals(
            SafeToSpendBreakdownLine(SafeToSpendLineKind.CAP, "Monthly limit remaining", 7000L, "Not limiting"),
            capOf(SafeToSpendBreakdownInput(10000L, 3000L, 7000L)),
        )
        assertEquals(
            SafeToSpendBreakdownLine(SafeToSpendLineKind.CAP, "Monthly limit remaining", -250L, "Limiting"),
            capOf(SafeToSpendBreakdownInput(10000L, 0L, -250L)),
        )
        assertNull(capOf(SafeToSpendBreakdownInput(10000L, 0L, null)))
    }

    @Test
    fun `breakdown is backward compatible lite-only input yields just the total line`() {
        val breakdown = computeSafeToSpendBreakdown(SafeToSpendBreakdownInput(10000L, 3000L, null))
        assertNotNull(breakdown)
        assertEquals(listOf(SafeToSpendBreakdownLine(SafeToSpendLineKind.TOTAL, "Safe to spend", 7000L)), breakdown!!.lines)
        assertEquals(7000L, breakdown.amountPaise)
        assertEquals(SafeToSpendCap.BILLS, breakdown.cappedBy)
        assertEquals(false, breakdown.partial)
    }

    @Test
    fun `breakdown cap line unclamped notes and malformed entries`() {
        val overdrawn = computeSafeToSpendBreakdown(SafeToSpendBreakdownInput(-500L, 100L, 8000L))
        assertNotNull(overdrawn)
        assertEquals(SafeToSpendCap.BALANCE, overdrawn!!.cappedBy)
        assertEquals(0L, overdrawn.amountPaise)
        assertEquals(
            SafeToSpendBreakdownLine(SafeToSpendLineKind.CAP, "Monthly limit remaining", 8000L, "Overdrawn before limit"),
            overdrawn.lines.find { it.kind == SafeToSpendLineKind.CAP },
        )

        val overdrawnNegLimit = computeSafeToSpendBreakdown(SafeToSpendBreakdownInput(-500L, 0L, -100L))
        assertNotNull(overdrawnNegLimit)
        assertEquals(
            SafeToSpendBreakdownLine(SafeToSpendLineKind.CAP, "Monthly limit remaining", -100L, "Overdrawn before limit"),
            overdrawnNegLimit!!.lines.find { it.kind == SafeToSpendLineKind.CAP },
        )

        val billsOver = computeSafeToSpendBreakdown(SafeToSpendBreakdownInput(1000L, 1500L, 8000L))
        assertNotNull(billsOver)
        assertEquals(SafeToSpendCap.BILLS, billsOver!!.cappedBy)
        assertEquals(0L, billsOver.amountPaise)
        assertEquals(
            SafeToSpendBreakdownLine(SafeToSpendLineKind.CAP, "Monthly limit remaining", 8000L, "Overdrawn before limit"),
            billsOver.lines.find { it.kind == SafeToSpendLineKind.CAP },
        )

        val billsOverNegLimit = computeSafeToSpendBreakdown(SafeToSpendBreakdownInput(1000L, 1500L, -100L))
        assertNotNull(billsOverNegLimit)
        assertEquals(
            SafeToSpendBreakdownLine(SafeToSpendLineKind.CAP, "Monthly limit remaining", -100L, "Limiting"),
            billsOverNegLimit!!.lines.find { it.kind == SafeToSpendLineKind.CAP },
        )

        val malformed = computeSafeToSpendBreakdown(
            SafeToSpendBreakdownInput(
                derivedTotalPaise = 5000L,
                billsDuePaise = 1000L,
                monthlyLimitRemainingPaise = null,
                accountLines = listOf(
                    null,
                    SafeToSpendAccountLineInput("Bank A", 5000L, true),
                    SafeToSpendAccountLineInput(null, 100L, false),
                ),
                billLines = listOf(
                    SafeToSpendBillLineInput("OutOfRange", 500L, 8_640_000_000_000_001L),
                    SafeToSpendBillLineInput("Rent", 1000L, localMs(2026, 0, 5, 12)),
                ),
            ),
        )
        assertNotNull(malformed)
        assertEquals(listOf("Rent"), malformed!!.lines.filter { it.kind == SafeToSpendLineKind.BILL }.map { it.label })
        assertEquals(SafeToSpendBreakdownLine(SafeToSpendLineKind.ACCOUNT, "Bank A", 5000L), malformed.lines[0])
        assertEquals(SafeToSpendBreakdownLine(SafeToSpendLineKind.ACCOUNT, "Account", 100L, "Not counted"), malformed.lines[1])
    }

    @Test
    fun `JS-trim whitespace labels fall back and blank exclude reasons become Not counted`() {
        val bd = computeSafeToSpendBreakdown(
            SafeToSpendBreakdownInput(
                derivedTotalPaise = 5000L,
                billsDuePaise = 1000L,
                monthlyLimitRemainingPaise = null,
                accountLines = listOf(
                    SafeToSpendAccountLineInput("\u00A0", 100L, false, "\u00A0"),
                    SafeToSpendAccountLineInput("\uFEFF", 200L, true),
                ),
                billLines = listOf(
                    SafeToSpendBillLineInput("\u00A0", 500L, localMs(2026, 0, 5, 12)),
                ),
            ),
        )
        assertNotNull(bd)
        assertEquals(
            SafeToSpendBreakdownLine(SafeToSpendLineKind.ACCOUNT, "Account", 100L, "Not counted"),
            bd!!.lines[0],
        )
        assertEquals(SafeToSpendBreakdownLine(SafeToSpendLineKind.ACCOUNT, "Account", 200L), bd.lines[1])
        assertEquals(SafeToSpendBreakdownLine(SafeToSpendLineKind.BILL, "Bill", 500L, "5 Jan"), bd.lines[2])
    }

    @Test
    fun `short date note uses CLDR month names and proleptic Gregorian for extreme valid dueMs`() {
        fun billNote(dueMs: Long): String? =
            computeSafeToSpendBreakdown(
                SafeToSpendBreakdownInput(
                    derivedTotalPaise = 10000L,
                    billsDuePaise = 0L,
                    monthlyLimitRemainingPaise = null,
                    billLines = listOf(SafeToSpendBillLineInput("B", 100L, dueMs)),
                ),
            )?.lines?.firstOrNull { it.kind == SafeToSpendLineKind.BILL }?.note

        assertEquals("5 Sept", billNote(localMs(2026, 8, 5, 12)))
        assertEquals("20 Apr", billNote(-8_640_000_000_000_000L))
        assertEquals("13 Sept", billNote(8_640_000_000_000_000L))
        assertNull(billNote(8_640_000_000_000_001L))
    }

    @Test
    fun `pure oracle repeated calls agree`() {
        val input = SafeToSpendLiteInput(10000L, 3000L, 5000L)
        val first = computeSafeToSpendLite(input)
        assertEquals(SafeToSpendLite(5000L, SafeToSpendCap.LIMIT, false), first)
        assertEquals(first, computeSafeToSpendLite(input))
    }

    @Test
    fun `breakdown repeated calls agree and detail lists are not consumed`() {
        val accountLines = listOf(SafeToSpendAccountLineInput("Bank A", 11000L, true))
        val billLines = listOf(
            SafeToSpendBillLineInput("Rent", 4000L, localMs(2026, 0, 10, 12)),
            SafeToSpendBillLineInput("Power", 2000L, localMs(2026, 0, 5, 12)),
        )
        val input = SafeToSpendBreakdownInput(11000L, 6000L, null, accountLines, billLines)
        val first = computeSafeToSpendBreakdown(input)
        assertNotNull(first)
        assertEquals("Power", first!!.lines[1].label)
        assertEquals(2, billLines.size)
        assertEquals(1, accountLines.size)
        assertEquals(first, computeSafeToSpendBreakdown(input))
    }

    @Test
    fun `breakdown cap line is absent for an out-of-safe-range limit`() {
        val bd = computeSafeToSpendBreakdown(SafeToSpendBreakdownInput(10000L, 1000L, maxSafe + 1L))
        assertNotNull(bd)
        assertNull(bd!!.lines.find { it.kind == SafeToSpendLineKind.CAP })
    }

    // Excluded JS cases: NaN/Infinity/fractional paise (100.5, 10.5, 99.5) are unrepresentable as Kotlin Long.
}

package io.kharcha.nativeapp.ui

import io.kharcha.engine.StoredCardBill
import io.kharcha.engine.StoredTransaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class AccountScreenStateTest {

    private fun tx(
        id: Long,
        amountPaise: Long,
        bankName: String?,
        accountMask: String?,
        timestampMs: Long,
        balancePaise: Long? = null,
        isIncome: Boolean = false,
        isDeleted: Boolean = false,
        category: String = "Food",
        paymentMethod: String? = null,
        merchant: String = "Merchant $id",
    ): StoredTransaction = StoredTransaction(
        id = id,
        amountPaise = amountPaise,
        merchant = merchant,
        category = category,
        isIncome = isIncome,
        upiRef = null,
        balancePaise = balancePaise,
        accountMask = accountMask,
        bankName = bankName,
        needsReview = false,
        paymentMethod = paymentMethod,
        note = null,
        sender = "SBI",
        timestampMs = timestampMs,
        contentHash = "hash-$id",
        isDeleted = isDeleted,
    )

    private fun historyRow(
        id: Long,
        timestampMs: Long,
        amountPaise: Long = 150_000,
        isIncome: Boolean = false,
        isTransfer: Boolean = false,
        category: String = "Food",
        merchant: String = "Cafe",
    ) = AccountHistoryRow(
        id = id,
        merchant = merchant,
        category = category,
        amountPaise = amountPaise,
        isIncome = isIncome,
        isTransfer = isTransfer,
        timestampMs = timestampMs,
    )

    @Test
    fun keyPreviewNormalizesThroughAccountKey() {
        assertEquals("hdfc bank|3456", accountKeyPreview("  HDFC Bank ", "12-3456"))
        assertEquals("|1234", accountKeyPreview("", "1234"))
        assertNull(accountKeyPreview("", ""))
        assertNull(accountKeyPreview("   ", "  "))
    }

    @Test
    fun maskInputKeepsDigitsAndLastFour() {
        assertEquals("4567", maskInput("12ab34567"))
        assertEquals("12", maskInput("12"))
        assertEquals("", maskInput("abcd"))
    }

    @Test
    fun validationReportsEmptyDuplicateAndValid() {
        assertEquals(AccountInputError.EMPTY, validateAccountInput("", "", emptySet()))
        assertEquals(
            AccountInputError.DUPLICATE,
            validateAccountInput("HDFC", "1234", setOf("hdfc|1234")),
        )
        assertNull(validateAccountInput("HDFC", "1234", setOf("icici|1234")))
    }

    @Test
    fun prettifyBankNameTitleCasesEachWord() {
        assertEquals("Hdfc Bank", prettifyBankName("  hdfc   bank "))
        assertEquals("Sbi", prettifyBankName("sbi"))
        assertEquals("", prettifyBankName("   "))
    }

    @Test
    fun labelNeverRendersRawKey() {
        assertEquals("Hdfc", resolveAccountLabel("hdfc|1234"))
        assertEquals("Account", resolveAccountLabel("|1234"))
        assertEquals("Account", resolveAccountLabel("garbage"))
        assertEquals("Account", resolveAccountLabel(null))
    }

    @Test
    fun canonicalKeyResolvesRawEncodedAndLiteralPercentKeys() {
        assertEquals("hdfc|1234", resolveCanonicalAccountKey("hdfc|1234"))
        assertEquals("hdfc|1234", resolveCanonicalAccountKey("hdfc%7C1234"))
        // Bank name that literally contains a pipe: canonical key keeps %7C.
        assertEquals("hdfc%7Ccorp|1234", resolveCanonicalAccountKey("hdfc%7Ccorp|1234"))
        // ...and the same key after the router encoded it once more.
        assertEquals("hdfc%7Ccorp|1234", resolveCanonicalAccountKey("hdfc%257Ccorp%7C1234"))
        assertNull(resolveCanonicalAccountKey("hdfc%zz|1234"))
        assertNull(resolveCanonicalAccountKey(""))
        assertNull(resolveCanonicalAccountKey(null))
    }

    @Test
    fun statementDayParsesUnsetPresetsAndRejectsOutOfRange() {
        assertEquals(StatementDayParse.Ok(null), parseStatementDayInput(""))
        assertEquals(StatementDayParse.Ok(1), parseStatementDayInput(" 1 "))
        assertEquals(StatementDayParse.Ok(28), parseStatementDayInput("28"))
        assertEquals(StatementDayParse.Invalid, parseStatementDayInput("0"))
        assertEquals(StatementDayParse.Invalid, parseStatementDayInput("29"))
        assertEquals(StatementDayParse.Invalid, parseStatementDayInput("abc"))
    }

    @Test
    fun accountListRowsDerivesBalanceAndUnionsCardBills() {
        val rows = accountListRows(
            txs = listOf(
                tx(1, 5_000, "HDFC", "1234", 1_000, balancePaise = 100_000),
                tx(2, 2_000, "HDFC", "1234", 2_000),
            ),
            cardBills = listOf(
                StoredCardBill(
                    id = 1,
                    sender = "ICICI",
                    bankName = "ICICI",
                    accountMask = "5678",
                    totalDuePaise = 40_000,
                    minDuePaise = 2_000,
                    dueMs = 5_000,
                    receivedMs = 5_000,
                ),
            ),
            nowMs = 10_000,
        )
        assertEquals(listOf("hdfc|1234", "icici|5678"), rows.map { it.key })
        assertEquals(98_000L, rows[0].balancePaise)
        assertEquals(2, rows[0].txCount)
        assertEquals("Hdfc", rows[0].label)
        assertEquals("1234", rows[0].mask)
        assertTrue(rows[1].isCard)
        assertNull(rows[1].balancePaise)
        assertEquals("INR", rows[0].currency)
        assertEquals(98_000L, totalBalancePaise(rows))
    }

    @Test
    fun historyFiltersByCanonicalKeyNewestFirst() {
        val txs = listOf(
            tx(1, 1_000, "HDFC", "1234", 1_000),
            tx(2, 2_000, " HDFC ", "12-34", 3_000, isIncome = true),
            tx(3, 3_000, "ICICI", "9999", 4_000),
            tx(4, 4_000, "HDFC", "1234", 5_000, isDeleted = true),
        )
        val history = accountHistory(txs, "hdfc|1234")
        assertEquals(listOf(2L, 1L), history.map { it.id })
        assertTrue(history[0].isIncome)
        assertEquals(emptyList<AccountHistoryRow>(), accountHistory(txs, "garbage"))
    }

    @Test
    fun historyGroupsByDayNewestFirst() {
        val now = LocalDate.of(2026, 12, 20).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        fun at(day: Int): Long =
            LocalDate.of(2026, 12, day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val groups = groupHistoryByDay(
            rows = listOf(historyRow(1, at(1)), historyRow(2, at(20)), historyRow(3, at(19))),
            nowMs = now,
            zone = ZoneOffset.UTC,
        )
        assertEquals(listOf("Today", "Yesterday", "1 Dec 2026"), groups.map { it.dayLabel })
        assertEquals(listOf(2L), groups[0].rows.map { it.id })
    }

    @Test
    fun historyAmountTextMirrorsLedgerSigns() {
        assertEquals("-₹1,500", historyAmountText(historyRow(1, 0)))
        assertEquals("+₹1,500", historyAmountText(historyRow(1, 0, isIncome = true)))
        assertEquals("₹1,500", historyAmountText(historyRow(1, 0, isTransfer = true)))
        assertEquals("•••••", historyAmountText(historyRow(1, 0), stealth = true))
    }

    @Test
    fun transferDetectionUsesCategoryOrPaymentMethod() {
        assertTrue(isTransfer(tx(1, 100, "HDFC", "1234", 1, category = "Transfer")))
        assertTrue(isTransfer(tx(1, 100, "HDFC", "1234", 1, paymentMethod = "TRANSFER")))
        assertTrue(!isTransfer(tx(1, 100, "HDFC", "1234", 1)))
    }

    @Test
    fun matchingCardBillsRequiresMaskAndCompatibleBank() {
        fun bill(id: Long, bank: String?, mask: String?) = StoredCardBill(
            id = id,
            sender = "BANK",
            bankName = bank,
            accountMask = mask,
            totalDuePaise = 1_000,
            minDuePaise = 100,
            dueMs = null,
            receivedMs = id,
        )
        val bills = listOf(
            bill(1, "HDFC Bank", "1234"),
            bill(2, "ICICI", "1234"),
            bill(3, "HDFC", "9999"),
            bill(4, null, "1234"),
            bill(5, "HDFC", null),
        )
        assertEquals(listOf(4L, 1L), matchingCardBills(bills, "hdfc|1234").map { it.id })
        assertEquals(listOf(3L), matchingCardBills(bills, "|9999").map { it.id })
        assertEquals("hdfc", foldBankNameForMatch("hdfc bank limited"))
        assertEquals("hdfc", foldBankNameForMatch("hdfc"))
        assertEquals("icici", foldBankNameForMatch("icici"))
    }
}

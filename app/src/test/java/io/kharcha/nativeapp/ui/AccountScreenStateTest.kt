package io.kharcha.nativeapp.ui

import io.kharcha.engine.StoredCardBill
import io.kharcha.engine.StoredTransaction
import io.kharcha.data.AccountRow
import io.kharcha.data.AccountType
import io.kharcha.logic.AccountKey
import io.kharcha.logic.AccountMergeTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun prettifyBankNameTitleCasesEachWordAndPreservesAcronyms() {
        assertEquals("HDFC Bank", prettifyBankName("  hdfc   bank "))
        assertEquals("SBI", prettifyBankName("sbi"))
        assertEquals("ICICI", prettifyBankName("icici"))
        assertEquals("UPI", prettifyBankName("upi"))
        assertEquals("Axis Bank", prettifyBankName("axis bank"))
        assertEquals("", prettifyBankName("   "))
    }

    @Test
    fun labelNeverRendersRawKey() {
        assertEquals("HDFC", resolveAccountLabel("hdfc|1234"))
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
        assertEquals("HDFC", rows[0].label)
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

    // ---- Stored account slice ----

    private fun accountRow(
        key: String,
        type: AccountType = AccountType.UNKNOWN,
        inferred: Boolean = false,
        creditLimitPaise: Long? = null,
        statementDay: Long? = null,
        active: Boolean = true,
        createdAtMs: Long = 0L,
    ): AccountRow {
        val parsed = AccountKey.parseAccountKey(key)!!
        return AccountRow(
            key = key,
            bankName = parsed.bank,
            accountMask = parsed.mask,
            type = type,
            inferred = inferred,
            creditLimitPaise = creditLimitPaise,
            statementDay = statementDay,
            createdAtMs = createdAtMs,
            active = active,
        )
    }

    @Test
    fun wireRowsRoundTripAndCorruptionFallsBack() {
        val original = accountRow(
            "hdfc|1234",
            type = AccountType.CARD,
            creditLimitPaise = 500_000L,
            statementDay = 15L,
            active = false,
            createdAtMs = 42L,
        )
        assertEquals(listOf(original), accountsFromWire(listOf(accountToWire(original))))

        val corrupt = accountsFromWire(
            listOf(
                mapOf("key" to "not-a-key"),
                mapOf(
                    "key" to "hdfc|1234",
                    "type" to "bogus",
                    "creditLimitPaise" to -1L,
                    "statementDay" to 99L,
                    "active" to "yes",
                ),
                mapOf("key" to "hdfc|1234"),
                "garbage",
                null,
            ),
        )
        assertEquals(1, corrupt.size)
        assertEquals("hdfc|1234", corrupt[0].key)
        assertEquals(AccountType.UNKNOWN, corrupt[0].type)
        assertNull(corrupt[0].creditLimitPaise)
        assertNull(corrupt[0].statementDay)
        assertTrue(corrupt[0].active)
    }

    @Test
    fun upsertCreatesEditsAndFlipsInferredOnlyForManualContent() {
        val created = upsertAccountRow(
            emptyList(),
            AccountUpsert(key = "HDFC|", type = AccountType.BANK),
            nowMs = 1_000L,
        )
        assertEquals(1, created.size)
        assertEquals("hdfc|", created[0].key)
        assertEquals(1_000L, created[0].createdAtMs)

        val dayOnly = upsertAccountRow(
            created,
            AccountUpsert(key = "hdfc|", statementDay = 10L, setStatementDay = true),
            nowMs = 2_000L,
        )
        assertEquals(AccountType.BANK, dayOnly[0].type)
        assertEquals(10L, dayOnly[0].statementDay)
        assertEquals(1_000L, dayOnly[0].createdAtMs)

        val typed = upsertAccountRow(
            dayOnly,
            AccountUpsert(key = "hdfc|", type = AccountType.CARD),
            nowMs = 3_000L,
        )
        assertEquals(AccountType.CARD, typed[0].type)
        assertFalse(typed[0].inferred)

        val inferredRow = accountRow("icici|9999", inferred = true)
        assertFalse(
            upsertAccountRow(listOf(inferredRow), AccountUpsert("icici|9999", type = AccountType.WALLET))[0].inferred,
        )
        assertTrue(
            upsertAccountRow(
                listOf(inferredRow),
                AccountUpsert("icici|9999", statementDay = 5L, setStatementDay = true),
            )[0].inferred,
        )
        // Invalid key never creates a row.
        assertEquals(emptyList<AccountRow>(), upsertAccountRow(emptyList(), AccountUpsert("garbage")))
    }

    @Test
    fun upsertCapsNewRowsAtOneHundred() {
        var rows = emptyList<AccountRow>()
        repeat(105) { i ->
            rows = upsertAccountRow(rows, AccountUpsert("bank$i|1234", type = AccountType.BANK))
        }
        assertEquals(100, rows.size)
        // Editing an existing row still works at the cap.
        assertEquals(
            100,
            upsertAccountRow(rows, AccountUpsert("bank0|1234", active = false)).size,
        )
        assertFalse(upsertAccountRow(rows, AccountUpsert("bank0|1234", active = false)).first().active)
    }

    @Test
    fun removeUsesCanonicalKeyAndIgnoresUnparseable() {
        val rows = listOf(accountRow("hdfc|1234"), accountRow("icici|5678"))
        assertEquals(
            listOf("icici|5678"),
            removeAccountRow(rows, " HDFC |1234").map { it.key },
        )
        assertEquals(rows, removeAccountRow(rows, "garbage"))
    }

    @Test
    fun mergeReconcilesTargetMetadataAndIsNoOpForSelf() {
        val source = accountRow("hdfc|1234", type = AccountType.CARD, creditLimitPaise = 100L)
        val target = accountRow("icici|5678", type = AccountType.BANK, inferred = true)

        val existing = mergeAccountRows(
            listOf(source, target),
            "hdfc|1234",
            AccountMergeTarget(bankName = "ICICI", accountMask = "5678"),
            nowMs = 50L,
        )
        assertEquals(1, existing.changedCount)
        assertEquals(listOf("icici|5678"), existing.rows.map { it.key })
        assertEquals(AccountType.BANK, existing.rows[0].type)
        assertFalse(existing.rows[0].inferred)

        val created = mergeAccountRows(
            listOf(source),
            "hdfc|1234",
            AccountMergeTarget(bankName = "icici", accountMask = "5678"),
            nowMs = 77L,
        )
        assertEquals(2, created.changedCount)
        assertEquals(AccountType.UNKNOWN, created.rows.single().type)
        assertEquals(77L, created.rows.single().createdAtMs)

        val self = mergeAccountRows(
            listOf(source),
            "hdfc|1234",
            AccountMergeTarget(bankName = "HDFC", accountMask = "1234"),
        )
        assertEquals(0, self.changedCount)
        assertEquals(listOf(source), self.rows)
    }

    @Test
    fun storedRowsWinAndDerivedOnlyRowsPreviewAsInferredUnknown() {
        val stored = listOf(
            accountRow("hdfc|1234", type = AccountType.CARD, inferred = true, active = false),
            accountRow("axis|0001", type = AccountType.WALLET),
        )
        val derived = listOf(
            AccountListRow("hdfc|1234", "Hdfc", "1234", 500L, 2, 10L, false),
            AccountListRow("sbi|9999", "Sbi", "9999", 100L, 1, 5L, false),
        )
        val merged = mergeStoredAccountRows(stored, derived)

        assertEquals(listOf("axis|0001", "sbi|9999", "hdfc|1234"), merged.map { it.key })
        val hdfc = merged.first { it.key == "hdfc|1234" }
        assertEquals(AccountType.CARD, hdfc.type)
        assertEquals(500L, hdfc.balancePaise)
        assertEquals(2, hdfc.txCount)
        assertFalse(hdfc.active)
        assertTrue(hdfc.stored)

        val sbi = merged.first { it.key == "sbi|9999" }
        assertEquals(AccountType.UNKNOWN, sbi.type)
        assertTrue(sbi.inferred)
        assertFalse(sbi.stored)

        val axis = merged.first { it.key == "axis|0001" }
        assertNull(axis.balancePaise)
        assertEquals(0, axis.txCount)
        assertEquals(600L, totalBalancePaise(merged))

        // An empty slice leaves derived rows exactly as before.
        assertEquals(
            derived.map { it.key }.sorted(),
            mergeStoredAccountRows(emptyList(), derived).map { it.key }.sorted(),
        )
    }

    @Test
    fun accountListRowsJoinsStoredMetadata() {
        val rows = accountListRows(
            txs = listOf(tx(1, 5_000, "HDFC", "1234", 1_000, balancePaise = 100_000)),
            nowMs = 10_000,
            storedAccounts = listOf(accountRow("hdfc|1234", type = AccountType.WALLET)),
        )
        assertEquals(1, rows.size)
        assertEquals(AccountType.WALLET, rows[0].type)
        assertEquals(100_000L, rows[0].balancePaise)
        assertTrue(rows[0].stored)
    }

    @Test
    fun badgeLabelsDescribeTypeAndFallback() {
        assertEquals("Bank", typeBadgeLabel(AccountType.BANK))
        assertEquals("Card", typeBadgeLabel(AccountType.CARD))
        assertEquals("Loan", typeBadgeLabel(AccountType.LOAN))
        assertEquals("Wallet", typeBadgeLabel(AccountType.WALLET))
        assertEquals("Add type", typeBadgeLabel(AccountType.UNKNOWN))
        assertEquals("Add type", typeBadgeLabel(null))

        val derivedBank = AccountListRow("hdfc|1234", "Hdfc", "1234", null, 0, 0L, false)
        val derivedCard = derivedBank.copy(isCard = true)
        val storedWallet = derivedBank.copy(stored = true, type = AccountType.WALLET)
        assertEquals("Bank", accountBadgeLabel(derivedBank))
        assertEquals("Card", accountBadgeLabel(derivedCard))
        assertEquals("Wallet", accountBadgeLabel(storedWallet))
    }

    @Test
    fun displayPrefersStoredRowThenParsedKeyThenFallback() {
        assertEquals(
            AccountDisplay("HDFC", "1234", true),
            resolveAccountDisplay("hdfc|1234", accountRow("hdfc|1234")),
        )
        assertEquals(
            AccountDisplay("Card", "1234", false),
            resolveAccountDisplay("|1234", accountRow("|1234", type = AccountType.CARD)),
        )
        assertEquals(AccountDisplay("Account", "", false), resolveAccountDisplay("garbage", null))
        assertEquals(AccountDisplay("Account", "1234", false), resolveAccountDisplay("|1234", null))
    }

    @Test
    fun netWorthUsesStoredTypesAndSkipsInactiveRows() {
        val rows = listOf(
            AccountListRow("a", "A", "", 100_000L, 1, 0L, false, type = AccountType.WALLET, stored = true),
            AccountListRow("b", "B", "", -40_000L, 1, 0L, true, type = AccountType.CARD, stored = true),
            AccountListRow("c", "C", "", 50_000L, 1, 0L, true, type = AccountType.UNKNOWN, stored = true),
            AccountListRow("d", "D", "", 999L, 1, 0L, false, type = AccountType.BANK, stored = true, active = false),
        )
        val summary = netWorthSummariesFor(rows).single()
        assertEquals(100_000L, summary.assetsPaise)
        assertEquals(40_000L, summary.liabilitiesPaise)
        assertEquals(50_000L, summary.unknownPaise)
        assertEquals(60_000L, summary.netPaise)
        assertTrue(summary.partial)
        assertEquals(3, summary.countedRows)

        // Without stored types the card/bank fallback still applies.
        assertEquals(
            listOf("card", "bank"),
            netWorthRowsFor(
                listOf(
                    AccountListRow("x", "X", "", 0L, 0, 0L, true),
                    AccountListRow("y", "Y", "", 0L, 0, 0L, false),
                ),
            ).map { it.type },
        )
    }
}

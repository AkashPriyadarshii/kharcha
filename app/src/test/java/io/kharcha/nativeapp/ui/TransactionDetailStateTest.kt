package io.kharcha.nativeapp.ui

import io.kharcha.data.ExchangeRates
import io.kharcha.data.ReceiptRef
import io.kharcha.engine.StoredTransaction
import io.kharcha.logic.FilteredTotals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

class TransactionDetailStateTest {

    private val kolkata: TimeZone = TimeZone.getTimeZone("Asia/Kolkata")

    private fun tx(
        id: Long = 7L,
        amountPaise: Long = 45_000L,
        merchant: String = "Swiggy",
        category: String = "Food",
        isIncome: Boolean = false,
        bankName: String? = "HDFC",
        accountMask: String? = "1234",
        note: String? = "Team lunch",
        isDeleted: Boolean = false,
        timestampMs: Long = 0L,
    ) = StoredTransaction(
        id = id,
        amountPaise = amountPaise,
        merchant = merchant,
        category = category,
        isIncome = isIncome,
        upiRef = null,
        balancePaise = null,
        accountMask = accountMask,
        bankName = bankName,
        needsReview = false,
        paymentMethod = "UPI",
        note = note,
        sender = "TEST",
        timestampMs = timestampMs,
        contentHash = "hash-$id",
        isDeleted = isDeleted,
    )

    // ---- amount ----

    @Test
    fun detailAmountTextSignsIncomeAndExpense() {
        assertEquals("-₹450", detailAmountText(45_000L, isIncome = false, stealth = false))
        assertEquals("+₹12,000", detailAmountText(1_200_000L, isIncome = true, stealth = false))
        // Zero has no sign to add, on either side.
        assertEquals("₹0", detailAmountText(0L, isIncome = false, stealth = false))
        assertEquals("₹0", detailAmountText(0L, isIncome = true, stealth = false))
    }

    @Test
    fun detailAmountTextHidesEveryFigureInStealth() {
        assertEquals("•••••", detailAmountText(45_000L, isIncome = false, stealth = true))
        assertEquals("•••••", detailAmountText(1_200_000L, isIncome = true, stealth = true))
    }

    // ---- account / date ----

    @Test
    fun detailAccountLabelJoinsBankAndMaskAndFallsBack() {
        assertEquals("HDFC ••1234", detailAccountLabel("HDFC", "1234"))
        assertEquals("HDFC", detailAccountLabel("HDFC", null))
        assertEquals("••1234", detailAccountLabel(null, "1234"))
        assertEquals("No account", detailAccountLabel(null, null))
        assertEquals("No account", detailAccountLabel("  ", "  "))
    }

    @Test
    fun detailDateLabelFormatsInTheGivenZone() {
        val zone = ZoneId.of("Asia/Kolkata")
        val ms = LocalDateTime.of(2026, 1, 2, 3, 4, 5)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        val label = detailDateLabel(ms, kolkata)
        // AM/PM casing comes from the locale's date symbols; the stable parts
        // are the date and the 12-hour clock reading.
        assertTrue(label, label.startsWith("02 Jan 2026"))
        assertTrue(label, label.contains("03:04"))
    }

    // ---- field list ----

    @Test
    fun transactionDetailFieldsKeepsOrderAndUsesPlaceholders() {
        val fields = transactionDetailFields(
            tx(merchant = " ", category = "", note = null, bankName = null, accountMask = null),
            stealth = false,
            timeZone = kolkata,
        )
        assertEquals(
            listOf("Amount", "Merchant", "Category", "Account", "Date", "Note"),
            fields.map { it.label },
        )
        val values = fields.associate { it.label to it.value }
        assertEquals("Unknown merchant", values["Merchant"])
        assertEquals("Uncategorized", values["Category"])
        assertEquals("No account", values["Account"])
        assertEquals("No note", values["Note"])
        assertEquals("-₹450", values["Amount"])
    }

    @Test
    fun transactionDetailFieldsHidesOnlyTheAmountInStealth() {
        val fields = transactionDetailFields(tx(), stealth = true, timeZone = kolkata)
        val values = fields.associate { it.label to it.value }
        assertEquals("•••••", values["Amount"])
        assertEquals("Swiggy", values["Merchant"])
        assertEquals("Team lunch", values["Note"])
    }

    // ---- receipt ----

    @Test
    fun receiptPresenceLabelIsNullWithoutAReceipt() {
        assertNull(receiptPresenceLabel(null))
        assertEquals(
            "Receipt attached · image/png",
            receiptPresenceLabel(ReceiptRef("7.png", "image/png")),
        )
    }

    // ---- actions ----

    @Test
    fun availableDetailActionsFollowsSeamsInStableOrder() {
        assertEquals(
            listOf(
                TransactionDetailAction.EDIT,
                TransactionDetailAction.DUPLICATE,
                TransactionDetailAction.DELETE,
            ),
            availableDetailActions(canEdit = true, canDuplicate = true, canDelete = true),
        )
        assertEquals(
            listOf(TransactionDetailAction.EDIT, TransactionDetailAction.DELETE),
            availableDetailActions(canEdit = true, canDuplicate = false, canDelete = true),
        )
        assertEquals(
            emptyList<TransactionDetailAction>(),
            availableDetailActions(canEdit = false, canDuplicate = false, canDelete = false),
        )
    }

    // ---- duplicate guard ----

    @Test
    fun canDuplicateTransactionRejectsDeletedAndUnsafeAmounts() {
        assertTrue(canDuplicateTransaction(tx()))
        assertFalse(canDuplicateTransaction(tx(isDeleted = true)))
        assertFalse(canDuplicateTransaction(tx(amountPaise = 0L)))
        assertFalse(canDuplicateTransaction(tx(amountPaise = -100L)))
    }

    @Test
    fun duplicateRowClearsTheIdAndKeepsTheRest() {
        val original = tx(id = 42L, note = "keep me")
        val copy = duplicateRow(original)
        assertEquals(0L, copy.id)
        assertFalse(copy.isDeleted)
        assertEquals(original.copy(id = 0L), copy)
    }

    // ---- totals conversion passthrough ----

    private val totals = FilteredTotals(spentPaise = 10_000L, incomePaise = 25_000L, count = 3)

    @Test
    fun convertedTotalsLabelMatchesThePlainLabelWithDefaultRates() {
        assertEquals(
            ledgerTotalsLabel(totals, stealth = false),
            convertedTotalsLabel(totals, ExchangeRates(), stealth = false),
        )
    }

    @Test
    fun convertedTotalsLabelConvertsTheAggregateIntoTheBase() {
        // Base USD: 1 INR = 0.012 USD. Aggregates convert once, net derives from
        // the converted figures: ₹100 spent -> $1.20, ₹250 income -> $3.00.
        val rates = ExchangeRates(base = "USD", rates = mapOf("INR" to 12_000L))
        assertEquals(
            "Spent USD 1.20 · Income +USD 3 · Net +USD 1.80",
            convertedTotalsLabel(totals, rates, stealth = false),
        )
    }

    @Test
    fun convertedTotalsLabelHidesFiguresInStealth() {
        assertEquals(
            "Spent •••• · Income +•••• · Net ••••",
            convertedTotalsLabel(totals, ExchangeRates(), stealth = true),
        )
    }
}

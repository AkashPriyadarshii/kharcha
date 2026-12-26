package io.kharcha.nativeapp.ui

import io.kharcha.engine.StoredTransaction
import io.kharcha.logic.CategoryEntry
import io.kharcha.logic.CategoryRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LedgerEditStateTest {

    private fun tx(
        merchant: String = "Swiggy",
        category: String = "Food",
        note: String? = null,
        isIncome: Boolean = false,
        amountPaise: Long = 45_000L,
    ) = StoredTransaction(
        id = 1L,
        amountPaise = amountPaise,
        merchant = merchant,
        category = category,
        isIncome = isIncome,
        upiRef = null,
        balancePaise = null,
        accountMask = null,
        bankName = null,
        needsReview = false,
        paymentMethod = "UPI",
        note = note,
        sender = "TEST",
        timestampMs = 1_700_000_000_000L,
        contentHash = "hash-1",
        isDeleted = false,
    )

    private fun entry(name: String, hidden: Boolean = false, order: Long = 0L) = CategoryEntry(
        id = CategoryRegistry.slugifyCategoryId(name),
        name = name,
        parentId = null,
        system = false,
        hidden = hidden,
        sortOrder = order,
    )

    private fun form(
        merchant: String = "Swiggy",
        category: String = "Food",
        note: String = "",
        isIncome: Boolean = false,
        amount: String = "450",
    ) = LedgerEditForm(merchant, category, note, isIncome, amount)

    @Test
    fun `seed copies the stored fields and falls back for blanks`() {
        assertEquals(
            LedgerEditForm("Swiggy", "Food", "lunch", isIncome = false, amountText = "450"),
            ledgerEditSeed(tx(note = "lunch")),
        )
        assertEquals(
            LedgerEditForm("Swiggy", "Other", "", isIncome = true, amountText = "450"),
            ledgerEditSeed(tx(category = "  ", note = null, isIncome = true)),
        )
        // A zero-amount legacy row seeds an empty (invalid) amount instead of "0".
        assertEquals("", ledgerEditSeed(tx(amountPaise = 0L)).amountText)
    }

    @Test
    fun `category options keep registry order and drop hidden entries`() {
        val options = ledgerEditCategoryOptions(
            listOf(entry("Zeta", order = 2), entry("Alpha", order = 1), entry("Hidden", hidden = true)),
            current = "Alpha",
        )
        assertEquals(listOf("Alpha", "Zeta"), options)
    }

    @Test
    fun `category options append an unknown current category once`() {
        val entries = listOf(entry("Food"), entry("Other"))
        assertEquals(listOf("Food", "Other", "Income"), ledgerEditCategoryOptions(entries, "Income"))
        // Already present: no duplicate.
        assertEquals(listOf("Food", "Other"), ledgerEditCategoryOptions(entries, "Other"))
        // Blank current adds nothing.
        assertEquals(listOf("Food", "Other"), ledgerEditCategoryOptions(entries, "   "))
    }

    @Test
    fun `category options follow the merged registry and drop hidden entries`() {
        val merged = mergeCategoryRegistry(listOf(entry("Pets", order = 100)))
        val options = ledgerEditCategoryOptions(merged, current = "Pets")
        assertTrue("Pets" in options)
        assertEquals(options.size, options.distinct().size)
        // Hidden builtins leave the picker; the merged registry applies the flag.
        val hiddenFood = mergeCategoryRegistry(emptyList(), setOf("food"))
        assertFalse("Food" in ledgerEditCategoryOptions(hiddenFood, current = "Other"))
    }

    @Test
    fun `validation requires a merchant and a known category`() {
        val options = listOf("Food", "Other")
        assertTrue(validateLedgerEdit(form(), options).isValid)

        val blankMerchant = validateLedgerEdit(form(merchant = "   "), options)
        assertEquals("Enter a merchant name.", blankMerchant.merchantError)
        assertFalse(blankMerchant.isValid)

        val blankCategory = validateLedgerEdit(form(category = "  "), options)
        assertEquals("Pick a category.", blankCategory.categoryError)
        assertFalse(blankCategory.isValid)

        val unknown = validateLedgerEdit(form(category = "Crypto"), options)
        assertEquals("Unknown category: Crypto", unknown.categoryError)
        assertFalse(unknown.isValid)
    }

    @Test
    fun `validation trims the category before matching options`() {
        val result = validateLedgerEdit(form(category = "  Food  "), listOf("Food", "Other"))
        assertTrue(result.isValid)
    }

    @Test
    fun `amount validation is the js positive safe-integer gate`() {
        val options = listOf("Food")
        assertEquals("Enter a positive amount.", validateLedgerEdit(form(amount = ""), options).amountError)
        assertEquals("Enter a positive amount.", validateLedgerEdit(form(amount = "0"), options).amountError)
        assertEquals("Enter a positive amount.", validateLedgerEdit(form(amount = "-5"), options).amountError)
        assertEquals("Enter a positive amount.", validateLedgerEdit(form(amount = "abc"), options).amountError)
        // Number.MAX_SAFE_INTEGER paise = 90,071,992,547,409.91 rupees.
        assertEquals(
            "Enter a positive amount.",
            validateLedgerEdit(form(amount = "90071992547409.92"), options).amountError,
        )
        assertNull(validateLedgerEdit(form(amount = "90071992547409.91"), options).amountError)
        assertTrue(validateLedgerEdit(form(amount = "420.50"), options).isValid)
    }

    @Test
    fun `dirty ignores whitespace-only edits`() {
        val seed = form(note = "lunch")
        assertFalse(isLedgerEditDirty(seed, seed))
        assertFalse(isLedgerEditDirty(seed, seed.copy(merchant = " Swiggy ", note = "lunch ")))
    }

    @Test
    fun `dirty tracks every editable field`() {
        val seed = form(note = "lunch")
        assertTrue(isLedgerEditDirty(seed, seed.copy(merchant = "Zomato")))
        assertTrue(isLedgerEditDirty(seed, seed.copy(category = "Shopping")))
        assertTrue(isLedgerEditDirty(seed, seed.copy(note = "dinner")))
        assertTrue(isLedgerEditDirty(seed, seed.copy(note = "")))
        assertTrue(isLedgerEditDirty(seed, seed.copy(isIncome = true)))
        assertTrue(isLedgerEditDirty(seed, seed.copy(amountText = "451")))
    }

    @Test
    fun `category pick moves the income flag like the js pills`() {
        assertTrue(ledgerEditIncomeForCategory("Income", current = false))
        assertTrue(ledgerEditIncomeForCategory("Refund", current = false))
        assertFalse(ledgerEditIncomeForCategory("Transfer", current = true))
        assertFalse(ledgerEditIncomeForCategory("Food", current = true))
        // Loan leaves the flag untouched.
        assertTrue(ledgerEditIncomeForCategory("Loan", current = true))
        assertFalse(ledgerEditIncomeForCategory("Loan", current = false))
    }

    @Test
    fun `receipt decode sample keeps the long edge under the target`() {
        assertEquals(1, receiptDecodeSampleSize(100, 80, 320))
        assertEquals(2, receiptDecodeSampleSize(640, 480, 320))
        assertEquals(4, receiptDecodeSampleSize(1280, 720, 320))
        assertEquals(16, receiptDecodeSampleSize(4000, 3000, 320))
        // Invalid bounds or target: no subsampling.
        assertEquals(1, receiptDecodeSampleSize(0, 100, 320))
        assertEquals(1, receiptDecodeSampleSize(100, 100, 0))
    }

    @Test
    fun `restore message reports restored and failed honestly`() {
        assertEquals(
            "Restored 2 transactions.",
            batchRestoreMessage(BatchRestoreResult(restoredIds = listOf(1L, 2L))),
        )
        assertEquals(
            "Restored 1 transaction.",
            batchRestoreMessage(BatchRestoreResult(restoredIds = listOf(1L))),
        )
        assertEquals(
            "Restored 1 · 2 failed.",
            batchRestoreMessage(BatchRestoreResult(restoredIds = listOf(1L), failedIds = listOf(2L, 3L))),
        )
        assertEquals(
            "Couldn't restore 3 transactions.",
            batchRestoreMessage(BatchRestoreResult(failedIds = listOf(1L, 2L, 3L))),
        )
        assertEquals("Nothing to restore.", batchRestoreMessage(BatchRestoreResult()))
    }
}

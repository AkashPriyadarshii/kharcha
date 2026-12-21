package io.kharcha.nativeapp.ui

import io.kharcha.engine.StoredTransaction
import io.kharcha.logic.CategoryEntry
import io.kharcha.logic.CategoryRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LedgerEditStateTest {

    private fun tx(
        merchant: String = "Swiggy",
        category: String = "Food",
        note: String? = null,
        isIncome: Boolean = false,
    ) = StoredTransaction(
        id = 1L,
        amountPaise = 45_000L,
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

    @Test
    fun `seed copies the stored fields and falls back for blanks`() {
        assertEquals(
            LedgerEditForm("Swiggy", "Food", "lunch", isIncome = false),
            ledgerEditSeed(tx(note = "lunch")),
        )
        assertEquals(
            LedgerEditForm("Swiggy", "Other", "", isIncome = true),
            ledgerEditSeed(tx(category = "  ", note = null, isIncome = true)),
        )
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
    fun `validation requires a merchant and a known category`() {
        val options = listOf("Food", "Other")
        assertTrue(validateLedgerEdit(LedgerEditForm("Swiggy", "Food", "", false), options).isValid)

        val blankMerchant = validateLedgerEdit(LedgerEditForm("   ", "Food", "", false), options)
        assertEquals("Enter a merchant name.", blankMerchant.merchantError)
        assertFalse(blankMerchant.isValid)

        val blankCategory = validateLedgerEdit(LedgerEditForm("Swiggy", "  ", "", false), options)
        assertEquals("Pick a category.", blankCategory.categoryError)
        assertFalse(blankCategory.isValid)

        val unknown = validateLedgerEdit(LedgerEditForm("Swiggy", "Crypto", "", false), options)
        assertEquals("Unknown category: Crypto", unknown.categoryError)
        assertFalse(unknown.isValid)
    }

    @Test
    fun `validation trims the category before matching options`() {
        val result = validateLedgerEdit(
            LedgerEditForm("Swiggy", "  Food  ", "", false),
            listOf("Food", "Other"),
        )
        assertTrue(result.isValid)
    }

    @Test
    fun `dirty ignores whitespace-only edits`() {
        val seed = LedgerEditForm("Swiggy", "Food", "lunch", false)
        assertFalse(isLedgerEditDirty(seed, seed))
        assertFalse(isLedgerEditDirty(seed, seed.copy(merchant = " Swiggy ", note = "lunch ")))
    }

    @Test
    fun `dirty tracks every editable field`() {
        val seed = LedgerEditForm("Swiggy", "Food", "lunch", false)
        assertTrue(isLedgerEditDirty(seed, seed.copy(merchant = "Zomato")))
        assertTrue(isLedgerEditDirty(seed, seed.copy(category = "Shopping")))
        assertTrue(isLedgerEditDirty(seed, seed.copy(note = "dinner")))
        assertTrue(isLedgerEditDirty(seed, seed.copy(note = "")))
        assertTrue(isLedgerEditDirty(seed, seed.copy(isIncome = true)))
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
}

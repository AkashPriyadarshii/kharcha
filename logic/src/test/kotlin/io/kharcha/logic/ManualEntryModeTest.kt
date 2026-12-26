package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Test

class ManualEntryModeTest {
    // 1:1 with src/utils/manualEntryMode.test.mjs (5 tests).

    @Test fun manualEntryModesDefinesExpenseIncomeAndTransferInOrder() {
        assertEquals(
            listOf(
                "expense" to "Expense",
                "income" to "Income",
                "transfer" to "Transfer",
            ),
            MANUAL_ENTRY_MODES.map { it.key.wire to it.label },
        )
    }

    @Test fun expenseModeSetsIsIncomeFalseAndPreservesExpenseCategory() {
        val cfg = resolveManualEntryConfig(ManualEntryMode.EXPENSE, "Transport")
        assertEquals(false, cfg.isIncome)
        assertEquals("Transport", cfg.category)
        assertEquals("Cash Expense", cfg.defaultMerchant)
        assertEquals("Add Expense", cfg.title)
        assertEquals("Add Expense", cfg.submitLabel)
    }

    @Test fun expenseModeResetsIncomeTransferCategoryBackToFood() {
        assertEquals("Food", resolveManualEntryConfig(ManualEntryMode.EXPENSE, "Income").category)
        assertEquals("Food", resolveManualEntryConfig(ManualEntryMode.EXPENSE, "Transfer").category)
    }

    @Test fun incomeModeSetsIsIncomeTrueAndDefaultsCategoryToIncome() {
        val cfg = resolveManualEntryConfig(ManualEntryMode.INCOME, "Food")
        assertEquals(true, cfg.isIncome)
        assertEquals("Income", cfg.category)
        assertEquals("Income", cfg.defaultMerchant)
        assertEquals("Add Income", cfg.title)
        assertEquals("Add Income", cfg.submitLabel)
    }

    @Test fun transferModeSetsIsIncomeFalseAndForcesCategoryTransfer() {
        val cfg = resolveManualEntryConfig(ManualEntryMode.TRANSFER, "Food")
        assertEquals(false, cfg.isIncome)
        assertEquals("Transfer", cfg.category)
        assertEquals("Self Transfer", cfg.defaultMerchant)
        assertEquals("Add Transfer", cfg.title)
        assertEquals("Add Transfer", cfg.submitLabel)
    }
}

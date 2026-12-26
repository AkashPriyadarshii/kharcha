package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Port of `src/utils/merchantDisplay.test.mjs` (9 tests, 1:1). */
class MerchantDisplayTest {

    /** resolveMerchantLabel: returns trimmed merchant when present and known */
    @Test
    fun resolveMerchantLabelTrimmedMerchantWhenKnown() {
        assertEquals(
            "Swiggy",
            MerchantDisplay.resolveMerchantLabel(
                MerchantLabelInput(
                    merchant = "  Swiggy  ",
                    isIncome = false,
                    bankName = "HDFC",
                    paymentMethod = "UPI",
                    sender = "VM-HDFCBK",
                ),
            ),
        )
    }

    /** resolveMerchantLabel: replaces Unknown/empty with bank + direction + UPI */
    @Test
    fun resolveMerchantLabelReplacesUnknownOrEmpty() {
        assertEquals(
            "SBI Credit · UPI",
            MerchantDisplay.resolveMerchantLabel(
                MerchantLabelInput(
                    merchant = "Unknown",
                    isIncome = true,
                    bankName = "SBI",
                    paymentMethod = "UPI",
                    sender = "JD-SBIUPI",
                ),
            ),
        )

        assertEquals(
            "HDFC Debit · SMS",
            MerchantDisplay.resolveMerchantLabel(
                MerchantLabelInput(
                    merchant = "",
                    isIncome = false,
                    bankName = "HDFC",
                    paymentMethod = null,
                    sender = "VK-HDFCBK",
                ),
            ),
        )

        assertEquals(
            "ICICI Debit · Card",
            MerchantDisplay.resolveMerchantLabel(
                MerchantLabelInput(
                    merchant = "  unknown merchant ",
                    isIncome = false,
                    bankName = "ICICI",
                    paymentMethod = "CARD",
                    sender = "AX-ICICIB",
                ),
            ),
        )
    }

    /** resolveMerchantLabel: returns Cash Expense / Cash Income for CASH paymentMethod */
    @Test
    fun resolveMerchantLabelCashExpenseAndIncome() {
        assertEquals(
            "Cash Expense",
            MerchantDisplay.resolveMerchantLabel(
                MerchantLabelInput(
                    merchant = "Unknown",
                    isIncome = false,
                    bankName = null,
                    paymentMethod = "CASH",
                    sender = "MANUAL",
                ),
            ),
        )

        assertEquals(
            "Cash Income",
            MerchantDisplay.resolveMerchantLabel(
                MerchantLabelInput(
                    merchant = "   ",
                    isIncome = true,
                    bankName = null,
                    paymentMethod = "CASH",
                    sender = "MANUAL",
                ),
            ),
        )
    }

    /** resolveMerchantLabel: handles missing bankName for manual and SMS transactions */
    @Test
    fun resolveMerchantLabelMissingBankName() {
        assertEquals(
            "Manual Expense",
            MerchantDisplay.resolveMerchantLabel(
                MerchantLabelInput(
                    merchant = "Unknown",
                    isIncome = false,
                    bankName = null,
                    paymentMethod = null,
                    sender = "MANUAL",
                ),
            ),
        )

        assertEquals(
            "UPI Credit",
            MerchantDisplay.resolveMerchantLabel(
                MerchantLabelInput(
                    merchant = "?",
                    isIncome = true,
                    bankName = null,
                    paymentMethod = "UPI",
                    sender = "SMS",
                ),
            ),
        )

        assertEquals(
            "Bank Debit · SMS",
            MerchantDisplay.resolveMerchantLabel(
                MerchantLabelInput(
                    merchant = "N/A",
                    isIncome = false,
                    bankName = null,
                    paymentMethod = null,
                    sender = "AD-BANK",
                ),
            ),
        )
    }

    /** resolveCategoryIconKey: maps known categories to distinct icon keys */
    @Test
    fun resolveCategoryIconKeyMapsKnownCategories() {
        assertEquals("food", MerchantDisplay.resolveCategoryIconKey("Food", "Local Dhaba").wire)
        assertEquals("groceries", MerchantDisplay.resolveCategoryIconKey("Groceries", "Kirana Store").wire)
        assertEquals("transport", MerchantDisplay.resolveCategoryIconKey("Transport", "City Metro").wire)
        assertEquals("travel", MerchantDisplay.resolveCategoryIconKey("Travel", "Mountain Resort").wire)
        assertEquals("subscriptions", MerchantDisplay.resolveCategoryIconKey("Subscriptions", "Cloud Plan").wire)
        assertEquals("bills", MerchantDisplay.resolveCategoryIconKey("Bills", "Power Co").wire)
        assertEquals("health", MerchantDisplay.resolveCategoryIconKey("Health", "City Clinic").wire)
        assertEquals("shopping", MerchantDisplay.resolveCategoryIconKey("Shopping", "Boutique").wire)
        assertEquals("transfer", MerchantDisplay.resolveCategoryIconKey("Transfer", "Self").wire)
        assertEquals("refund", MerchantDisplay.resolveCategoryIconKey("Refund", "Amazon").wire)
        assertEquals("loan", MerchantDisplay.resolveCategoryIconKey("Loan", "Rahul").wire)
        assertEquals("income", MerchantDisplay.resolveCategoryIconKey("Income", "Employer").wire)
        assertEquals("other", MerchantDisplay.resolveCategoryIconKey("Other", "Unknown").wire)
    }

    /** resolveCategoryIconKey: refines icon key using merchant brand keywords */
    @Test
    fun resolveCategoryIconKeyRefinesWithBrandKeywords() {
        assertEquals("coffee", MerchantDisplay.resolveCategoryIconKey("Food", "Starbucks India").wire)
        assertEquals("coffee", MerchantDisplay.resolveCategoryIconKey("Other", "Blue Tokai Coffee").wire)
        assertEquals("groceries", MerchantDisplay.resolveCategoryIconKey("Other", "Blinkit").wire)
        assertEquals("transport", MerchantDisplay.resolveCategoryIconKey("Other", "Uber Trip").wire)
        assertEquals("travel", MerchantDisplay.resolveCategoryIconKey("Other", "IndiGo Airlines").wire)
        assertEquals("subscriptions", MerchantDisplay.resolveCategoryIconKey("Other", "Netflix").wire)
        assertEquals("bills", MerchantDisplay.resolveCategoryIconKey("Other", "Airtel Postpaid").wire)
        assertEquals("health", MerchantDisplay.resolveCategoryIconKey("Other", "Apollo Pharmacy").wire)
        assertEquals("shopping", MerchantDisplay.resolveCategoryIconKey("Other", "Amazon Pay").wire)
        assertEquals("cash", MerchantDisplay.resolveCategoryIconKey("Other", "ATM Withdrawal").wire)
    }

    /** resolveCategoryIconKey: explicit non-Other category takes precedence over brand rules */
    @Test
    fun resolveCategoryIconKeyCategoryPrecedence() {
        assertEquals("bills", MerchantDisplay.resolveCategoryIconKey("Bills", "Starbucks India").wire)
        assertEquals("shopping", MerchantDisplay.resolveCategoryIconKey("Shopping", "Blinkit").wire)
        assertEquals("groceries", MerchantDisplay.resolveCategoryIconKey("Groceries", "Swiggy").wire)
        assertEquals("food", MerchantDisplay.resolveCategoryIconKey("Food", "Uber Trip").wire)
    }

    /** resolveCategoryIconKey: ignores Object.prototype keys like constructor and toString */
    @Test
    fun resolveCategoryIconKeyIgnoresPrototypeKeys() {
        assertEquals("other", MerchantDisplay.resolveCategoryIconKey("toString", "Unknown").wire)
        assertEquals("other", MerchantDisplay.resolveCategoryIconKey("constructor", "Unknown").wire)
        assertEquals("coffee", MerchantDisplay.resolveCategoryIconKey("__proto__", "Starbucks").wire)
    }

    /** resolveCornerBadgeKind: prioritizes review, then upi/card, else null */
    @Test
    fun resolveCornerBadgeKindPriority() {
        assertEquals(
            "review",
            MerchantDisplay.resolveCornerBadgeKind(
                CornerBadgeInput(needsReview = true, paymentMethod = "UPI"),
            )?.wire,
        )
        assertEquals(
            "upi",
            MerchantDisplay.resolveCornerBadgeKind(
                CornerBadgeInput(needsReview = false, paymentMethod = "UPI"),
            )?.wire,
        )
        assertEquals(
            "upi",
            MerchantDisplay.resolveCornerBadgeKind(
                CornerBadgeInput(needsReview = false, paymentMethod = "UPI_LITE"),
            )?.wire,
        )
        assertEquals(
            "card",
            MerchantDisplay.resolveCornerBadgeKind(
                CornerBadgeInput(needsReview = false, paymentMethod = "CARD"),
            )?.wire,
        )
        assertEquals(
            "card",
            MerchantDisplay.resolveCornerBadgeKind(
                CornerBadgeInput(needsReview = false, paymentMethod = "RUPAY_CC"),
            )?.wire,
        )
        assertNull(
            MerchantDisplay.resolveCornerBadgeKind(
                CornerBadgeInput(needsReview = false, paymentMethod = "CASH"),
            ),
        )
        assertNull(
            MerchantDisplay.resolveCornerBadgeKind(
                CornerBadgeInput(needsReview = false, paymentMethod = null),
            ),
        )
    }
}

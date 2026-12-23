package io.kharcha.nativeapp.screenshot

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kharcha.nativeapp.ui.LearnedCategoriesScreen
import io.kharcha.nativeapp.ui.LearnedCategoryRow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Learned-categories visual contracts: populated merchant memory, honest empty state,
 * worst-case long merchant names. Rows are [LearnedCategoryRow] values shaped exactly
 * like `learnedCategoryRows(...)` produces (`e:`/`i:` key, "Expense"/"Income"
 * direction). This screen renders no amounts, so no paise fixture applies and
 * `sampleTx` is not used. No clock is read; data is fixed.
 * Record: gradlew.bat recordRoborazziDebug --tests "*LearnedCategoriesScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class LearnedCategoriesScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val learnedRows = listOf(
        LearnedCategoryRow(key = "e:Apollo Pharmacy", merchant = "Apollo Pharmacy", direction = "Expense", category = "Health"),
        LearnedCategoryRow(key = "e:BigBasket", merchant = "BigBasket", direction = "Expense", category = "Groceries"),
        LearnedCategoryRow(key = "e:Blinkit", merchant = "Blinkit", direction = "Expense", category = "Groceries"),
        LearnedCategoryRow(key = "e:Jio Recharge", merchant = "Jio Recharge", direction = "Expense", category = "Bills"),
        LearnedCategoryRow(key = "e:Ola", merchant = "Ola", direction = "Expense", category = "Transport"),
        LearnedCategoryRow(key = "e:Swiggy", merchant = "Swiggy", direction = "Expense", category = "Food"),
        LearnedCategoryRow(key = "e:Zomato", merchant = "Zomato", direction = "Expense", category = "Food"),
        LearnedCategoryRow(key = "i:Upwork", merchant = "Upwork", direction = "Income", category = "Income"),
    )

    private val worstCaseRows = listOf(
        LearnedCategoryRow(
            key = "e:Amazon Web Services India Private Limited",
            merchant = "Amazon Web Services India Private Limited",
            direction = "Expense",
            category = "Subscriptions",
        ),
        LearnedCategoryRow(
            key = "e:Indian Oil Petrol Pump Sector 62",
            merchant = "Indian Oil Petrol Pump Sector 62",
            direction = "Expense",
            category = "Transport",
        ),
        LearnedCategoryRow(
            key = "e:Reliance Digital Experience Store",
            merchant = "Reliance Digital Experience Store",
            direction = "Expense",
            category = "Shopping",
        ),
        LearnedCategoryRow(
            key = "e:Tata Consultancy Services Cafeteria",
            merchant = "Tata Consultancy Services Cafeteria",
            direction = "Expense",
            category = "Food",
        ),
        LearnedCategoryRow(
            key = "i:Interest Credit Savings Account",
            merchant = "Interest Credit Savings Account",
            direction = "Income",
            category = "Income",
        ),
        LearnedCategoryRow(
            key = "i:Freelance Design Retainer",
            merchant = "Freelance Design Retainer",
            direction = "Income",
            category = "Income",
        ),
        LearnedCategoryRow(key = "e:Paytm", merchant = "Paytm", direction = "Expense", category = "Bills"),
        LearnedCategoryRow(key = "e:Uber", merchant = "Uber", direction = "Expense", category = "Transport"),
        LearnedCategoryRow(key = "e:Zepto", merchant = "Zepto", direction = "Expense", category = "Groceries"),
        LearnedCategoryRow(key = "e:ixigo", merchant = "ixigo", direction = "Expense", category = "Travel"),
        LearnedCategoryRow(key = "i:Salary", merchant = "Salary", direction = "Income", category = "Income"),
        LearnedCategoryRow(key = "e:myntra", merchant = "myntra", direction = "Expense", category = "Shopping"),
        LearnedCategoryRow(key = "e:PhonePe", merchant = "PhonePe", direction = "Expense", category = "Bills"),
    )

    @Test
    fun `learned-populated-dark`() = composeRule.captureGolden("learned-populated-dark", dark = true) {
        LearnedCategoriesScreen(rows = learnedRows, onBack = {}, onForget = {})
    }

    @Test
    fun `learned-empty-light`() = composeRule.captureGolden("learned-empty-light", dark = false) {
        LearnedCategoriesScreen(rows = emptyList(), onBack = {}, onForget = {})
    }

    @Test
    fun `learned-worst-case-long-rows-light`() =
        composeRule.captureGolden("learned-worst-case-long-rows-light", dark = false) {
            LearnedCategoriesScreen(rows = worstCaseRows, onBack = {}, onForget = {})
        }
}

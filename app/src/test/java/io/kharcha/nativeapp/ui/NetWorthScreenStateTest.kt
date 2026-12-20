package io.kharcha.nativeapp.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetWorthScreenStateTest {

    private fun account(
        key: String,
        balancePaise: Long?,
        isCard: Boolean = false,
        currency: String = "INR",
    ) = NetWorthAccount(
        key = key,
        label = key,
        balancePaise = balancePaise,
        isCard = isCard,
        currency = currency,
    )

    @Test
    fun bankRowsBecomeAssetsAndCardsBecomeLiabilities() {
        val summaries = netWorthSummariesByCurrency(
            listOf(account("bank", 100_000L), account("card", -40_000L, isCard = true)),
        )
        assertEquals(1, summaries.size)
        val inr = summaries.single()
        assertEquals("INR", inr.currency)
        assertEquals(100_000L, inr.assetsPaise)
        assertEquals(40_000L, inr.liabilitiesPaise)
        assertEquals(60_000L, inr.netPaise)
        assertEquals(0L, inr.unknownPaise)
        assertFalse(inr.partial)
        assertEquals(2, inr.countedRows)
    }

    @Test
    fun currenciesGroupIndependentlyAndSortAlphabetically() {
        val summaries = netWorthSummariesByCurrency(
            listOf(
                account("usd-bank", 5_000L, currency = "USD"),
                account("inr-bank", 10_000L),
            ),
        )
        assertEquals(listOf("INR", "USD"), summaries.map { it.currency })
        assertEquals(10_000L, summaries[0].netPaise)
        assertEquals(5_000L, summaries[1].netPaise)
    }

    @Test
    fun rowsWithoutBalancesAreOmitted() {
        assertEquals(
            emptyList<NetWorthCurrencySummary>(),
            netWorthSummariesByCurrency(listOf(account("a", null), account("b", null))),
        )
        assertEquals(emptyList<NetWorthCurrencySummary>(), netWorthSummariesByCurrency(emptyList()))
    }

    @Test
    fun overdrawnBankCountsAsLiabilityAndMarksPartial() {
        val summary = netWorthSummariesByCurrency(listOf(account("bank", -25_000L))).single()
        assertEquals(0L, summary.assetsPaise)
        assertEquals(25_000L, summary.liabilitiesPaise)
        assertEquals(-25_000L, summary.netPaise)
        assertTrue(summary.partial)
    }

    @Test
    fun cardCreditBalanceIsUnknownNotDebt() {
        val summary = netWorthSummariesByCurrency(listOf(account("card", 7_500L, isCard = true))).single()
        assertEquals(0L, summary.assetsPaise)
        assertEquals(0L, summary.liabilitiesPaise)
        assertEquals(7_500L, summary.unknownPaise)
        assertTrue(summary.partial)
    }

    @Test
    fun headlineOnlyWhenSingleCurrency() {
        assertEquals(10_000L, headlineNetWorth(listOf(account("a", 10_000L)))?.netPaise)
        assertNull(
            headlineNetWorth(listOf(account("a", 10_000L), account("b", 5_000L, currency = "USD"))),
        )
        assertNull(headlineNetWorth(listOf(account("a", null))))
    }

    @Test
    fun accountListRowMapsToInrAccount() {
        val row = AccountListRow(
            key = "hdfc|1234",
            label = "Hdfc",
            mask = "1234",
            balancePaise = 1_000L,
            txCount = 1,
            lastSeenMs = 0L,
            isCard = false,
        )
        val account = netWorthAccountOf(row)
        assertEquals("INR", account.currency)
        assertEquals("hdfc|1234", account.key)
        assertEquals(1_000L, account.balancePaise)
        assertFalse(account.isCard)
    }

    @Test
    fun formattingHidesInStealthAndLocalizesAmounts() {
        assertEquals("₹1,000", formatNetWorthMoney(100_000L))
        assertEquals("•••••", formatNetWorthMoney(100_000L, stealth = true))
        val summary = NetWorthCurrencySummary(
            currency = "INR",
            assetsPaise = 100_000L,
            liabilitiesPaise = 40_000L,
            netPaise = 60_000L,
            unknownPaise = 0L,
            partial = false,
            countedRows = 2,
        )
        assertEquals("Assets ₹1,000 · Liabilities ₹400", netWorthAssetsLiabilitiesText(summary))
        assertEquals(
            "Assets ••••• · Liabilities •••••",
            netWorthAssetsLiabilitiesText(summary, stealth = true),
        )
    }
}

package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Port of `src/utils/netWorth.test.mjs` (16 JS tests -> 16 @Test).
 *
 * Ledger of unrepresentable JS sub-cases (Long/typed API, PORTING_RULES §1):
 *  - `computeNetWorth(rows)` where rows is a non-array, non-null value (string,
 *    object, number): the Kotlin signature is `List<NetWorthRow?>?`, so only
 *    `null` is representable and tested.
 *  - Row elements that are truthy non-objects (string/number): `NetWorthRow?`
 *    covers only null elements (the JS `!row` branch).
 *  - `derivedBalancePaise` = 1.5, NaN, Infinity: not Longs (money is Long).
 *    `Number.MAX_SAFE_INTEGER + 1` is representable and IS ported.
 *  - `row.type` values that are not strings (number/object): the field is
 *    `String?`; the off-enum string 'crypto' IS ported.
 *  - `Object.freeze` itself has no Kotlin equivalent; the immutability
 *    assertion is ported as input-equality after the call.
 * Every other assertion from the JS tests is preserved 1:1.
 */
class NetWorthTest {
    private fun row(
        key: String = "k",
        type: String? = "bank",
        derivedBalancePaise: Long? = 0L,
        active: Boolean? = null,
    ) = NetWorthRow(key, type, derivedBalancePaise, active)

    @Test fun mixedBankWalletAssetsAndCardLoanLiabilitiesPartitionExactly() {
        val r = computeNetWorth(
            listOf(
                row(key = "bank", type = "bank", derivedBalancePaise = 100_000L),
                row(key = "wallet", type = "wallet", derivedBalancePaise = 25_000L),
                row(key = "card", type = "card", derivedBalancePaise = -40_000L),
                row(key = "loan", type = "loan", derivedBalancePaise = -60_000L),
            ),
        )
        assertEquals(
            NetWorthResult(
                assetsPaise = 125_000L,
                liabilitiesPaise = 100_000L,
                netPaise = 25_000L,
                unknownPaise = 0L,
                partial = false,
                countedRows = 4,
            ),
            r,
        )
    }

    @Test fun netMayBeNegativeAndIsReturnedAsIs() {
        val r = computeNetWorth(
            listOf(
                row(key = "bank", derivedBalancePaise = 10_000L),
                row(key = "card", type = "card", derivedBalancePaise = -30_000L),
            ),
        )
        assertEquals(
            NetWorthResult(
                assetsPaise = 10_000L,
                liabilitiesPaise = 30_000L,
                netPaise = -20_000L,
                unknownPaise = 0L,
                partial = false,
                countedRows = 2,
            ),
            r,
        )
    }

    @Test fun cardCreditBalanceIsNeitherAssetNorNegativeDebt() {
        // Owed floors at 0; the excess goes to unknown + partial.
        val r = computeNetWorth(listOf(row(key = "card", type = "card", derivedBalancePaise = 7_500L)))
        assertEquals(
            NetWorthResult(
                assetsPaise = 0L,
                liabilitiesPaise = 0L,
                netPaise = 0L,
                unknownPaise = 7_500L,
                partial = true,
                countedRows = 1,
            ),
            r,
        )
    }

    @Test fun overpaidLoanGoesToUnknownAndPartialNeverAssets() {
        val r = computeNetWorth(listOf(row(key = "loan", type = "loan", derivedBalancePaise = 9_000L)))
        assertEquals(
            NetWorthResult(
                assetsPaise = 0L,
                liabilitiesPaise = 0L,
                netPaise = 0L,
                unknownPaise = 9_000L,
                partial = true,
                countedRows = 1,
            ),
            r,
        )
    }

    @Test fun bankWalletOverdraftIsDebtLikeNeverUnknown() {
        val r = computeNetWorth(
            listOf(
                row(key = "bank", derivedBalancePaise = -12_000L),
                row(key = "wallet", type = "wallet", derivedBalancePaise = -3_000L),
                row(key = "savings", derivedBalancePaise = 50_000L),
            ),
        )
        assertEquals(
            NetWorthResult(
                assetsPaise = 50_000L,
                liabilitiesPaise = 15_000L,
                netPaise = 35_000L,
                unknownPaise = 0L,
                partial = true,
                countedRows = 3,
            ),
            r,
        )
    }

    @Test fun singleNegativeBankBalanceIsLiability() {
        val r = computeNetWorth(listOf(row(key = "bank", derivedBalancePaise = -5_000L)))
        assertEquals(
            NetWorthResult(
                assetsPaise = 0L,
                liabilitiesPaise = 5_000L,
                netPaise = -5_000L,
                unknownPaise = 0L,
                partial = true,
                countedRows = 1,
            ),
            r,
        )
    }

    @Test fun unknownTypeIsOwnBucketAtAbsValue() {
        val r = computeNetWorth(
            listOf(
                row(key = "mystery-pos", type = "unknown", derivedBalancePaise = 8_000L),
                row(key = "mystery-neg", type = "unknown", derivedBalancePaise = -2_000L),
                row(key = "bank", derivedBalancePaise = 20_000L),
            ),
        )
        assertEquals(
            NetWorthResult(
                assetsPaise = 20_000L,
                liabilitiesPaise = 0L,
                netPaise = 20_000L,
                unknownPaise = 10_000L,
                partial = true,
                countedRows = 3,
            ),
            r,
        )
    }

    @Test fun allUnknownPortfolioIsCountedPartialZeroHeadlineNotNull() {
        val r = computeNetWorth(listOf(row(key = "x", type = "unknown", derivedBalancePaise = -4_500L)))
        assertEquals(
            NetWorthResult(
                assetsPaise = 0L,
                liabilitiesPaise = 0L,
                netPaise = 0L,
                unknownPaise = 4_500L,
                partial = true,
                countedRows = 1,
            ),
            r,
        )
    }

    @Test fun nullDerivedSkippedAndPartial() {
        val r = computeNetWorth(
            listOf(
                row(key = "bank", derivedBalancePaise = 15_000L),
                row(key = "gap", type = "card", derivedBalancePaise = null),
            ),
        )
        assertEquals(
            NetWorthResult(
                assetsPaise = 15_000L,
                liabilitiesPaise = 0L,
                netPaise = 15_000L,
                unknownPaise = 0L,
                partial = true,
                countedRows = 1,
            ),
            r,
        )
    }

    @Test fun nonSafeIntegerDerivedSkippedAndPartial() {
        // JS loops over [1.5, NaN, Infinity, MAX_SAFE_INTEGER + 1]; the first
        // three are unrepresentable in the Long API (see ledger), so the
        // representable past-MAX_SAFE case carries the same assertion.
        val r = computeNetWorth(
            listOf(
                row(key = "bank", derivedBalancePaise = 1_000L),
                row(key = "bad", derivedBalancePaise = JsCompat.MAX_SAFE_LONG + 1L),
            ),
        )
        assertEquals(
            NetWorthResult(
                assetsPaise = 1_000L,
                liabilitiesPaise = 0L,
                netPaise = 1_000L,
                unknownPaise = 0L,
                partial = true,
                countedRows = 1,
            ),
            r,
        )
    }

    @Test fun offEnumRuntimeTypeSkippedAndPartial() {
        val r = computeNetWorth(
            listOf(
                row(key = "bank", derivedBalancePaise = 2_000L),
                row(key = "odd", type = "crypto", derivedBalancePaise = 99_000L),
            ),
        )
        assertEquals(
            NetWorthResult(
                assetsPaise = 2_000L,
                liabilitiesPaise = 0L,
                netPaise = 2_000L,
                unknownPaise = 0L,
                partial = true,
                countedRows = 1,
            ),
            r,
        )
    }

    @Test fun emptyInputAndAllNullDerivedReturnNull() {
        assertNull(computeNetWorth(emptyList()))
        assertNull(computeNetWorth(listOf(row(derivedBalancePaise = null))))
        assertNull(computeNetWorth(null))
    }

    @Test fun inactiveRowsSkippedEntirely() {
        val r = computeNetWorth(
            listOf(
                row(key = "bank", derivedBalancePaise = 5_000L, active = true),
                row(key = "dead-bank", derivedBalancePaise = 90_000L, active = false),
                row(key = "dead-gap", type = "unknown", derivedBalancePaise = null, active = false),
                row(key = "dead-odd", type = "crypto", derivedBalancePaise = 1L, active = false),
            ),
        )
        assertEquals(
            NetWorthResult(
                assetsPaise = 5_000L,
                liabilitiesPaise = 0L,
                netPaise = 5_000L,
                unknownPaise = 0L,
                partial = false,
                countedRows = 1,
            ),
            r,
        )
        // Inactive-only input has no counted rows.
        assertNull(computeNetWorth(listOf(row(derivedBalancePaise = 5_000L, active = false))))
    }

    @Test fun zeroDerivedBalancesAreCountedRows() {
        assertEquals(
            NetWorthResult(0L, 0L, 0L, 0L, false, 1),
            computeNetWorth(listOf(row(derivedBalancePaise = 0L))),
        )
        assertEquals(
            NetWorthResult(0L, 0L, 0L, 0L, false, 1),
            computeNetWorth(listOf(row(type = "card", derivedBalancePaise = 0L))),
        )
        assertEquals(
            NetWorthResult(0L, 0L, 0L, 0L, true, 1),
            computeNetWorth(listOf(row(type = "unknown", derivedBalancePaise = 0L))),
        )
    }

    @Test fun overflowPastMaxSafeInAnyBucketReturnsNull() {
        val max = JsCompat.MAX_SAFE_LONG
        assertNull(
            computeNetWorth(
                listOf(
                    row(key = "a", derivedBalancePaise = max),
                    row(key = "b", derivedBalancePaise = 1L),
                ),
            ),
        )
        assertNull(
            computeNetWorth(
                listOf(
                    row(key = "a", type = "card", derivedBalancePaise = -max),
                    row(key = "b", type = "loan", derivedBalancePaise = -1L),
                ),
            ),
        )
        assertNull(
            computeNetWorth(
                listOf(
                    row(key = "a", type = "unknown", derivedBalancePaise = max),
                    row(key = "b", type = "unknown", derivedBalancePaise = 1L),
                ),
            ),
        )
        assertNull(
            computeNetWorth(
                listOf(
                    row(key = "a", type = "card", derivedBalancePaise = max),
                    row(key = "b", type = "card", derivedBalancePaise = 1L),
                ),
            ),
        )
        // Bank/wallet overdrafts accumulate into liabilities, so they overflow there too.
        assertNull(
            computeNetWorth(
                listOf(
                    row(key = "a", derivedBalancePaise = -max),
                    row(key = "b", type = "wallet", derivedBalancePaise = -1L),
                ),
            ),
        )
    }

    @Test fun inputsAreNotMutated() {
        // The JS test freezes the rows; Kotlin rows are immutable data classes,
        // so the ported assertion is that the input list is unchanged.
        val rows = listOf(
            row(key = "bank", derivedBalancePaise = 3_000L),
            row(key = "card", type = "card", derivedBalancePaise = -1_000L),
        )
        val before = rows.toList()
        val r = computeNetWorth(rows)
        assertEquals(
            NetWorthResult(
                assetsPaise = 3_000L,
                liabilitiesPaise = 1_000L,
                netPaise = 2_000L,
                unknownPaise = 0L,
                partial = false,
                countedRows = 2,
            ),
            r,
        )
        assertEquals(before, rows)
    }
}

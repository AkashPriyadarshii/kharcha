package io.kharcha.nativeapp.ui

import io.kharcha.logic.Money
import io.kharcha.logic.NetWorthRow
import io.kharcha.logic.computeNetWorth

/**
 * Pure helpers for the net-worth screen. Bucket math lives in the ported
 * [computeNetWorth] (logic module); this file only maps the account-shaped
 * rows the repository exposes into its input and formats the result. No
 * Compose imports so every rule here is JVM-unit-testable.
 */

/** One account as net worth sees it: identity, balance, card flag, currency. */
data class NetWorthAccount(
    val key: String,
    val label: String,
    val balancePaise: Long?,
    val isCard: Boolean,
    val currency: String,
)

/** Per-currency partition, copied straight from a [io.kharcha.logic.NetWorthResult]. */
data class NetWorthCurrencySummary(
    val currency: String,
    val assetsPaise: Long,
    val liabilitiesPaise: Long,
    val netPaise: Long,
    val unknownPaise: Long,
    val partial: Boolean,
    val countedRows: Int,
)

fun netWorthAccountOf(row: AccountListRow): NetWorthAccount =
    NetWorthAccount(
        key = row.key,
        label = row.label,
        balancePaise = row.balancePaise,
        isCard = row.isCard,
        currency = row.currency,
    )

/**
 * Seam mapping: the repository exposes no account type beyond card-vs-bank,
 * so a card-bill row is "card" (debt-aware) and everything else "bank".
 * Wallet/loan types have no source here yet, so they are never guessed.
 */
fun netWorthRowFor(account: NetWorthAccount): NetWorthRow =
    NetWorthRow(
        key = account.key,
        type = if (account.isCard) "card" else "bank",
        derivedBalancePaise = account.balancePaise,
        active = true,
    )

fun netWorthRows(accounts: List<NetWorthAccount>): List<NetWorthRow> =
    accounts.map(::netWorthRowFor)

/**
 * Group accounts by currency and run [computeNetWorth] per group. Currencies
 * sort alphabetically for a stable layout; a group whose rows all lack a
 * usable balance is omitted (the logic returns null when nothing is counted).
 */
fun netWorthSummariesByCurrency(accounts: List<NetWorthAccount>): List<NetWorthCurrencySummary> =
    accounts.groupBy { it.currency }
        .toSortedMap()
        .mapNotNull { (currency, group) ->
            computeNetWorth(netWorthRows(group))?.let { result ->
                NetWorthCurrencySummary(
                    currency = currency,
                    assetsPaise = result.assetsPaise,
                    liabilitiesPaise = result.liabilitiesPaise,
                    netPaise = result.netPaise,
                    unknownPaise = result.unknownPaise,
                    partial = result.partial,
                    countedRows = result.countedRows,
                )
            }
        }

/**
 * Headline total, only when a single currency is present: never a
 * meaningless cross-currency sum. Null means the screen shows the
 * per-currency sections alone.
 */
fun headlineNetWorth(accounts: List<NetWorthAccount>): NetWorthCurrencySummary? =
    netWorthSummariesByCurrency(accounts).singleOrNull()

fun formatNetWorthMoney(paise: Long, stealth: Boolean = false): String =
    if (stealth) "•••••" else Money.formatPaise(paise)

fun netWorthAssetsLiabilitiesText(
    summary: NetWorthCurrencySummary,
    stealth: Boolean = false,
): String =
    "Assets ${formatNetWorthMoney(summary.assetsPaise, stealth)} · " +
        "Liabilities ${formatNetWorthMoney(summary.liabilitiesPaise, stealth)}"

package io.kharcha.logic

/**
 * Port of `src/utils/netWorth.ts` (Long API).
 *
 * Typed net-worth partition: every counted row lands in exactly one bucket by
 * account TYPE, so the headline (assets - liabilities) is explainable
 * line-by-line. Money whose type/sign is ambiguous is the unknown bucket —
 * never silently counted as an asset or as debt. One sign case is NOT
 * ambiguous: a negative bank/wallet derived balance is an overdraft, which is
 * debt-like, so it lands in liabilities at abs value (and marks partial)
 * instead of unknown.
 *
 * Sign convention (verified against [AccountBalance.signedEffectPaise]): a
 * derived balance is a stated anchor plus signed effects, income adding and
 * expense subtracting, so negative means net spend exceeded the anchor. On
 * bank/wallet that reads as an overdraft; on card/loan its magnitude is the
 * amount owed, floored at 0 exactly like the `owed = max(0, due - paid)`
 * precedent in [CardBill.cardAvailablePaise] — a positive (credit/overpaid)
 * balance is not negative debt.
 *
 * JS parity notes (traps):
 *  - `Number.isSafeInteger` at every accumulation step is kept: each bucket is
 *    checked against [JsCompat.MAX_SAFE_LONG]; unsafe arithmetic returns null
 *    (never a wrap). [Math.addExact]/[Math.subtractExact] also make Long
 *    overflow null, matching JS's unsafe check.
 *  - `countedRows` is a row count bounded by the list size, hence Int.
 *  - `row.type` is the raw JS string union: an off-enum runtime value must stay
 *    distinguishable from a missing type (both skip + partial, but the string
 *    is what the JS test feeds), so no enum narrows it at the boundary.
 *  - `row.active === false` is an identity check: only an explicit false skips
 *    a row (null/true count normally).
 *  - `Math.abs` on a safe integer is exact; Long has no -0. No rounding,
 *    locale, trim, sort or currency grouping exists in this module.
 *
 * Unrepresentable JS inputs (non-array values other than null, non-object row
 * elements, fractional/NaN/Infinity derived balances, non-string types) are
 * listed in NetWorthTest's ledger.
 */
data class NetWorthRow(
    val key: String,
    val type: String?,
    val derivedBalancePaise: Long?,
    /** Inactive rows are skipped entirely (not counted, never partial). */
    val active: Boolean? = null,
)

data class NetWorthResult(
    val assetsPaise: Long,
    val liabilitiesPaise: Long,
    val netPaise: Long,
    val unknownPaise: Long,
    val partial: Boolean,
    val countedRows: Int,
)

private fun isSafeInteger(value: Long?): Boolean =
    value != null && value >= -JsCompat.MAX_SAFE_LONG && value <= JsCompat.MAX_SAFE_LONG

/** `acc += delta` followed by the JS safe-integer check; null on unsafe/overflow. */
private fun accumulate(acc: Long, delta: Long): Long? {
    val sum = try {
        Math.addExact(acc, delta)
    } catch (_: ArithmeticException) {
        return null
    }
    return if (isSafeInteger(sum)) sum else null
}

/**
 * Partition derived balances into assets / liabilities / unknown.
 * Returns null when no row is counted, or when any bucket overflows the
 * safe-integer range at any accumulation step. Inputs are never mutated.
 */
fun computeNetWorth(rows: List<NetWorthRow?>?): NetWorthResult? {
    if (rows == null) return null

    var assetsPaise = 0L
    var liabilitiesPaise = 0L
    var unknownPaise = 0L
    var partial = false
    var countedRows = 0

    for (row in rows) {
        if (row == null) {
            partial = true
            continue
        }
        // Inactive first: skipped entirely — not counted, no partial mark,
        // whatever its derived balance or type would have contributed.
        if (row.active == false) continue

        val derived = row.derivedBalancePaise
        // Null / non-safe-integer derived: unknown figure, skip + partial.
        if (!isSafeInteger(derived)) {
            partial = true
            continue
        }
        val d = derived!!

        when (row.type) {
            "bank", "wallet" -> {
                if (d > 0L) {
                    assetsPaise = accumulate(assetsPaise, d) ?: return null
                } else if (d < 0L) {
                    // Negative bank/wallet balance is an overdraft: debt-like,
                    // so count its magnitude as a liability at abs value +
                    // partial. An overdrawn asset-type account is not a
                    // cleanly typed liability row.
                    liabilitiesPaise = accumulate(liabilitiesPaise, -d) ?: return null
                    partial = true
                }
                // d == 0: counted row, contributes 0 to its bucket.
                countedRows += 1
            }
            "card", "loan" -> {
                if (d < 0L) {
                    // Owed = max(0, -d): the negative magnitude is the debt.
                    liabilitiesPaise = accumulate(liabilitiesPaise, -d) ?: return null
                } else if (d > 0L) {
                    // Credit balance / overpaid loan: not negative debt and
                    // (in this lite partition) not an asset either.
                    unknownPaise = accumulate(unknownPaise, d) ?: return null
                    partial = true
                }
                countedRows += 1
            }
            "unknown" -> {
                // Type unknown: sign (asset vs debt) is lost, so bucket at abs
                // value and mark partial. Still a counted row.
                unknownPaise = accumulate(unknownPaise, Math.abs(d)) ?: return null
                partial = true
                countedRows += 1
            }
            else -> {
                // Off-enum type at runtime: never guess asset vs debt.
                partial = true
                continue
            }
        }
    }

    // Null only when nothing at all was counted (empty input, or every row
    // skipped as inactive / null-derived / invalid).
    if (countedRows == 0) return null

    val netPaise = try {
        Math.subtractExact(assetsPaise, liabilitiesPaise)
    } catch (_: ArithmeticException) {
        return null
    }
    if (!isSafeInteger(netPaise)) return null

    return NetWorthResult(assetsPaise, liabilitiesPaise, netPaise, unknownPaise, partial, countedRows)
}

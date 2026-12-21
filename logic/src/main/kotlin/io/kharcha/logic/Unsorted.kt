package io.kharcha.logic

/**
 * Port of `src/utils/unsorted.ts`: the queue behind the categorize walk.
 *
 * [isUnsortedTx] lives in `LedgerFilter.kt` because the ledger's Unsorted chip
 * already uses it; this file only adds the queue selection.
 */

/**
 * Unsorted expenses, oldest first. The input is not mutated and ties keep
 * their input order (JS `Array.prototype.sort` is stable). A missing
 * timestamp sorts as 0, the same convention as [sortTransactions].
 */
fun selectUnsortedQueue(transactions: List<FilterableTransaction>): List<FilterableTransaction> =
    transactions.filter(::isUnsortedTx).sortedBy { it.timestampMs ?: 0L }

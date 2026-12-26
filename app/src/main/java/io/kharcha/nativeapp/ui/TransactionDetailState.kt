package io.kharcha.nativeapp.ui

import io.kharcha.data.ExchangeRates
import io.kharcha.data.ReceiptRef
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.isValidAmountPaise
import io.kharcha.logic.FilteredTotals
import io.kharcha.logic.Money
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

/**
 * Pure rules for the transaction detail screen and the exchange-converted
 * ledger totals line. No Compose imports, so every rule here is JVM-testable.
 *
 * The detail screen only reports what the row already holds: it never derives
 * a category, account or amount the repository did not store. Missing fields
 * get an explicit placeholder instead of an empty value.
 */

/** One read-only detail line: a label and its already-formatted value. */
data class TransactionDetailField(val label: String, val value: String)

/** Actions the detail screen can offer; order here is display order. */
enum class TransactionDetailAction { EDIT, DUPLICATE, DELETE }

/** Stealth-aware signed amount, matching the ledger row's expense/income sign. */
fun detailAmountText(amountPaise: Long, isIncome: Boolean, stealth: Boolean): String {
    if (stealth) return "•••••"
    val signed = if (isIncome) amountPaise else -amountPaise
    return Money.formatPaise(signed, showPlus = isIncome)
}

/**
 * Bank plus masked account digits ("HDFC ••1234"). Either part may be
 * missing; with neither the row says so instead of rendering a stray dot.
 */
fun detailAccountLabel(bankName: String?, accountMask: String?): String {
    val bank = bankName?.trim().orEmpty()
    val mask = accountMask?.trim().orEmpty()
    return when {
        bank.isNotEmpty() && mask.isNotEmpty() -> "$bank ••$mask"
        bank.isNotEmpty() -> bank
        mask.isNotEmpty() -> "••$mask"
        else -> "No account"
    }
}

/** Transaction timestamp as "dd MMM yyyy, hh:mm a"; the zone is injectable for tests. */
fun detailDateLabel(
    timestampMs: Long,
    timeZone: TimeZone = TimeZone.getDefault(),
): String =
    SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.forLanguageTag("en-IN"))
        .apply { this.timeZone = timeZone }
        .format(Date(timestampMs))

/** The read view's field list, in display order, with honest placeholders. */
fun transactionDetailFields(
    tx: StoredTransaction,
    stealth: Boolean,
    timeZone: TimeZone = TimeZone.getDefault(),
): List<TransactionDetailField> {
    val note = tx.note?.trim().takeUnless { it.isNullOrEmpty() } ?: "No note"
    return listOf(
        TransactionDetailField("Amount", detailAmountText(tx.amountPaise, tx.isIncome, stealth)),
        TransactionDetailField("Merchant", tx.merchant.trim().ifEmpty { "Unknown merchant" }),
        TransactionDetailField("Category", tx.category.trim().ifEmpty { "Uncategorized" }),
        TransactionDetailField("Account", detailAccountLabel(tx.bankName, tx.accountMask)),
        TransactionDetailField("Date", detailDateLabel(tx.timestampMs, timeZone)),
        TransactionDetailField("Note", note),
    )
}

/** Short receipt line for the read view; null when the row has no receipt. */
fun receiptPresenceLabel(receipt: ReceiptRef?): String? =
    receipt?.let { "Receipt attached · ${it.mime}" }

/** Actions to show, in stable order, from what the screen/repository can do. */
fun availableDetailActions(
    canEdit: Boolean,
    canDuplicate: Boolean,
    canDelete: Boolean,
): List<TransactionDetailAction> = buildList {
    if (canEdit) add(TransactionDetailAction.EDIT)
    if (canDuplicate) add(TransactionDetailAction.DUPLICATE)
    if (canDelete) add(TransactionDetailAction.DELETE)
}

/**
 * Duplicate guard. The insert seam accepts a whole row and assigns a new id,
 * but a zero/negative or soft-deleted row is not worth copying, and an amount
 * outside the JS-safe range would not survive the round trip.
 */
fun canDuplicateTransaction(tx: StoredTransaction): Boolean =
    !tx.isDeleted && isValidAmountPaise(tx.amountPaise)

/**
 * Copy for [io.kharcha.engine.api.KharchaRepository.insertTransactions]: the id
 * is cleared so the repository assigns a fresh one. Everything else (including
 * the content hash) is kept; the DB's own collision retry disambiguates the
 * hash, so this never invents a hash scheme of its own. The receipt is keyed by
 * transaction id, so the copy starts without one.
 */
fun duplicateRow(tx: StoredTransaction): StoredTransaction =
    tx.copy(id = 0L, isDeleted = false)

/**
 * The ledger totals line re-expressed in the exchange base currency.
 *
 * Conversion happens on the AGGREGATE figures once (see [convertLedgerTotals]),
 * never row by row, so rounding drift cannot accumulate. Ledger rows are INR
 * today, hence [fromCurrency] defaults to INR. With default rates this prints
 * exactly the same line as [ledgerTotalsLabel]; stealth hides every figure.
 */
fun convertedTotalsLabel(
    totals: FilteredTotals,
    rates: ExchangeRates,
    stealth: Boolean,
    fromCurrency: String = "INR",
): String {
    if (stealth) return "Spent •••• · Income +•••• · Net ••••"
    val converted = convertLedgerTotals(totals, fromCurrency, rates)
    return "Spent ${formatInBase(converted.spentPaise, converted.base)} · " +
        "Income +${formatInBase(converted.incomePaise, converted.base)} · " +
        "Net ${formatInBase(converted.netPaise, converted.base, showPlus = true)}"
}

/**
 * Money.formatPaise always prefixes ₹, which is only right for an INR base.
 * For any other base the symbol is dropped and the currency code is written
 * instead, with the sign kept in front ("-USD 12.50").
 */
private fun formatInBase(paise: Long, base: String, showPlus: Boolean = false): String {
    if (base == "INR") return Money.formatPaise(paise, showPlus)
    val plain = Money.formatPaise(abs(paise)).removePrefix("₹")
    val sign = when {
        paise < 0L -> "-"
        showPlus && paise > 0L -> "+"
        else -> ""
    }
    return "$sign$base $plain"
}

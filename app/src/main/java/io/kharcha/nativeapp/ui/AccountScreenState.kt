package io.kharcha.nativeapp.ui

import io.kharcha.data.AccountRow
import io.kharcha.data.AccountType
import io.kharcha.data.sanitizeAccounts
import io.kharcha.engine.StoredCardBill
import io.kharcha.engine.StoredTransaction
import io.kharcha.logic.AccountBalance
import io.kharcha.logic.AccountHintTx
import io.kharcha.logic.AccountIdentityInput
import io.kharcha.logic.AccountKey
import io.kharcha.logic.AccountMergeTarget
import io.kharcha.logic.BalanceTxLike
import io.kharcha.logic.Money
import io.kharcha.logic.NetWorthRow
import io.kharcha.logic.computeNetWorth
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure helpers for the accounts screens: key resolution/preview, input
 * validation, balance formatting and history grouping. All identity work
 * goes through [AccountKey]; all money through [Money]. No Compose imports
 * so every rule here is JVM-unit-testable.
 */

data class AccountListRow(
    val key: String,
    val label: String,
    val mask: String,
    val balancePaise: Long?,
    val txCount: Int,
    val lastSeenMs: Long,
    val isCard: Boolean,
    /** Stored account-slice metadata; null for rows derived from transactions only. */
    val type: AccountType? = null,
    val active: Boolean = true,
    val inferred: Boolean = false,
    /** True when this row's identity/type came from the persisted account store. */
    val stored: Boolean = false,
) {
    val currency: String get() = "INR"
}

data class AccountHistoryRow(
    val id: Long,
    val merchant: String,
    val category: String,
    val amountPaise: Long,
    val isIncome: Boolean,
    val isTransfer: Boolean,
    val timestampMs: Long,
)

data class AccountHistoryGroup(val dayLabel: String, val rows: List<AccountHistoryRow>)

/** Canonical display label for a key: parsed bank prettified, else 'Account'. Never raw. */
fun resolveAccountLabel(key: String?): String {
    val parsed = AccountKey.parseAccountKey(key) ?: return "Account"
    return prettifyBankName(parsed.bank).ifEmpty { "Account" }
}

fun resolveAccountMask(key: String?): String = AccountKey.parseAccountKey(key)?.mask.orEmpty()

private val BANK_ACRONYMS = setOf("HDFC", "ICICI", "SBI", "UPI", "HSBC", "IDFC", "PNB", "BOB")

/** Title-case each word's first letter while preserving uppercase bank acronyms. */
fun prettifyBankName(name: String): String =
    name.trim()
        .split(Regex("\\s+"))
        .filter { it.isNotEmpty() }
        .joinToString(" ") { word ->
            val upper = word.uppercase(Locale.ROOT)
            if (upper in BANK_ACRONYMS) upper else word[0].uppercaseChar() + word.substring(1)
        }

private fun percentDecode(input: String): String? {
    val bytes = ByteArrayOutputStream()
    var i = 0
    while (i < input.length) {
        val c = input[i]
        if (c == '%') {
            if (i + 2 >= input.length) return null
            val code = input.substring(i + 1, i + 3).toIntOrNull(16) ?: return null
            bytes.write(code)
            i += 3
        } else {
            bytes.write(c.toString().toByteArray(Charsets.UTF_8))
            i++
        }
    }
    return bytes.toString(Charsets.UTF_8.name())
}

/**
 * Canonical key from a route param. Mirrors the JS screen: candidates are
 * the raw value, one decode, then a second decode; the first candidate that
 * parses and re-canonicalizes wins, so an already-canonical key containing
 * literal `%25`/`%7C` is never blindly decoded again. Null when nothing
 * parses at any level.
 */
fun resolveCanonicalAccountKey(raw: String?): String? {
    val first = raw ?: return null
    if (first.isBlank()) return null
    val candidates = LinkedHashSet<String>()
    candidates.add(first)
    var current = first
    repeat(2) {
        val decoded = percentDecode(current) ?: return@repeat
        if (decoded == current) return@repeat
        candidates.add(decoded)
        current = decoded
    }
    for (candidate in candidates) {
        val parsed = AccountKey.parseAccountKey(candidate) ?: continue
        val canonical = AccountKey.accountKeyFor(AccountIdentityInput(parsed.bank, parsed.mask))
        if (canonical != null) return canonical
    }
    return null
}

fun balanceTxLike(tx: StoredTransaction): BalanceTxLike = BalanceTxLike(
    id = tx.id,
    amountPaise = tx.amountPaise,
    isIncome = tx.isIncome,
    category = tx.category,
    timestampMs = tx.timestampMs,
    isDeleted = tx.isDeleted,
    bankName = tx.bankName,
    accountMask = tx.accountMask,
    balancePaise = tx.balancePaise,
    paymentMethod = tx.paymentMethod,
)

/**
 * Account list derived from the only account-shaped sources the repository
 * exposes: live transactions (identity + derived balance) and card bills
 * (identity only). Sorted by display label, then key.
 */
fun accountListRows(
    txs: List<StoredTransaction>,
    cardBills: List<StoredCardBill> = emptyList(),
    nowMs: Long,
    storedAccounts: List<AccountRow> = emptyList(),
): List<AccountListRow> {
    val balances = AccountBalance.derivedBalancesByAccount(txs.map(::balanceTxLike), nowMs)
    val hints = AccountKey.accountHintsFromTxs(
        txs.map {
            AccountHintTx(
                bank = it.bankName,
                mask = it.accountMask,
                timestampMs = it.timestampMs,
                isDeleted = it.isDeleted,
            )
        },
    )
    val rows = LinkedHashMap<String, AccountListRow>()
    for (hint in hints) {
        rows[hint.key] = AccountListRow(
            key = hint.key,
            label = prettifyBankName(hint.bank).ifEmpty { "Account" },
            mask = hint.mask,
            balancePaise = balances[hint.key],
            txCount = hint.txCount,
            lastSeenMs = hint.lastSeenMs,
            isCard = false,
        )
    }
    for (bill in cardBills) {
        val key = AccountKey.accountKeyFor(AccountIdentityInput(bill.bankName, bill.accountMask)) ?: continue
        if (rows.containsKey(key)) continue
        rows[key] = AccountListRow(
            key = key,
            label = prettifyBankName(bill.bankName.orEmpty()).ifEmpty { "Card" },
            mask = AccountKey.normalizeMask(bill.accountMask),
            balancePaise = balances[key],
            txCount = 0,
            lastSeenMs = bill.receivedMs,
            isCard = true,
        )
    }
    return rows.values.sortedWith(
        compareBy({ it.label.lowercase(Locale.ROOT) }, { it.key }),
    ).let { derived ->
        if (storedAccounts.isEmpty()) derived else mergeStoredAccountRows(storedAccounts, derived)
    }
}

fun totalBalancePaise(rows: List<AccountListRow>): Long = rows.mapNotNull { it.balancePaise }.sum()

fun formatAccountBalance(paise: Long?, stealth: Boolean = false): String = when {
    stealth -> "•••••"
    paise == null -> "No balance"
    else -> Money.formatPaise(paise)
}

/** Newest first, matching the JS history sort (timestamp, then id). */
fun accountHistory(txs: List<StoredTransaction>, key: String): List<AccountHistoryRow> {
    val canonical = resolveCanonicalAccountKey(key) ?: return emptyList()
    return txs.asSequence()
        .filter { !it.isDeleted && AccountBalance.accountKeyOf(balanceTxLike(it)) == canonical }
        .sortedWith(compareByDescending<StoredTransaction> { it.timestampMs }.thenByDescending { it.id })
        .map { tx ->
            AccountHistoryRow(
                id = tx.id,
                merchant = tx.merchant,
                category = tx.category,
                amountPaise = tx.amountPaise,
                isIncome = tx.isIncome,
                isTransfer = isTransfer(tx),
                timestampMs = tx.timestampMs,
            )
        }
        .toList()
}

fun isTransfer(tx: StoredTransaction): Boolean = tx.category == "Transfer" || tx.paymentMethod == "TRANSFER"

fun groupHistoryByDay(
    rows: List<AccountHistoryRow>,
    nowMs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): List<AccountHistoryGroup> {
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val byDay = LinkedHashMap<LocalDate, MutableList<AccountHistoryRow>>()
    for (row in rows) {
        val day = Instant.ofEpochMilli(row.timestampMs).atZone(zone).toLocalDate()
        byDay.getOrPut(day) { mutableListOf() }.add(row)
    }
    return byDay.entries
        .sortedByDescending { it.key }
        .map { (day, list) -> AccountHistoryGroup(dayLabel(day, today), list.toList()) }
}

internal fun dayLabel(day: LocalDate, today: LocalDate): String = when (day) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> day.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("en-IN")))
}

fun historyAmountText(row: AccountHistoryRow, stealth: Boolean = false): String = when {
    stealth -> "•••••"
    row.isTransfer -> Money.formatPaise(row.amountPaise)
    row.isIncome -> Money.formatPaise(row.amountPaise, showPlus = true)
    else -> Money.formatPaise(-row.amountPaise)
}

enum class AccountInputError(val message: String) {
    EMPTY("Add a bank name or last digits"),
    DUPLICATE("This account already exists"),
}

/** Canonical key preview for the add sheet (null until bank or mask is usable). */
fun accountKeyPreview(bank: String, mask: String): String? =
    AccountKey.accountKeyFor(AccountIdentityInput(bank, mask))

fun validateAccountInput(bank: String, mask: String, existingKeys: Set<String>): AccountInputError? {
    val key = accountKeyPreview(bank, mask) ?: return AccountInputError.EMPTY
    if (key in existingKeys) return AccountInputError.DUPLICATE
    return null
}

/** Digits only, keeping the last four (mirrors normalizeMask on every keystroke). */
fun maskInput(raw: String): String = AccountKey.normalizeMask(raw)

sealed interface StatementDayParse {
    data class Ok(val value: Int?) : StatementDayParse
    data object Invalid : StatementDayParse
}

/** Empty = unset; otherwise a whole day in 1..28. */
fun parseStatementDayInput(text: String): StatementDayParse {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return StatementDayParse.Ok(null)
    if (!trimmed.all { it in '0'..'9' }) return StatementDayParse.Invalid
    val day = trimmed.toIntOrNull() ?: return StatementDayParse.Invalid
    if (day !in 1..28) return StatementDayParse.Invalid
    return StatementDayParse.Ok(day)
}

private val BANK_MATCH_SUFFIX_TOKENS = setOf("bank", "limited", "ltd", "co", "company")

/**
 * Compare-only fold for the card-bill bank guard: drops trailing legal/role
 * tokens so 'hdfc' matches 'hdfc bank'. Identity semantics stay strict in
 * [AccountKey]; this is display matching only (same rule as the JS screen).
 */
fun foldBankNameForMatch(normalized: String): String {
    val tokens = normalized.split(' ').filter { it.isNotEmpty() }.toMutableList()
    while (tokens.isNotEmpty() && tokens.last() in BANK_MATCH_SUFFIX_TOKENS) {
        tokens.removeAt(tokens.size - 1)
    }
    return tokens.joinToString(" ")
}

/**
 * Card bills attributable to this account: normalized mask must match and,
 * when both sides name a bank, the folded banks must agree. Bills without a
 * mask (or a mask-only account) cannot be attributed.
 */
fun matchingCardBills(bills: List<StoredCardBill>, accountKey: String): List<StoredCardBill> {
    val parsed = AccountKey.parseAccountKey(accountKey) ?: return emptyList()
    val mask = AccountKey.normalizeMask(parsed.mask)
    if (mask.isEmpty()) return emptyList()
    val bank = foldBankNameForMatch(AccountKey.normalizeBankName(parsed.bank))
    return bills
        .filter { bill ->
            val billBank = foldBankNameForMatch(AccountKey.normalizeBankName(bill.bankName))
            AccountKey.normalizeMask(bill.accountMask) == mask &&
                (bank.isEmpty() || billBank.isEmpty() || billBank == bank)
        }
        .sortedWith(compareByDescending<StoredCardBill> { it.receivedMs }.thenByDescending { it.id })
}

// ---- Persisted account slice (JS useKharchaStore `accounts`) ----

/** Mirrors the JS sanitizer's row cap. */
const val ACCOUNT_ROWS_MAX: Int = 100

/** One display identity resolved for a canonical key (JS resolveAccountDisplay). */
data class AccountDisplay(val label: String, val mask: String, val hasBank: Boolean)

/**
 * One display-identity path for a canonical account key: the stored row
 * matched by key wins, else the parsed key's bank prettified. Mask-only keys
 * show a type fallback, and unparseable keys never render raw.
 */
fun resolveAccountDisplay(key: String?, row: AccountRow?): AccountDisplay {
    val parsed = AccountKey.parseAccountKey(key)
    val bankRaw = row?.bankName?.trim().orEmpty().ifEmpty { parsed?.bank.orEmpty() }
    val mask = row?.accountMask?.trim().orEmpty().ifEmpty { parsed?.mask.orEmpty() }
    return when {
        bankRaw.isNotEmpty() -> AccountDisplay(prettifyBankName(bankRaw), mask, true)
        mask.isNotEmpty() -> AccountDisplay(
            if (row?.type == AccountType.CARD) "Card" else "Account",
            mask,
            false,
        )
        else -> AccountDisplay("Account", "", false)
    }
}

/** Type-badge copy; an unknown type reads as the action the user still owes. */
fun typeBadgeLabel(type: AccountType?): String = when (type) {
    AccountType.BANK -> "Bank"
    AccountType.CARD -> "Card"
    AccountType.LOAN -> "Loan"
    AccountType.WALLET -> "Wallet"
    else -> "Add type"
}

/** List-row badge: stored rows show their typed label, derived rows keep bank/card. */
fun accountBadgeLabel(row: AccountListRow): String =
    if (row.stored) typeBadgeLabel(row.type) else if (row.isCard) "Card" else "Bank"

/** JS list order: active first, then display label, then key. */
fun sortAccountListRows(rows: List<AccountListRow>): List<AccountListRow> =
    rows.sortedWith(
        compareBy<AccountListRow> { !it.active }
            .thenBy { it.label.lowercase(Locale.ROOT) }
            .thenBy { it.key },
    )

/**
 * Join the persisted account slice onto the transaction-derived rows. Stored
 * rows win by canonical key (their type/active/inferred metadata replaces the
 * derived guess); keys only found in transactions are previewed as inferred
 * unknown rows, exactly the JS backfill shape, without being persisted until
 * the user types them. An empty slice returns the derived rows unchanged.
 */
fun mergeStoredAccountRows(
    stored: List<AccountRow>,
    derived: List<AccountListRow>,
): List<AccountListRow> {
    if (stored.isEmpty()) return sortAccountListRows(derived)
    val derivedByKey = derived.associateBy { it.key }
    val merged = LinkedHashMap<String, AccountListRow>()
    for (row in stored) {
        val base = derivedByKey[row.key]
        val display = resolveAccountDisplay(row.key, row)
        merged[row.key] = AccountListRow(
            key = row.key,
            label = display.label,
            mask = display.mask,
            balancePaise = base?.balancePaise,
            txCount = base?.txCount ?: 0,
            lastSeenMs = base?.lastSeenMs ?: 0L,
            isCard = row.type == AccountType.CARD || row.type == AccountType.LOAN,
            type = row.type,
            active = row.active,
            inferred = row.inferred,
            stored = true,
        )
    }
    for (row in derived) {
        if (merged.containsKey(row.key)) continue
        merged[row.key] = row.copy(
            type = AccountType.UNKNOWN,
            inferred = true,
            active = true,
            stored = false,
        )
    }
    return sortAccountListRows(merged.values.toList())
}

/** Canonical `bank|mask` identity for a raw key (JS store canonicalAccountKey). */
fun canonicalAccountIdentityKey(key: String?): String? {
    val parsed = AccountKey.parseAccountKey(key) ?: return null
    return AccountKey.accountKeyFor(AccountIdentityInput(parsed.bank, parsed.mask))
}

/**
 * Patch for an account row. [setCreditLimit]/[setStatementDay] distinguish
 * "clear this field" from "leave it alone" (the JS `undefined` vs `null`).
 */
data class AccountUpsert(
    val key: String,
    val type: AccountType? = null,
    val creditLimitPaise: Long? = null,
    val statementDay: Long? = null,
    val active: Boolean? = null,
    val setCreditLimit: Boolean = false,
    val setStatementDay: Boolean = false,
)

/**
 * Add or edit one account row (JS upsertAccountRow): the key is canonicalized,
 * a new row is capped at [ACCOUNT_ROWS_MAX], a manual type/limit edit clears
 * `inferred`, and the candidate re-enters the sanitizer so invalid metadata is
 * dropped instead of persisted.
 */
fun upsertAccountRow(
    rows: List<AccountRow>,
    input: AccountUpsert,
    nowMs: Long = System.currentTimeMillis(),
): List<AccountRow> {
    val key = canonicalAccountIdentityKey(input.key) ?: return rows
    val parsed = AccountKey.parseAccountKey(key) ?: return rows
    val existing = rows.firstOrNull { it.key == key }
    if (existing == null && rows.size >= ACCOUNT_ROWS_MAX) return rows
    val manualContent = input.type != null || input.setCreditLimit
    val candidate = if (existing != null) {
        existing.copy(
            type = input.type ?: existing.type,
            creditLimitPaise = if (input.setCreditLimit) input.creditLimitPaise else existing.creditLimitPaise,
            statementDay = if (input.setStatementDay) input.statementDay else existing.statementDay,
            active = input.active ?: existing.active,
            inferred = if (manualContent) false else existing.inferred,
        )
    } else {
        AccountRow(
            key = key,
            bankName = parsed.bank,
            accountMask = parsed.mask,
            type = input.type ?: AccountType.UNKNOWN,
            inferred = false,
            creditLimitPaise = input.creditLimitPaise,
            statementDay = input.statementDay,
            createdAtMs = nowMs,
            active = input.active ?: true,
        )
    }
    val clean = sanitizeAccounts(listOf(candidate)).firstOrNull() ?: return rows
    return if (existing != null) rows.map { if (it.key == key) clean else it } else rows + clean
}

/** Hard-delete one row by canonical key (JS removeAccountRow). */
fun removeAccountRow(rows: List<AccountRow>, key: String?): List<AccountRow> {
    val canonical = canonicalAccountIdentityKey(key) ?: return rows
    return rows.filterNot { it.key == canonical }
}

data class AccountRowsMerge(val rows: List<AccountRow>, val changedCount: Int)

/**
 * Reconcile the account slice for a merge (JS mergeAccounts' accounts patch):
 * drop the source row and either refresh the target's identity or append an
 * unknown target row, capped at [ACCOUNT_ROWS_MAX]. A user-confirmed merge is
 * manual, so the target stops being inferred. Transactions are not re-keyed
 * here: the repository seam cannot rewrite a transaction's bank/mask.
 */
fun mergeAccountRows(
    rows: List<AccountRow>,
    fromKey: String?,
    to: AccountMergeTarget?,
    nowMs: Long = System.currentTimeMillis(),
): AccountRowsMerge {
    val target = to ?: return AccountRowsMerge(rows, 0)
    val targetKey = AccountKey.accountKeyFor(AccountIdentityInput(target.bankName, target.accountMask))
        ?: return AccountRowsMerge(rows, 0)
    val fromCanonical = canonicalAccountIdentityKey(fromKey) ?: fromKey ?: return AccountRowsMerge(rows, 0)
    if (fromCanonical == targetKey) return AccountRowsMerge(rows, 0)
    val parsedTarget = AccountKey.parseAccountKey(targetKey) ?: return AccountRowsMerge(rows, 0)
    val withoutSource = rows.filterNot { it.key == fromCanonical }
    val targetExisting = withoutSource.firstOrNull { it.key == targetKey }
    val next = when {
        targetExisting != null -> withoutSource.map { row ->
            if (row.key != targetKey) {
                row
            } else {
                row.copy(
                    bankName = target.bankName ?: row.bankName,
                    accountMask = target.accountMask ?: row.accountMask,
                    inferred = false,
                )
            }
        }
        withoutSource.size >= ACCOUNT_ROWS_MAX -> withoutSource
        else -> withoutSource + AccountRow(
            key = targetKey,
            bankName = parsedTarget.bank,
            accountMask = parsedTarget.mask,
            type = AccountType.UNKNOWN,
            inferred = false,
            creditLimitPaise = null,
            statementDay = null,
            createdAtMs = nowMs,
            active = true,
        )
    }
    if (next == rows) return AccountRowsMerge(rows, 0)
    val changed = (if (rows.any { it.key == fromCanonical }) 1 else 0) +
        (if (targetExisting == null && next.size > withoutSource.size) 1 else 0)
    return AccountRowsMerge(next, changed.coerceAtLeast(1))
}

/** JS AccountRow wire shape (persisted field names, sanitizer input). */
fun accountToWire(row: AccountRow): Map<String, Any?> = linkedMapOf(
    "key" to row.key,
    "bankName" to row.bankName,
    "accountMask" to row.accountMask,
    "type" to row.type.wire,
    "inferred" to row.inferred,
    "creditLimitPaise" to row.creditLimitPaise,
    "statementDay" to row.statementDay,
    "createdAtMs" to row.createdAtMs,
    "active" to row.active,
)

/** Decode wire rows through the ported sanitizer: corrupt entries fall away. */
fun accountsFromWire(rows: List<Any?>): List<AccountRow> = sanitizeAccounts(rows)

/** Net worth rows from list rows, keeping stored types and the active flag. */
fun netWorthRowsFor(rows: List<AccountListRow>): List<NetWorthRow> =
    rows.map { row ->
        NetWorthRow(
            key = row.key,
            type = row.type?.wire ?: if (row.isCard) "card" else "bank",
            derivedBalancePaise = row.balancePaise,
            active = row.active,
        )
    }

/** Per-currency net worth for list rows (stored types included). */
fun netWorthSummariesFor(rows: List<AccountListRow>): List<NetWorthCurrencySummary> =
    rows.groupBy { it.currency }.toSortedMap().mapNotNull { (currency, group) ->
        computeNetWorth(netWorthRowsFor(group))?.let { result ->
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

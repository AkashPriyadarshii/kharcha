package io.kharcha.nativeapp.ui

import io.kharcha.engine.StoredCardBill
import io.kharcha.logic.AccountIdentityInput
import io.kharcha.logic.AccountKey
import io.kharcha.logic.Money
import io.kharcha.logic.TrackedBill
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Default look-ahead when no commitment is due inside the horizon. */
const val PULSE_DECISION_HORIZON_DAYS: Long = 14L

private val DECISION_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

enum class CommitmentKind { BILL, CARD }

/** One subtracted commitment, with its own due date and overdue flag. */
data class CommitmentLine(
    val label: String,
    val amountPaise: Long,
    val dueMs: Long,
    val dueLabel: String,
    val overdue: Boolean,
    val kind: CommitmentKind,
)

enum class CommittedMoneyStatus { OK, INCOMPLETE, OVERCOMMITTED, NO_DATA }

/**
 * "Free on ledger until the next commitment": derived account balances minus
 * upcoming bills and card dues, with every input exposed for inspection.
 * No bank-feed claim, no hidden assumptions: [isEstimate] is true whenever any
 * account lacks a derived balance, and [freePaise] is null when none exist.
 */
data class CommittedMoneySummary(
    val freePaise: Long?,
    val asOfMs: Long,
    val horizonEndMs: Long,
    val horizonLabel: String,
    val knownBalancePaise: Long,
    val commitments: List<CommitmentLine>,
    val committedTotalPaise: Long,
    val unknownBalanceCount: Int,
    val isEstimate: Boolean,
    val status: CommittedMoneyStatus,
) {
    val shortfallPaise: Long get() = freePaise?.let { (-it).coerceAtLeast(0L) } ?: 0L
    val billCount: Int get() = commitments.count { it.kind == CommitmentKind.BILL }
    val cardCount: Int get() = commitments.count { it.kind == CommitmentKind.CARD }
    val hasDerivation: Boolean get() = commitments.isNotEmpty()
}

private data class CommitmentCandidate(
    val dueDate: LocalDate,
    val line: CommitmentLine,
)

/**
 * Pure derivation from data already on the device: [accounts] comes from
 * [accountListRows], [bills] from PlanStore, [cardBills] from the repository.
 * Card statements are skipped when a tracked bill already matches the same
 * account + amount + due day; distinct bills sharing those fields are kept.
 */
fun buildCommittedMoneySummary(
    accounts: List<AccountListRow>,
    bills: List<TrackedBill>,
    cardBills: List<StoredCardBill>,
    nowMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
    horizonDays: Long = PULSE_DECISION_HORIZON_DAYS,
): CommittedMoneySummary {
    val safeDays = horizonDays.coerceIn(1L, 3660L)
    val zone = zoneId
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val maxHorizonDate = today.plusDays(safeDays)

    val knownBalances = accounts.mapNotNull { it.balancePaise }
    val unknownBalanceCount = accounts.size - knownBalances.size
    val knownBalancePaise = knownBalances.sum()

    val dueDateOf: (Long) -> LocalDate = { ms ->
        Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    }

    val candidates = mutableListOf<CommitmentCandidate>()
    val billDedupKeys = HashSet<String>()

    for (bill in bills) {
        if (!bill.active || bill.amountPaise <= 0L) continue
        val dueDate = dueDateOf(bill.nextDueMs)
        if (dueDate > maxHorizonDate) continue
        val account = bill.fundingAccountKey?.let { resolveCanonicalAccountKey(it) } ?: "bill:${bill.id}"
        val label = bill.merchant.ifBlank { "Bill" }
        billDedupKeys.add("$account|${bill.amountPaise}|$dueDate")
        candidates.add(
            CommitmentCandidate(
                dueDate = dueDate,
                line = CommitmentLine(
                    label = label,
                    amountPaise = bill.amountPaise,
                    dueMs = bill.nextDueMs,
                    dueLabel = dueDate.format(DECISION_DATE_FORMAT),
                    overdue = dueDate < today,
                    kind = CommitmentKind.BILL,
                ),
            ),
        )
    }

    for (card in cardBills) {
        val amountPaise = card.totalDuePaise
        val dueMs = card.dueMs
        if (amountPaise == null || amountPaise <= 0L || dueMs == null) continue
        val dueDate = dueDateOf(dueMs)
        if (dueDate > maxHorizonDate) continue
        val account = AccountKey.accountKeyFor(
            AccountIdentityInput(card.bankName, card.accountMask),
        ) ?: "card:${card.id}"
        if ("$account|$amountPaise|$dueDate" in billDedupKeys) continue
        val issuer = prettifyBankName(card.bankName.orEmpty())
        val label = if (issuer.isEmpty()) "Card bill" else "Card bill · $issuer"
        candidates.add(
            CommitmentCandidate(
                dueDate = dueDate,
                line = CommitmentLine(
                    label = label,
                    amountPaise = amountPaise,
                    dueMs = dueMs,
                    dueLabel = dueDate.format(DECISION_DATE_FORMAT),
                    overdue = dueDate < today,
                    kind = CommitmentKind.CARD,
                ),
            ),
        )
    }

    val upcoming = candidates.filter { !it.line.overdue && it.dueDate <= maxHorizonDate }
    val horizonDate = upcoming.minOfOrNull { it.dueDate } ?: maxHorizonDate
    val horizonEndMs = horizonDate.atStartOfDay(zone).toInstant().toEpochMilli()
    val horizonLabel = if (horizonDate < maxHorizonDate) {
        "until ${horizonDate.format(DECISION_DATE_FORMAT)}"
    } else {
        "next $safeDays days"
    }

    // All overdue lines plus everything due on the horizon date (or inside the
    // fallback window); sorted oldest due first, then by label.
    val commitments = candidates
        .filter { it.dueDate <= horizonDate }
        .map { it.line }
        .sortedWith(compareBy<CommitmentLine> { it.dueMs }.thenBy { it.label.lowercase(Locale.ROOT) })
    val committedTotalPaise = commitments.sumOf { it.amountPaise }

    val isEstimate = unknownBalanceCount > 0
    val status = when {
        knownBalances.isEmpty() -> CommittedMoneyStatus.NO_DATA
        knownBalancePaise - committedTotalPaise < 0L -> CommittedMoneyStatus.OVERCOMMITTED
        isEstimate -> CommittedMoneyStatus.INCOMPLETE
        else -> CommittedMoneyStatus.OK
    }
    return CommittedMoneySummary(
        freePaise = if (status == CommittedMoneyStatus.NO_DATA) null else knownBalancePaise - committedTotalPaise,
        asOfMs = nowMs,
        horizonEndMs = horizonEndMs,
        horizonLabel = horizonLabel,
        knownBalancePaise = knownBalancePaise,
        commitments = commitments,
        committedTotalPaise = committedTotalPaise,
        unknownBalanceCount = unknownBalanceCount,
        isEstimate = isEstimate,
        status = status,
    )
}

/** Plain-language commitment tally for the hero subline. */
fun committedMoneySubline(summary: CommittedMoneySummary): String = when {
    summary.status == CommittedMoneyStatus.NO_DATA -> "No account balance yet"
    summary.freePaise != null && summary.freePaise < 0L ->
        "${Money.formatPaise(summary.shortfallPaise)} short of commitments"
    !summary.hasDerivation -> "No bills due in this window"
    else -> buildString {
        if (summary.billCount > 0) {
            append("${summary.billCount} bill${if (summary.billCount == 1) "" else "s"}")
        }
        if (summary.billCount > 0 && summary.cardCount > 0) append(" and ")
        if (summary.cardCount > 0) {
            append("${summary.cardCount} card due${if (summary.cardCount == 1) "" else "s"}")
        }
        append(" set aside")
    }
}

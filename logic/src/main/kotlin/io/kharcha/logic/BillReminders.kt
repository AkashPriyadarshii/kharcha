package io.kharcha.logic

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.floor

enum class BillReminderKind(val wire: String) { BILL("bill"), CARD_DUE("card_due") }

data class BillReminderTxLike(
    val id: Any? = null,
    val merchant: String,
    val amountPaise: Long,
    val isIncome: Boolean,
    val category: String,
    val timestampMs: Long,
    val isDeleted: Boolean? = null,
    val paymentMethod: String? = null,
    val note: String? = null,
    val bankName: String? = null,
    val accountMask: String? = null,
)

/** Engine CardBill row shape consumed by the reminder scheduler. */
data class CardBillRow(
    val id: Long? = null,
    val sender: String? = null,
    val bankName: String? = null,
    val accountMask: String? = null,
    val totalDuePaise: Long? = null,
    val minDuePaise: Long? = null,
    val dueMs: Long? = null,
    val receivedMs: Long? = null,
)

data class BillReminderIntent(
    val id: String,
    val kind: BillReminderKind,
    val billKey: String,
    val merchant: String,
    val title: String,
    val body: String,
    val amountPaise: Long?,
    val minDuePaise: Long?,
    val totalDuePaise: Long?,
    val paidSincePaise: Long?,
    val dueMs: Long,
    val dueDateKey: String,
    val fireAtMs: Long,
    val leadDays: Int?,
    val overdue: Boolean,
    val daysOverdue: Long,
)

data class BillReminderInput(
    val nowMs: Long? = null,
    val trackedBills: List<TrackedBill?>? = null,
    val cardBills: List<CardBillRow?>? = null,
    val transactions: List<BillReminderTxLike?>? = null,
    val accountKeyOf: ((BillReminderTxLike) -> String?)? = null,
    val horizonDays: Double? = null,
)

object BillReminders {
    private const val DAY_MS: Long = 86_400_000L
    private val LEADS = listOf(3, 1, 0)
    private const val DEFAULT_HORIZON_DAYS = 30
    private const val MAX_HORIZON_DAYS = 365
    private const val MAX_TRACKED = 200
    private const val MAX_CARDS = 200
    private val zone: ZoneId get() = ZoneId.systemDefault()

    private fun cmpStr(a: String, b: String): Int = if (a < b) -1 else if (a > b) 1 else 0

    private fun stableHash8(raw: String): String {
        var hash = 0x811c9dc5u
        for (c in raw) {
            hash = hash xor c.code.toUInt()
            hash *= 0x01000193u
        }
        return hash.toString(16).padStart(8, '0')
    }

    private fun reminderId(kind: BillReminderKind, billKey: String, dueDateKey: String, leadDays: Int?): String {
        val slot = leadDays?.toString() ?: "overdue"
        return "br-${stableHash8("v1|${kind.wire}|$billKey|$dueDateKey|$slot")}"
    }

    // Extreme ms (JS Invalid Date class): sentinel Long.MIN_VALUE, excluded by window checks.
    private fun localDateTimeSafe(ms: Long): LocalDateTime? {
        if (ms < -8_640_000_000_000_000L || ms > 8_640_000_000_000_000L) return null // JS Date range
        return try {
            LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone)
        } catch (e: RuntimeException) { null }
    }

    private fun localDateTime(ms: Long): LocalDateTime = localDateTimeSafe(ms) ?: LocalDateTime.MIN

    private fun startOfDayMs(ms: Long): Long =
        localDateTimeSafe(ms)?.toLocalDate()?.atStartOfDay(zone)?.toInstant()?.toEpochMilli() ?: Long.MIN_VALUE

    private fun nineAmBeforeMs(dueMs: Long, leadDays: Int): Long =
        localDateTimeSafe(dueMs)?.toLocalDate()?.minusDays(leadDays.toLong())
            ?.atTime(9, 0)?.atZone(zone)?.toInstant()?.toEpochMilli() ?: Long.MIN_VALUE

    private fun nextNineAmAfterMs(nowMs: Long): Long {
        val today9 = localDateTimeSafe(nowMs)?.toLocalDate()?.atTime(9, 0)?.atZone(zone)?.toInstant()?.toEpochMilli()
            ?: return Long.MIN_VALUE
        return if (today9 > nowMs) today9
        else localDateTime(nowMs).toLocalDate().plusDays(1).atTime(9, 0)
            .atZone(zone).toInstant().toEpochMilli()
    }

    private fun calendarDaysBetween(fromMs: Long, toMs: Long): Long {
        val diff = (startOfDayMs(toMs) - startOfDayMs(fromMs)).toDouble() / DAY_MS.toDouble()
        return floor(diff + 0.5).toLong()
    }

    private fun sanitizeHorizonDays(raw: Double?): Int {
        if (raw == null) return DEFAULT_HORIZON_DAYS
        if (!raw.isFinite() || raw <= 0.0) return DEFAULT_HORIZON_DAYS
        return minOf(MAX_HORIZON_DAYS, maxOf(1, floor(raw).toInt()))
    }

    private fun sanitizePaise(raw: Long?): Long? =
        if (raw != null && raw >= 0L && raw <= JsCompat.MAX_SAFE_LONG) raw else null

    private fun isUsableTrackedBill(bill: TrackedBill?): Boolean {
        if (bill == null) return false
        if (JsCompat.trimJs(bill.id).isEmpty()) return false
        if (JsCompat.trimJs(bill.merchant).isEmpty()) return false
        if (bill.amountPaise <= 0L || bill.amountPaise > JsCompat.MAX_SAFE_LONG) return false
        if (bill.nextDueMs <= 0L) return false
        if (!bill.active) return false
        if (bill.paymentsMade < 0) return false
        if (bill.totalPayments != null && bill.totalPayments < 0) return false
        return true
    }

    private fun toClaimTxs(txs: List<BillReminderTxLike>): List<BillClaimTxLike> = txs.map { tx ->
        BillClaimTxLike(
            id = tx.id?.let { JsCompat.jsStringValue(it) },
            merchant = tx.merchant,
            amountPaise = tx.amountPaise,
            isIncome = tx.isIncome,
            category = tx.category,
            timestampMs = tx.timestampMs,
            isDeleted = if (tx.isDeleted == true) true else null,
        )
    }

    private fun toCardTxs(txs: List<BillReminderTxLike>): List<CardBillTxLike> = txs.map { tx ->
        CardBillTxLike(
            id = tx.id?.let { JsCompat.jsStringValue(it) },
            amountPaise = tx.amountPaise,
            isIncome = tx.isIncome,
            category = tx.category,
            paymentMethod = tx.paymentMethod,
            merchant = tx.merchant,
            note = tx.note,
            timestampMs = tx.timestampMs,
            isDeleted = if (tx.isDeleted == true) true else null,
            bankName = tx.bankName,
            accountMask = tx.accountMask,
        )
    }

    private data class IntentDraft(
        val kind: BillReminderKind,
        val billKey: String,
        val merchant: String,
        val amountPaise: Long?,
        val minDuePaise: Long?,
        val totalDuePaise: Long?,
        val paidSincePaise: Long?,
        val dueMs: Long,
        val fireAtMs: Long,
        val leadDays: Int?,
        val overdue: Boolean,
        val daysOverdue: Long,
        val suffix: String = "",
    )

    private fun leadPhrase(leadDays: Int): String =
        when (leadDays) { 3 -> "in 3 days"; 1 -> "tomorrow"; else -> "today" }

    private fun overduePhrase(days: Long): String = "$days day${if (days == 1L) "" else "s"} overdue"

    private fun buildIntent(draft: IntentDraft): BillReminderIntent {
        val dueDateKey = BillDueDots.dateKeyLocal(draft.dueMs)
        val label = if (draft.suffix.isNotEmpty()) "${draft.merchant}${draft.suffix}" else draft.merchant
        val amountLabel = draft.amountPaise?.let { Money.formatPaise(it) } ?: "amount not in statement"
        var title: String
        var body: String
        if (draft.overdue) {
            title = if (draft.kind == BillReminderKind.BILL) "Bill overdue" else "Card payment overdue"
            body = "$label: $amountLabel was due on $dueDateKey (${overduePhrase(draft.daysOverdue)})."
        } else {
            val lead = draft.leadDays ?: 0
            title = if (draft.kind == BillReminderKind.BILL) "Bill due ${leadPhrase(lead)}"
                else "Card payment due ${leadPhrase(lead)}"
            body = "$label: $amountLabel due on $dueDateKey."
        }
        if (draft.kind == BillReminderKind.CARD_DUE && draft.minDuePaise != null &&
            (draft.totalDuePaise == null || draft.minDuePaise < draft.totalDuePaise)
        ) {
            body += " Minimum due ${Money.formatPaise(draft.minDuePaise)}."
        }
        return BillReminderIntent(
            id = reminderId(draft.kind, draft.billKey, dueDateKey, draft.leadDays),
            kind = draft.kind,
            billKey = draft.billKey,
            merchant = draft.merchant,
            title = title,
            body = body,
            amountPaise = draft.amountPaise,
            minDuePaise = draft.minDuePaise,
            totalDuePaise = draft.totalDuePaise,
            paidSincePaise = draft.paidSincePaise,
            dueMs = draft.dueMs,
            dueDateKey = dueDateKey,
            fireAtMs = draft.fireAtMs,
            leadDays = draft.leadDays,
            overdue = draft.overdue,
            daysOverdue = draft.daysOverdue,
        )
    }

    fun buildBillReminderIntents(input: BillReminderInput?): List<BillReminderIntent> {
        if (input == null) return emptyList()
        val nowMs = input.nowMs ?: return emptyList()
        if (localDateTimeSafe(nowMs) == null) return emptyList() // JS Invalid Date -> no intents
        val todayStart = startOfDayMs(nowMs)
        val horizonEnd = todayStart + sanitizeHorizonDays(input.horizonDays) * DAY_MS
        val txs = (input.transactions ?: emptyList()).filterNotNull()
        val byId = LinkedHashMap<String, BillReminderIntent>()
        fun push(draft: IntentDraft) {
            val intent = buildIntent(draft)
            if (intent.dueDateKey.isEmpty()) return
            if (!byId.containsKey(intent.id)) byId[intent.id] = intent
        }

        val rawBills = input.trackedBills ?: emptyList()
        val seenBillIds = mutableSetOf<String>()
        val bills = mutableListOf<TrackedBill>()
        for (bill in rawBills.take(MAX_TRACKED)) {
            if (!isUsableTrackedBill(bill) || BillSchedule.isBillEnded(bill!!)) continue
            if (!seenBillIds.add(bill.id)) continue
            bills.add(bill)
        }
        val claims = if (bills.isNotEmpty())
            BillClaims.claimChargesForBills(bills, toClaimTxs(txs), nowMs) else emptyMap()
        for (bill in bills) {
            val merchant = JsCompat.trimJs(bill.merchant)
            val claimDueMs = claims[bill.id]?.dueMs
            if (bill.nextDueMs < todayStart && claimDueMs != bill.nextDueMs) {
                push(
                    IntentDraft(
                        BillReminderKind.BILL, bill.id, merchant, bill.amountPaise,
                        null, null, null, bill.nextDueMs, nextNineAmAfterMs(nowMs),
                        null, true, maxOf(1L, calendarDaysBetween(bill.nextDueMs, nowMs)),
                    )
                )
            }
            for (dueMs in BillSchedule.occurrencesBetween(bill, todayStart, horizonEnd)) {
                if (dueMs == claimDueMs || dueMs < todayStart) continue
                for (lead in LEADS) {
                    val fireAtMs = nineAmBeforeMs(dueMs, lead)
                    if (fireAtMs > nowMs) {
                        push(
                            IntentDraft(
                                BillReminderKind.BILL, bill.id, merchant, bill.amountPaise,
                                null, null, null, dueMs, fireAtMs, lead, false, 0L,
                            )
                        )
                    }
                }
            }
        }

        val rawCards = input.cardBills ?: emptyList()
        data class CardCandidate(
            val billKey: String,
            val label: String,
            val suffix: String,
            val accountKey: String?,
            val totalDuePaise: Long?,
            val minDuePaise: Long?,
            val dueMs: Long,
            val receivedMs: Long?,
            val rowId: Long,
        )
        val candidates = LinkedHashMap<String, CardCandidate>()
        for (card in rawCards.take(MAX_CARDS)) {
            if (card == null) continue
            val dueMsRaw = card.dueMs ?: continue
            if (dueMsRaw <= 0L) continue
            val totalDuePaise = sanitizePaise(card.totalDuePaise)
            val minRaw = sanitizePaise(card.minDuePaise)
            val minDuePaise = if (totalDuePaise != null && minRaw != null && minRaw > totalDuePaise) null else minRaw
            val accountKey = AccountKey.accountKeyFor(
                AccountIdentityInput(bank = card.bankName, mask = card.accountMask),
            )
            val rowId = if (card.id != null && card.id in -JsCompat.MAX_SAFE_LONG..JsCompat.MAX_SAFE_LONG) card.id else -1L
            if (accountKey == null && rowId < 0L) continue
            val billKey = if (accountKey != null) "cardacct:$accountKey" else "card:$rowId"
            val bankLabel = card.bankName?.let { JsCompat.trimJs(it) }?.takeIf { it.isNotEmpty() } ?: ""
            val senderLabel = card.sender?.let { JsCompat.trimJs(it) } ?: ""
            val maskDigits = card.accountMask?.filter { it in '0'..'9' } ?: ""
            val candidate = CardCandidate(
                billKey = billKey,
                label = bankLabel.ifEmpty { senderLabel.ifEmpty { "Card" } },
                suffix = if (maskDigits.isNotEmpty()) " ••$maskDigits" else "",
                accountKey = accountKey,
                totalDuePaise = totalDuePaise,
                minDuePaise = minDuePaise,
                dueMs = dueMsRaw,
                receivedMs = card.receivedMs,
                rowId = rowId,
            )
            val key = "$billKey|${BillDueDots.dateKeyLocal(candidate.dueMs)}"
            val prev = candidates[key]
            fun gt(a: Long?, b: Long?): Boolean = a != null && b != null && a > b
            fun eq(a: Long?, b: Long?): Boolean = a != null && b != null && a == b
            if (prev == null ||
                gt(candidate.receivedMs, prev.receivedMs) ||
                (eq(candidate.receivedMs, prev.receivedMs) &&
                    ((candidate.totalDuePaise ?: -1L) > (prev.totalDuePaise ?: -1L) ||
                        ((candidate.totalDuePaise ?: -1L) == (prev.totalDuePaise ?: -1L) &&
                            candidate.rowId > prev.rowId)))
            ) {
                candidates[key] = candidate
            }
        }

        val accountKeyOfTx: (BillReminderTxLike) -> String? = input.accountKeyOf
            ?: { tx -> AccountKey.accountKeyFor(AccountIdentityInput(bank = tx.bankName, mask = tx.accountMask)) }
        val cardKeyAdapter: (CardBillTxLike) -> String? = { ctx ->
            accountKeyOfTx(
                BillReminderTxLike(
                    id = ctx.id, merchant = ctx.merchant ?: "", amountPaise = ctx.amountPaise,
                    isIncome = ctx.isIncome, category = ctx.category, timestampMs = ctx.timestampMs,
                    isDeleted = ctx.isDeleted, paymentMethod = ctx.paymentMethod, note = ctx.note,
                    bankName = ctx.bankName, accountMask = ctx.accountMask,
                )
            )
        }
        val cardTxs = toCardTxs(txs)

        for (cand in candidates.values) {
            var paidSincePaise: Long? = null
            val receivedMs = cand.receivedMs
            if (cand.accountKey != null && receivedMs != null && receivedMs > 0L && receivedMs <= nowMs) {
                val paid = CardBill.computeCardPaidSinceStatement(
                    cardTxs, cardKeyAdapter, receivedMs, nowMs, cand.accountKey,
                )
                paidSincePaise = paid?.paidPaise
            }
            val fullyPaid = cand.totalDuePaise != null && cand.totalDuePaise > 0L &&
                paidSincePaise != null && paidSincePaise >= cand.totalDuePaise
            if (fullyPaid) continue
            val amountPaise = cand.totalDuePaise ?: cand.minDuePaise
            fun draft(fireAtMs: Long, leadDays: Int?, overdue: Boolean, daysOverdue: Long) = IntentDraft(
                BillReminderKind.CARD_DUE, cand.billKey, cand.label, amountPaise,
                cand.minDuePaise, cand.totalDuePaise, paidSincePaise, cand.dueMs,
                fireAtMs, leadDays, overdue, daysOverdue, suffix = cand.suffix,
            )
            if (cand.dueMs < todayStart) {
                push(draft(nextNineAmAfterMs(nowMs), null, true, maxOf(1L, calendarDaysBetween(cand.dueMs, nowMs))))
            } else if (cand.dueMs <= horizonEnd) {
                for (lead in LEADS) {
                    val fireAtMs = nineAmBeforeMs(cand.dueMs, lead)
                    if (fireAtMs > nowMs) push(draft(fireAtMs, lead, false, 0L))
                }
            }
        }

        return byId.values.sortedWith { a, b ->
            var c = a.fireAtMs.compareTo(b.fireAtMs)
            if (c == 0) c = a.dueMs.compareTo(b.dueMs)
            if (c == 0) c = cmpStr(a.kind.wire, b.kind.wire)
            if (c == 0) c = cmpStr(a.billKey, b.billKey)
            if (c == 0) c = (b.leadDays ?: -1).compareTo(a.leadDays ?: -1)
            if (c == 0) c = cmpStr(a.id, b.id)
            c
        }
    }
}

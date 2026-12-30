package io.kharcha.nativeapp.ui

import io.kharcha.logic.Money
import io.kharcha.logic.SplitLogic

/** Which half of the Split screen is showing (JS `mode: 'split' | 'settle'`). */
enum class SplitMode { SPLIT, SETTLE }

data class SplitParticipant(
    val id: String,
    val name: String = "",
    val netRupees: String = "",
)

/**
 * One simplified debt line. Ids are carried alongside names because VPA
 * keying and the logged-row key must survive renames (wrong-payee risk).
 */
data class SettlementLine(
    val debtorId: String,
    val debtorName: String,
    val creditorId: String,
    val creditorName: String,
    val amountPaise: Long,
)

data class RecentExpense(
    val id: Long,
    val merchant: String,
    val amountPaise: Long,
)

data class SplitUiState(
    val mode: SplitMode = SplitMode.SPLIT,
    val billRupees: String = "",
    val peopleInput: String = "3",
    val participants: List<SplitParticipant> = listOf(
        SplitParticipant(id = "p-1"),
        SplitParticipant(id = "p-2"),
    ),
    val prepared: SplitLogic.PreparedBalances? = null,
    val settlements: List<SettlementLine> = emptyList(),
    val sumBlocked: Boolean = false,
    val splitParts: List<Long> = emptyList(),
    val recentExpenses: List<RecentExpense> = emptyList(),
    /** Payee VPA keyed by stable creditor id, never display name. */
    val payeeVpaByCreditorId: Map<String, String> = emptyMap(),
    val upiError: String? = null,
    /** Settlement row keys already booked; never cleared mid-session (duplicate guard). */
    val loggedKeys: Set<String> = emptySet(),
    val loggingKeys: Set<String> = emptySet(),
    val logError: String? = null,
)

/**
 * Pure Split-screen helpers (no Compose, no Android): people-input clamping,
 * remainder-preserving bill splitting, sign toggling, UPI URI construction
 * with JS `encodeURIComponent` semantics, VPA validation and settlement
 * payload mapping. Mirrors `kharcha/app/(tabs)/split.tsx` + `src/utils/split.ts`.
 */
object SplitScreenState {
    const val MIN_PEOPLE = 1
    const val MAX_PEOPLE = 20

    const val INVALID_VPA_MESSAGE =
        "Enter a valid UPI ID (for example name@okbank), or leave the UPI ID blank to pay without prefill."

    private const val UNRESERVED =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.!~*'()"
    private const val HEX = "0123456789ABCDEF"

    /** JS `Math.max(1, Math.min(20, Math.trunc(Number(peopleInput)) || 1))` over digit input. */
    fun peopleCount(input: String): Int =
        (input.filter { it in '0'..'9' }.toIntOrNull() ?: 1).coerceIn(MIN_PEOPLE, MAX_PEOPLE)

    /** JS onChangeText strips everything but digits before storing the input. */
    fun sanitizePeopleInput(input: String): String = input.filter { it in '0'..'9' }

    /**
     * JS `KharchaEngine.splitBill`: invalid counts give an empty list, otherwise
     * the first `total % count` parts get one extra paise so the sum is exact.
     */
    fun splitBill(totalPaise: Long, count: Int): List<Long> {
        if (count <= 0 || count > 10_000) return emptyList()
        val divisor = count.toLong()
        val base = Math.floorDiv(totalPaise, divisor)
        val remainder = Math.floorMod(totalPaise, divisor)
        return List(count) { index -> base + if (index < remainder) 1L else 0L }
    }

    /** JS sign toggle: drop a leading `-`, otherwise add one after any leading `+`. */
    fun toggleSign(text: String): String {
        val trimmed = text.trim()
        return if (trimmed.startsWith("-")) trimmed.substring(1)
        else "-" + trimmed.removePrefix("+")
    }

    /** JS `String(paise / 100)` for a recent-expense amount (no padded zero). */
    fun rupeesText(paise: Long): String {
        val negative = paise < 0
        val abs = Money.safeAbsPaise(paise)
        val whole = abs / 100
        val fraction = (abs % 100).toInt()
        val body = when {
            fraction == 0 -> whole.toString()
            fraction % 10 == 0 -> "$whole.${fraction / 10}"
            else -> "$whole.${fraction.toString().padStart(2, '0')}"
        }
        return if (negative) "-$body" else body
    }

    /** Stable row key: participant ids + amount, never display names. */
    fun settlementRowKey(line: SettlementLine): String =
        "${line.debtorId}->${line.creditorId}:${line.amountPaise}"

    /**
     * ECMAScript `encodeURIComponent`: keep `A-Za-z0-9-_.!~*'()`, percent-encode
     * every other UTF-8 byte as uppercase hex (spaces become `%20`, not `+`).
     */
    fun encodeUriComponent(value: String): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        val out = StringBuilder(bytes.size)
        for (byte in bytes) {
            val code = byte.toInt() and 0xFF
            val char = code.toChar()
            if (code < 0x80 && UNRESERVED.indexOf(char) >= 0) {
                out.append(char)
            } else {
                out.append('%').append(HEX[code ushr 4]).append(HEX[code and 0x0F])
            }
        }
        return out.toString()
    }

    /** JS `(amountPaise / 100).toFixed(2)` without floating-point drift. */
    fun upiAmount(amountPaise: Long): String {
        val negative = amountPaise < 0
        val abs = Money.safeAbsPaise(amountPaise)
        val body = "${abs / 100}.${(abs % 100).toString().padStart(2, '0')}"
        return if (negative) "-$body" else body
    }

    /**
     * Exact JS URI:
     * `upi://pay?pn=<creditor>[&pa=<vpa>]&am=<rupees.toFixed(2)>&cu=INR&tn=Kharcha split`.
     * A blank/whitespace VPA is omitted, matching the JS trim-then-check.
     */
    fun buildUpiUri(creditor: String, vpa: String, amountPaise: Long): String {
        val trimmedVpa = vpa.trim()
        val paParam = if (trimmedVpa.isEmpty()) "" else "&pa=${encodeUriComponent(trimmedVpa)}"
        return "upi://pay?pn=${encodeUriComponent(creditor)}$paParam" +
            "&am=${upiAmount(amountPaise)}&cu=INR&tn=${encodeUriComponent("Kharcha split")}"
    }

    /** Non-blank VPAs must validate; blank means "pay without prefill" (JS). */
    fun vpaError(rawVpa: String): String? {
        val vpa = rawVpa.trim()
        return if (vpa.isNotEmpty() && !SplitLogic.isValidVpa(vpa)) INVALID_VPA_MESSAGE else null
    }

    /** JS error text, with the platform detail in parentheses when available. */
    fun upiLaunchError(detail: String?): String {
        val suffix = detail?.trim()?.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""
        return "Could not open UPI app$suffix. Add a valid payee UPI ID or pay manually."
    }

    /** The ledger payload JS logs for a settlement row. */
    fun settlementPayload(line: SettlementLine): SplitLogic.SettlementTxPayload =
        SplitLogic.buildSettlementTxPayload(
            debtor = line.debtorName,
            creditor = line.creditorName,
            amountPaise = line.amountPaise,
        )
}

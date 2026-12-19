package io.kharcha.logic

/** Port of `kharcha/src/utils/split.ts` (pure logic; UI state stays in app/). */
object SplitLogic {

    data class BalanceDraft(
        /** Stable row id from the caller; keyed lookups must use it, never the display name. */
        val id: String? = null,
        val name: String,
        val netRupees: String,
    )

    data class PreparedBalance(
        val id: String,
        val name: String,
        val netBalancePaise: Long,
    )

    data class PreparedBalances(
        val parsed: List<PreparedBalance>,
        val sumPaise: Long,
        val hasNonZero: Boolean,
        /** True when any non-empty balance text failed to parse — callers must block. */
        val hasInvalid: Boolean,
        val invalidLabels: List<String>,
    )

    fun prepareBalancesForSettlement(
        balances: List<BalanceDraft>,
        parseSignedRupees: (String) -> Long?,
    ): PreparedBalances {
        var sumPaise = 0L
        var hasNonZero = false
        val invalidLabels = mutableListOf<String>()
        val parsed = balances.mapIndexed { idx, b ->
            val name = JsCompat.trimJs(b.name).ifEmpty { "Person ${idx + 1}" }
            val raw = JsCompat.trimJs(b.netRupees)
            val parsedValue = parseSignedRupees(raw)
            if (raw.isNotEmpty() && parsedValue == null) invalidLabels.add(name)
            val netBalancePaise = parsedValue ?: 0L
            sumPaise += netBalancePaise
            if (netBalancePaise != 0L) hasNonZero = true
            PreparedBalance(
                id = if (b.id.isNullOrBlank()) "row-${idx + 1}" else b.id,
                name = name,
                netBalancePaise = netBalancePaise,
            )
        }
        return PreparedBalances(parsed, sumPaise, hasNonZero, invalidLabels.isNotEmpty(), invalidLabels)
    }

    /** UPI VPA shape: local part @ bank handle (optionally subdomain). */
    private val VPA_PATTERN = Regex("^[A-Za-z0-9._-]{2,}@[A-Za-z]{2,}(?:\\.[A-Za-z]{2,})?$")

    fun isValidVpa(vpa: String): Boolean = VPA_PATTERN.matches(vpa.trim())

    data class SplitPrefillParams(
        val billRupees: String,
        val merchant: String?,
        val mode: String = "split",
    )

    private fun parseRupeesToPaise(input: String): Long? {
        val s = JsCompat.trimJs(input).replace(",", "")
        if (s.isEmpty() || s.startsWith("-") || !Regex("^\\d+(?:\\.\\d{1,2})?$").matches(s)) return null
        val parts = s.split(".")
        val intVal = parts[0].toLongOrNull() ?: return null
        if (intVal > 9_007_199_254_740_991L / 100) return null // isSafeInteger(paise) guard
        val frac = parts.getOrNull(1) ?: ""
        val p1 = if (frac.isNotEmpty()) frac[0].digitToInt() else 0
        val p2 = if (frac.length > 1) frac[1].digitToInt() else 0
        val paise = intVal * 100 + p1 * 10 + p2
        return if (paise in 0..9_007_199_254_740_991L) paise else null
    }

    fun parseSplitPrefillParams(amount: String?, merchant: String?): SplitPrefillParams? {
        val rawAmount = amount?.let { JsCompat.trimJs(it) }
        if (rawAmount.isNullOrEmpty()) return null
        val paise = parseRupeesToPaise(rawAmount) ?: return null
        if (paise <= 0L) return null
        return SplitPrefillParams(
            billRupees = rawAmount.replace(",", ""),
            merchant = merchant?.let { JsCompat.trimJs(it) }?.ifEmpty { null },
            mode = "split",
        )
    }

    data class SettlementTxPayload(
        val amountPaise: Long,
        val merchant: String,
        val category: String = "Transfer",
        val note: String = "Split settlement",
    )

    fun buildSettlementTxPayload(debtor: String, creditor: String, amountPaise: Long): SettlementTxPayload =
        SettlementTxPayload(
            amountPaise = amountPaise,
            merchant = "$debtor → $creditor",
        )
}

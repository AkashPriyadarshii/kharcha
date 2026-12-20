package io.kharcha.logic

/**
 * Support-grade diagnostics input. Whitelisted by construction: no field can
 * carry amounts, merchants, UPI refs, SMS bodies, notes or balances, so
 * financial data cannot leak into a report (mirrors `diagnostics.ts`).
 */
data class DiagnosticsInput(
    val version: String,
    val build: String,
    val os: String,
    val arch: String,
    val deviceModel: String?,
    val listenerEnabled: Boolean,
    val listenerBound: Boolean,
    val smsAccess: Boolean,
    /** Realtime RECEIVE_SMS grant, reported separately from inbox READ_SMS. */
    val smsRealtimeAccess: Boolean? = null,
    val transactionCount: Long,
    val unrecognizedCount: Long,
)

object Diagnostics {
    /**
     * Buckets a transaction count. `count` is `Long`, so the JS
     * `Number.isFinite` arm is unreachable; `NaN`/`Infinity`/fractional
     * counts are unrepresentable.
     */
    fun transactionCountBucket(count: Long): String = when {
        count <= 0L -> "0 transactions"
        count < 10L -> if (count == 1L) "1 transaction" else "$count transactions"
        count < 100L -> "10–100 transactions"
        count < 500L -> "100–500 transactions"
        else -> "500+ transactions"
    }

    private fun captureSummary(input: DiagnosticsInput): String {
        val listener = if (input.listenerEnabled) {
            if (input.listenerBound) "notification listener on" else "notification listener reconnecting"
        } else {
            "notification listener off"
        }
        val sms = when {
            input.smsAccess && input.smsRealtimeAccess == false -> "SMS inbox on, realtime off"
            !input.smsAccess && input.smsRealtimeAccess == true -> "realtime SMS on, inbox off"
            input.smsAccess -> "SMS access on"
            else -> "SMS access off"
        }
        return "$listener, $sms"
    }

    fun formatDiagnostics(input: DiagnosticsInput): String {
        val lines = mutableListOf(
            "Kharcha ${input.version} (${input.build}) · ${input.os} · ${input.arch}",
        )
        // JS truthiness: a null or empty model omits the line.
        if (!input.deviceModel.isNullOrEmpty()) {
            lines.add("Device: ${input.deviceModel}")
        }
        lines.add("Capture: ${captureSummary(input)}")
        lines.add(
            "Ledger: ${transactionCountBucket(input.transactionCount)} · ${input.unrecognizedCount} unrecognized SMS",
        )
        return lines.joinToString("\n")
    }
}

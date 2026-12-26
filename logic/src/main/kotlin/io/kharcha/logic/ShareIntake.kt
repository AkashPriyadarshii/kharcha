package io.kharcha.logic

/**
 * Pure share-intake decisions (port of `~/kharcha/src/utils/shareIntake.ts`).
 *
 * Booking never happens here: [ShareIntakeResult.Prefill] / [ShareIntakeResult.Manual]
 * only seed the quick-add form, whose confirm-save is the single booking tap.
 * [ShareOutcomeLike] mirrors the flat bridge shape the JS resolver accepts
 * (kind/amountPaise/merchant/isIncome/secretContext/reason codes), with the
 * nested `payment` object also supported.
 */
data class SharePaymentLike(
    val amountPaise: Number? = null,
    val merchant: String? = null,
    val isIncome: Boolean? = null,
)

data class ShareOutcomeLike(
    val kind: String? = null,
    val payment: SharePaymentLike? = null,
    // Flat live-bridge fields, mirroring the nested payment fields at top level.
    val amountPaise: Number? = null,
    val merchant: String? = null,
    val isIncome: Boolean? = null,
    val secretContext: Boolean? = null,
    val infoReasons: List<String>? = null,
    val reviewReasons: List<String>? = null,
)

data class SharePrefill(
    val amountPaise: Long,
    val merchant: String,
    val category: String? = null,
    val isIncome: Boolean = false,
)

enum class ShareRejectReason(val code: String) {
    EMPTY("empty"),
    TOO_LONG("too_long"),
}

sealed interface ShareIntakeResult {
    val action: String

    data object Veto : ShareIntakeResult {
        override val action: String = "veto"
        val reason: String = "secret_context"
    }

    data class Reject(val reason: ShareRejectReason) : ShareIntakeResult {
        override val action: String = "reject"
    }

    data class Manual(val key: String) : ShareIntakeResult {
        override val action: String = "manual"
    }

    data class NotPayment(val key: String, val kind: String) : ShareIntakeResult {
        override val action: String = "not_payment"
    }

    data class Prefill(val key: String, val prefill: SharePrefill) : ShareIntakeResult {
        override val action: String = "prefill"
    }
}

/** In-memory exactly-once claim set for intake keys (per app session). */
class ShareIntakeGuard {
    private val claimed = HashSet<String>()

    /** True the first time a key is claimed; false on re-delivery. */
    @Synchronized
    fun claim(key: String): Boolean = claimed.add(key)

    @Synchronized
    fun has(key: String): Boolean = claimed.contains(key)
}

object ShareIntake {
    /** Hard cap on shared text processed by intake (4KB, JS UTF-16 code units). */
    const val SHARE_TEXT_CAP = 4096

    private val FNV_OFFSET_BASIS = 0x811c9dc5L.toInt()
    private const val FNV_PRIME = 0x01000193
    private const val MAX_SAFE_INTEGER = 9007199254740991.0

    /**
     * FNV-1a 32-bit over the trimmed text, 8-char hex. Iterates UTF-16 code
     * units (Kotlin Char == JS charCodeAt) and relies on JVM Int wraparound,
     * which is exactly JS `Math.imul(...) >>> 0`.
     */
    fun contentHashText(text: String): String {
        val s = JsCompat.trimJs(text)
        var hash = FNV_OFFSET_BASIS
        for (c in s) {
            hash = hash xor c.code
            hash *= FNV_PRIME
        }
        return java.lang.Integer.toHexString(hash).padStart(8, '0')
    }

    /**
     * Idempotency key for one delivered share: the platform payload id when
     * supplied, always combined with the content hash; hash-only otherwise.
     */
    fun intakeKey(payloadId: String?, text: String): String {
        val hash = contentHashText(text)
        val trimmedPayloadId = payloadId?.let(JsCompat::trimJs)?.takeIf { it.isNotEmpty() }
        return if (trimmedPayloadId != null) "p:$trimmedPayloadId:$hash" else "h:$hash"
    }

    fun createShareIntakeGuard(): ShareIntakeGuard = ShareIntakeGuard()

    /**
     * Decides what intake may do with one shared text + optional parsed
     * outcome. Precedence mirrors the oracle exactly: secret-context veto,
     * then empty/too-long reject, then non-payment kind, then prefill only
     * for a debit/credit with a positive safe-integer amount and non-empty
     * merchant, else manual. Never books.
     */
    fun resolveShareIntake(
        text: String,
        payloadId: String? = null,
        outcome: ShareOutcomeLike? = null,
    ): ShareIntakeResult {
        if (hasSecretContext(outcome)) return ShareIntakeResult.Veto

        val trimmed = JsCompat.trimJs(text)
        if (trimmed.isEmpty()) return ShareIntakeResult.Reject(ShareRejectReason.EMPTY)
        if (trimmed.length > SHARE_TEXT_CAP) return ShareIntakeResult.Reject(ShareRejectReason.TOO_LONG)

        val key = intakeKey(payloadId, trimmed)
        val kind = outcome?.kind?.let(JsCompat::trimJs).orEmpty()
        if (kind.isNotEmpty() && kind != "debit" && kind != "credit") {
            return ShareIntakeResult.NotPayment(key, kind)
        }
        // Nested ParseOutcome payment wins; otherwise read the flat fields.
        // An absent flat amount and an explicit null both fall through to
        // manual, so Number? models JS `undefined | null` without a sentinel.
        val payment = outcome?.payment
            ?: outcome?.takeIf { it.amountPaise != null }?.let {
                SharePaymentLike(it.amountPaise, it.merchant, it.isIncome)
            }
        if (payment != null) {
            val amountPaise = safePositivePaise(payment.amountPaise)
            val merchant = payment.merchant?.let(JsCompat::trimJs).orEmpty()
            if (amountPaise != null && merchant.isNotEmpty()) {
                return ShareIntakeResult.Prefill(
                    key,
                    SharePrefill(
                        amountPaise = amountPaise,
                        merchant = merchant,
                        category = null,
                        isIncome = payment.isIncome == true,
                    ),
                )
            }
        }
        return ShareIntakeResult.Manual(key)
    }

    private fun hasSecretContext(outcome: ShareOutcomeLike?): Boolean {
        if (outcome == null) return false
        // The live bridge derives this boolean natively; treat it as
        // authoritative when present, and still honor the reason codes.
        if (outcome.secretContext == true) return true
        val codes = (outcome.infoReasons ?: emptyList()) + (outcome.reviewReasons ?: emptyList())
        return codes.any { JsCompat.trimJs(it) == "secret_context" }
    }

    /** JS `Number.isSafeInteger(v) && v > 0`, accepting any JS number shape. */
    private fun safePositivePaise(value: Number?): Long? {
        if (value == null) return null
        val d = value.toDouble()
        if (!d.isFinite() || d <= 0.0 || d != kotlin.math.floor(d) || d > MAX_SAFE_INTEGER) return null
        return d.toLong()
    }
}

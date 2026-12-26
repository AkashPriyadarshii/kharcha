package io.kharcha.nativeapp.ui.icons

import androidx.compose.ui.graphics.vector.ImageVector
import io.kharcha.logic.CategoryIconKey
import io.kharcha.logic.CornerBadgeInput
import io.kharcha.logic.CornerBadgeKind
import io.kharcha.logic.MerchantDisplay
import java.util.Locale

/**
 * Coarse payment rail a glyph can represent. Deliberately smaller than the
 * stored `paymentMethod` vocabulary: several methods share one shape.
 */
enum class PaymentGlyph { UPI, CARD, CASH, TRANSFER, BANK, OTHER }

/**
 * Resolved presentation for one `paymentMethod`: the normalized [method] key,
 * a human [label], the [glyph] rail and the optional corner [cornerBadge] the
 * transaction row already uses.
 */
data class PaymentMethodVisual(
    val method: String,
    val label: String,
    val glyph: PaymentGlyph,
    val cornerBadge: CornerBadgeKind?,
)

/**
 * Maps stored `paymentMethod` strings to a label and an existing in-app glyph.
 *
 * Labels reuse [MerchantDisplay.PAYMENT_METHOD_LABELS] first, so the dictionary
 * never drifts from the row subtitle; a small table adds the rails the labels
 * map does not name yet. Unknown methods keep their raw key as the label, which
 * mirrors [MerchantDisplay.formatPaymentMethodLabel].
 *
 * No new assets: [paymentGlyphVector] returns vectors the app already draws
 * (the corner UPI/card badges and the category glyph set).
 */
object PaymentMethodGlyphs {
    private val EXTRA_LABELS: Map<String, String> = linkedMapOf(
        "TRANSFER" to "Transfer",
        "WALLET" to "Wallet",
        "NETBANKING" to "Netbanking",
        "EMI" to "EMI",
        "CHEQUE" to "Cheque",
        "AUTO_DEBIT" to "Auto debit",
    )

    private val SPACERS = Regex("[\\s-]+")

    /** Trim, uppercase and join spaces/hyphens as underscores: `"upi lite"` -> `"UPI_LITE"`. */
    fun normalize(method: String?): String =
        (method ?: "").trim().uppercase(Locale.ROOT).replace(SPACERS, "_")

    /** `null` for a blank method; every other string resolves to a visual. */
    fun resolve(method: String?): PaymentMethodVisual? {
        val key = normalize(method)
        if (key.isEmpty()) return null
        val label = MerchantDisplay.PAYMENT_METHOD_LABELS[key] ?: EXTRA_LABELS[key] ?: key
        val glyph = when (key) {
            "UPI", "UPI_LITE", "UPI_CIRCLE", "INTERNATIONAL_UPI" -> PaymentGlyph.UPI
            "CARD", "RUPAY_CC" -> PaymentGlyph.CARD
            "CASH" -> PaymentGlyph.CASH
            "BANK_TRANSFER", "NEFT", "IMPS", "RTGS", "TRANSFER" -> PaymentGlyph.TRANSFER
            "NETBANKING", "CHEQUE" -> PaymentGlyph.BANK
            else -> PaymentGlyph.OTHER
        }
        return PaymentMethodVisual(
            method = key,
            label = label,
            glyph = glyph,
            cornerBadge = MerchantDisplay.resolveCornerBadgeKind(CornerBadgeInput(paymentMethod = key)),
        )
    }
}

/** Existing in-app vector for a payment rail; no third-party icon set involved. */
fun paymentGlyphVector(glyph: PaymentGlyph): ImageVector = when (glyph) {
    PaymentGlyph.UPI -> CornerUpiGlyph
    PaymentGlyph.CARD -> CornerCardGlyph
    PaymentGlyph.CASH -> categoryGlyph(CategoryIconKey.CASH)
    PaymentGlyph.TRANSFER -> categoryGlyph(CategoryIconKey.TRANSFER)
    PaymentGlyph.BANK -> categoryGlyph(CategoryIconKey.LOAN)
    PaymentGlyph.OTHER -> categoryGlyph(CategoryIconKey.OTHER)
}

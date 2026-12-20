package io.kharcha.logic

import java.util.Locale

/**
 * Port of `src/utils/merchantDisplay.ts`.
 *
 * Pure display helpers shared by transaction rows and the unsorted walk. The
 * UI-only consumers (icon components, category colors) stay outside the logic
 * module; the semantic keys they need are modeled as enums whose [CategoryIconKey.wire]
 * / [CornerBadgeKind.wire] value is the exact JS string.
 *
 * Port notes:
 * - JS `String.prototype.trim` -> [JsCompat.trimJs]: Kotlin `trim()` keeps
 *   U+FEFF and other Unicode spaces that JS strips.
 * - JS `toLowerCase` is locale-independent -> `lowercase(Locale.ROOT)`.
 * - JS `\b` uses ASCII word chars; JDK 21 `\b` was spot-checked against Node and
 *   agrees (`"café".split(/\b/) == [caf, é]`), so brand regexes are copied
 *   verbatim with [RegexOption.IGNORE_CASE].
 * - `PAYMENT_METHOD_LABELS[key]` in JS can return inherited Object.prototype
 *   members for keys like "toString"; a Kotlin Map has no prototype chain, so
 *   those keys fall through to the raw key instead. Not reachable from parsed
 *   SMS data.
 */

enum class CategoryIconKey(val wire: String) {
    COFFEE("coffee"),
    FOOD("food"),
    GROCERIES("groceries"),
    TRANSPORT("transport"),
    TRAVEL("travel"),
    SUBSCRIPTIONS("subscriptions"),
    BILLS("bills"),
    HEALTH("health"),
    SHOPPING("shopping"),
    TRANSFER("transfer"),
    REFUND("refund"),
    LOAN("loan"),
    INCOME("income"),
    CASH("cash"),
    OTHER("other"),
}

enum class CornerBadgeKind(val wire: String) {
    REVIEW("review"),
    UPI("upi"),
    CARD("card"),
}

data class MerchantLabelInput(
    val merchant: String? = null,
    val isIncome: Boolean? = null,
    val bankName: String? = null,
    val paymentMethod: String? = null,
    val sender: String? = null,
)

data class CornerBadgeInput(
    val needsReview: Boolean? = null,
    val paymentMethod: String? = null,
)

object MerchantDisplay {
    val PAYMENT_METHOD_LABELS: Map<String, String> = linkedMapOf(
        "UPI" to "UPI",
        "RUPAY_CC" to "RuPay CC",
        "UPI_LITE" to "UPI Lite",
        "UPI_CIRCLE" to "UPI Circle",
        "CARD" to "Card",
        "INTERNATIONAL_UPI" to "Intl UPI",
        "BANK_TRANSFER" to "Bank",
        "NEFT" to "NEFT",
        "IMPS" to "IMPS",
        "RTGS" to "RTGS",
        "CASH" to "Cash",
    )

    private val UNKNOWN_MERCHANTS = setOf(
        "unknown", "unknown merchant", "n/a", "na", "null", "none", "?", "-", "—",
    )

    private val UPI_METHODS = setOf("UPI", "UPI_LITE", "UPI_CIRCLE", "INTERNATIONAL_UPI")
    private val CARD_METHODS = setOf("CARD", "RUPAY_CC")

    private class BrandRule(val key: CategoryIconKey, val pattern: Regex)

    private val BRAND_RULES: List<BrandRule> = listOf(
        BrandRule(
            CategoryIconKey.COFFEE,
            Regex(
                """\b(starbucks|blue tokai|third wave|costa coffee|cafe coffee day|ccd|barista|tim hortons|chai|coffee|cafe)\b""",
                RegexOption.IGNORE_CASE,
            ),
        ),
        BrandRule(
            CategoryIconKey.GROCERIES,
            Regex(
                """\b(blinkit|zepto|instamart|bigbasket|big basket|dmart|d-mart|jiomart|nature'?s basket|more supermarket|reliance smart|kirana|grocer|supermarket)\b""",
                RegexOption.IGNORE_CASE,
            ),
        ),
        BrandRule(
            CategoryIconKey.FOOD,
            Regex(
                """\b(swiggy|zomato|eatsure|dominos|domino'?s|pizza hut|mcdonald'?s?|kfc|burger king|subway|haldiram|biryani|restaurant|bakery|bistro|dhaba)\b""",
                RegexOption.IGNORE_CASE,
            ),
        ),
        BrandRule(
            CategoryIconKey.TRANSPORT,
            Regex(
                """\b(uber|ola|rapido|namma yatri|blusmart|metro|fastag|petrol|diesel|fuel|indian oil|hpcl|bpcl|shell|parking)\b""",
                RegexOption.IGNORE_CASE,
            ),
        ),
        BrandRule(
            CategoryIconKey.TRAVEL,
            Regex(
                """\b(indigo|air india|vistara|akasa|spicejet|makemytrip|goibibo|cleartrip|irctc|yatra|oyo|airbnb|booking\.com|flight|hotel|airline)\b""",
                RegexOption.IGNORE_CASE,
            ),
        ),
        BrandRule(
            CategoryIconKey.SUBSCRIPTIONS,
            Regex(
                """\b(netflix|spotify|amazon prime|prime video|hotstar|disney|youtube|apple|icloud|google one|chatgpt|openai|claude|notion|cult\.?fit|gym|subscription)\b""",
                RegexOption.IGNORE_CASE,
            ),
        ),
        BrandRule(
            CategoryIconKey.BILLS,
            Regex(
                """\b(airtel|jio|vodafone|bsnl|bescom|tata power|adani electricity|electricity|broadband|act fibernet|indane|hp gas|bharat gas|water bill|recharge|dth|tata play|postpaid)\b""",
                RegexOption.IGNORE_CASE,
            ),
        ),
        BrandRule(
            CategoryIconKey.HEALTH,
            Regex(
                """\b(apollo|pharmeasy|1mg|netmeds|practo|medplus|hospital|clinic|pharmacy|medical|dental|diagnostic|thyrocare|lal path)\b""",
                RegexOption.IGNORE_CASE,
            ),
        ),
        BrandRule(
            CategoryIconKey.SHOPPING,
            Regex(
                """\b(amazon|flipkart|myntra|ajio|nykaa|meesho|tatacliq|croma|reliance digital|decathlon|ikea|zara|h&m|uniqlo)\b""",
                RegexOption.IGNORE_CASE,
            ),
        ),
        BrandRule(
            CategoryIconKey.CASH,
            Regex("""\b(atm|cash withdrawal)\b""", RegexOption.IGNORE_CASE),
        ),
    )

    private val CATEGORY_MAP: Map<String, CategoryIconKey> = linkedMapOf(
        "food" to CategoryIconKey.FOOD,
        "dining" to CategoryIconKey.FOOD,
        "groceries" to CategoryIconKey.GROCERIES,
        "grocery" to CategoryIconKey.GROCERIES,
        "transport" to CategoryIconKey.TRANSPORT,
        "commute" to CategoryIconKey.TRANSPORT,
        "fuel" to CategoryIconKey.TRANSPORT,
        "travel" to CategoryIconKey.TRAVEL,
        "subscriptions" to CategoryIconKey.SUBSCRIPTIONS,
        "subscription" to CategoryIconKey.SUBSCRIPTIONS,
        "entertainment" to CategoryIconKey.SUBSCRIPTIONS,
        "bills" to CategoryIconKey.BILLS,
        "utilities" to CategoryIconKey.BILLS,
        "recharge" to CategoryIconKey.BILLS,
        "health" to CategoryIconKey.HEALTH,
        "medical" to CategoryIconKey.HEALTH,
        "shopping" to CategoryIconKey.SHOPPING,
        "transfer" to CategoryIconKey.TRANSFER,
        "refund" to CategoryIconKey.REFUND,
        "loan" to CategoryIconKey.LOAN,
        "income" to CategoryIconKey.INCOME,
        "salary" to CategoryIconKey.INCOME,
        "cash" to CategoryIconKey.CASH,
        "other" to CategoryIconKey.OTHER,
    )

    private val FINANCIAL_CATEGORY_KEYS = setOf(
        CategoryIconKey.TRANSFER,
        CategoryIconKey.REFUND,
        CategoryIconKey.LOAN,
        CategoryIconKey.INCOME,
    )

    /** Format a paymentMethod + sender pair into a short display label. */
    fun formatPaymentMethodLabel(paymentMethod: String? = null, sender: String? = null): String {
        val methodKey = JsCompat.trimJs(paymentMethod ?: "")
        if (methodKey.isNotEmpty()) {
            return PAYMENT_METHOD_LABELS[methodKey] ?: methodKey
        }
        return if (sender == "MANUAL") "Manual" else "SMS"
    }

    /**
     * Resolve a user-facing merchant title, replacing raw `"Unknown"` or blank
     * values with a contextual fallback like `"SBI Credit · UPI"`,
     * `"HDFC Debit · SMS"`, or `"Cash Expense"`.
     */
    fun resolveMerchantLabel(tx: MerchantLabelInput): String {
        val raw = JsCompat.trimJs(tx.merchant ?: "")
        if (raw.isNotEmpty() && !UNKNOWN_MERCHANTS.contains(raw.lowercase(Locale.ROOT))) {
            return raw
        }

        val isIncome = tx.isIncome == true
        val methodKey = JsCompat.trimJs(tx.paymentMethod ?: "")

        if (methodKey == "CASH") {
            return if (isIncome) "Cash Income" else "Cash Expense"
        }

        val bank = JsCompat.trimJs(tx.bankName ?: "")
        val direction = if (isIncome) "Credit" else "Debit"
        val methodLabel = formatPaymentMethodLabel(tx.paymentMethod, tx.sender)

        if (bank.isNotEmpty()) {
            return "$bank $direction · $methodLabel"
        }

        if (tx.sender == "MANUAL" && methodKey.isEmpty()) {
            return if (isIncome) "Manual Income" else "Manual Expense"
        }

        if (methodKey.isNotEmpty()) {
            return "$methodLabel $direction"
        }

        return "Bank $direction · $methodLabel"
    }

    /**
     * Resolve a semantic icon key from a transaction's category and merchant name.
     * Financial categories (Transfer, Refund, Loan, Income) take precedence;
     * otherwise merchant brand keywords refine the category icon.
     *
     * `category` is nullable only because the JS source guards `(category ?? '')`
     * even though it declares `string`; null resolves like an empty category.
     */
    fun resolveCategoryIconKey(category: String?, merchant: String? = null): CategoryIconKey {
        val rawKey = JsCompat.trimJs(category ?: "").lowercase(Locale.ROOT)
        val catKey = if (CATEGORY_MAP.containsKey(rawKey)) CATEGORY_MAP[rawKey] else null
        if (catKey != null && FINANCIAL_CATEGORY_KEYS.contains(catKey)) {
            return catKey
        }

        val trimmedMerchant = JsCompat.trimJs(merchant ?: "")
        val isKnownMerchant = trimmedMerchant.isNotEmpty() &&
            !UNKNOWN_MERCHANTS.contains(trimmedMerchant.lowercase(Locale.ROOT))

        if (catKey != null && catKey != CategoryIconKey.OTHER) {
            if (catKey == CategoryIconKey.FOOD && isKnownMerchant) {
                val coffeeRule = BRAND_RULES.find { it.key == CategoryIconKey.COFFEE }
                if (coffeeRule?.pattern?.containsMatchIn(trimmedMerchant) == true) {
                    return CategoryIconKey.COFFEE
                }
            }
            return catKey
        }

        if (isKnownMerchant) {
            for (rule in BRAND_RULES) {
                if (rule.pattern.containsMatchIn(trimmedMerchant)) {
                    return rule.key
                }
            }
        }

        return catKey ?: CategoryIconKey.OTHER
    }

    /**
     * Determine the subtle corner badge for a transaction row squircle:
     * review warning takes priority, followed by UPI or card rail indicator.
     */
    fun resolveCornerBadgeKind(tx: CornerBadgeInput): CornerBadgeKind? {
        if (tx.needsReview == true) return CornerBadgeKind.REVIEW
        val method = JsCompat.trimJs(tx.paymentMethod ?: "")
        if (UPI_METHODS.contains(method)) return CornerBadgeKind.UPI
        if (CARD_METHODS.contains(method)) return CornerBadgeKind.CARD
        return null
    }
}

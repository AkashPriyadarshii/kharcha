package io.kharcha.logic

import java.util.Locale

/**
 * Port of `src/utils/categoryColors.ts`.
 *
 * Stable colour for a category: the registered TransactionRow tone when the
 * category resolves to one, otherwise a stable hash of the category name into
 * the violet-filtered ring palette. Same category -> same colour across calls,
 * renders and orderings; violet never returns.
 *
 * Port notes:
 * - JS `String.prototype.trim` -> [JsCompat.trimJs] (Kotlin `trim()` keeps
 *   U+FEFF and other Unicode spaces that JS strips).
 * - JS `toLowerCase` / `toUpperCase` are locale-independent ->
 *   `lowercase(Locale.ROOT)` / `uppercase(Locale.ROOT)`.
 * - djb2 keeps its running value as an unsigned 32-bit integer (`>>> 0`).
 *   Kotlin `Int` overflow wraps modulo 2^32 on the JVM, so the bit pattern
 *   after every step is identical to JS; the unsigned value is recovered with
 *   `and 0xFFFFFFFF` before the palette modulo.
 */
object CategoryColors {

    private val VIOLET_COLORS: Set<String> = setOf("#A78BFA", "#7C3AED")

    /**
     * Registered ring positions mirroring TransactionRow's CATEGORY_VISUALS
     * tones for ring indices 0-3 (groceries/cash 0, transport/travel/transfer
     * 1, food/coffee/bills 2, health/loan 3). Violet is the last entry in both
     * palettes, so filtering it out leaves positions 0-3 unchanged.
     * Subscriptions/shopping used index 4 (violet) in TransactionRow; violet is
     * excluded from donut colours, so they fall through to the hash.
     * Income/refund/other tones are not ring colours and also hash.
     */
    private val REGISTERED_RING_INDEX: Map<CategoryIconKey, Int> = mapOf(
        CategoryIconKey.GROCERIES to 0,
        CategoryIconKey.CASH to 0,
        CategoryIconKey.TRANSPORT to 1,
        CategoryIconKey.TRANSFER to 1,
        CategoryIconKey.FOOD to 2,
        CategoryIconKey.COFFEE to 2,
        CategoryIconKey.HEALTH to 3,
        CategoryIconKey.SHOPPING to 4,
        CategoryIconKey.TRAVEL to 5,
        CategoryIconKey.BILLS to 6,
        CategoryIconKey.LOAN to 7,
    )

    /**
     * djb2 over the normalised name - pure, order-independent, stable per
     * category. Returns the JS unsigned 32-bit result (`>>> 0`) as a `Long`.
     */
    private fun hashCategory(normalized: String): Long {
        var hash = 5381
        for (ch in normalized) {
            // JS: hash = ((hash * 33) ^ charCode) >>> 0
            // Int overflow wraps modulo 2^32, matching ToInt32(hash * 33).
            hash = (hash * 33) xor ch.code
        }
        return hash.toLong() and 0xFFFF_FFFFL
    }

    fun getCategoryColor(
        category: String,
        ringColors: List<String>,
        fallbackColor: String = "#888888",
    ): String {
        val palette = ringColors.filter {
            !VIOLET_COLORS.contains(JsCompat.trimJs(it).uppercase(Locale.ROOT))
        }
        if (palette.isEmpty()) return fallbackColor
        val registered = REGISTERED_RING_INDEX[MerchantDisplay.resolveCategoryIconKey(category)]
        if (registered != null) return palette[registered % palette.size]
        val hash = hashCategory(JsCompat.trimJs(category).lowercase(Locale.ROOT))
        return palette[(hash % palette.size).toInt()]
    }
}

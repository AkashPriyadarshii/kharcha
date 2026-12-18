package io.kharcha.logic

data class MerchantTx(val merchant: String, val category: String, val isIncome: Boolean, val userEdited: Boolean? = null)

object MerchantCategory {
    private val placeholderKeys = setOf(
        "", "upi payment", "upi", "payment", "transaction", "atm", "cash withdrawal",
        "self transfer", "unknown", "other", "bank transfer", "neft", "imps", "rtgs",
    )

    fun normalizeMerchantKey(merchant: String): String =
        merchant.trim().lowercase().replace(Regex("\\s+"), " ")

    fun merchantCategoryKey(merchant: String, isIncome: Boolean): String =
        "${if (isIncome) 'i' else 'e'}:${normalizeMerchantKey(merchant)}"

    fun isPlaceholderMerchant(merchant: String): Boolean {
        val key = normalizeMerchantKey(merchant)
        return key.length < 2 || placeholderKeys.contains(key)
    }

    fun isOtherCategory(category: String): Boolean = category.trim().lowercase() == "other"

    fun learnCategory(map: Map<String, String>, merchant: String, category: String, isIncome: Boolean): Map<String, String> {
        val cleanCategory = category.trim()
        if (cleanCategory.isEmpty() || isOtherCategory(cleanCategory)) return map
        if (isPlaceholderMerchant(merchant)) return map
        val key = merchantCategoryKey(merchant, isIncome)
        if (map[key] == cleanCategory) return map
        val next = LinkedHashMap(map)
        next[key] = cleanCategory
        return next
    }

    fun clearLearnedCategory(map: Map<String, String>, merchant: String, isIncome: Boolean): Map<String, String> {
        val key = merchantCategoryKey(merchant, isIncome)
        if (!map.containsKey(key)) return map
        val next = LinkedHashMap(map)
        next.remove(key)
        return next
    }

    fun learnedCategoryFor(map: Map<String, String>, merchant: String, isIncome: Boolean): String? =
        map[merchantCategoryKey(merchant, isIncome)]

    fun applyLearnedCategories(txs: List<MerchantTx>, map: Map<String, String>): List<MerchantTx> {
        if (map.isEmpty()) return txs
        var changed = false
        val next = txs.map { tx ->
            if (tx.userEdited == true || tx.category != "Other") tx
            else {
                val learned = learnedCategoryFor(map, tx.merchant, tx.isIncome)
                if (learned == null || learned == tx.category) tx
                else { changed = true; tx.copy(category = learned) }
            }
        }
        return if (changed) next else txs
    }

    fun sanitizeMerchantCategoryMap(raw: Any?, cap: Int = 500): Map<String, String>? {
        if (raw !is Map<*, *>) return null
        val clean = LinkedHashMap<String, String>()
        var count = 0
        for ((k, v) in raw) {
            if (count >= cap) break
            if (k is String && v is String && v.trim().isNotEmpty() && v.length <= 40 && k.length <= 80) {
                clean[k] = v
                count += 1
            }
        }
        return clean
    }
}

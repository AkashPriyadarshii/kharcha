package io.kharcha.logic

data class CategorySuggestionTxLike(
    val id: Long? = null,
    val merchant: String,
    val category: String,
    val amountPaise: Long,
    val isIncome: Boolean? = null,
    val needsReview: Boolean? = null,
    val isDeleted: Boolean? = null,
)
data class CategorySuggestionInput(
    val merchant: String,
    val amountPaise: Long,
    val isIncome: Boolean? = null,
)

enum class CategorySuggestionTier { PRESELECT, HINT }

data class GatedCategorySuggestion(
    val category: String,
    val confidence: Double,
    val signals: CategorySuggestionSignals,
    val tier: CategorySuggestionTier,
)

object CategorySuggestionGate {
    const val MIN_TOTAL_EXAMPLES = 5
    const val PRESELECT_CONFIDENCE = 0.6
    const val PRESELECT_MIN_EXAMPLES = 3
    const val HINT_CONFIDENCE = 0.45
    const val HINT_MIN_EXAMPLES = 2

    private val specialCategoryNames = setOf("Income", "Refund", "Loan", "Transfer")
    private val excludedCorpusCategories = setOf("Other", "Transfer")

    private fun isEligibleExample(tx: CategorySuggestionTxLike?, excludeId: Long?): Boolean {
        if (tx == null) return false
        if (excludeId != null && tx.id != null && tx.id == excludeId) return false
        if (tx.isIncome == true || tx.needsReview == true || tx.isDeleted == true) return false
        if (JsCompat.trimJs(tx.category) in excludedCorpusCategories) return false
        if (MerchantCategory.isPlaceholderMerchant(tx.merchant)) return false
        if (!CategoryModels.isValidAmount(tx.amountPaise)) return false
        return true
    }

    fun buildCategoryModel(
        txs: List<CategorySuggestionTxLike?>,
        excludeId: Long? = null,
    ): CategoryModel {
        val examples = mutableListOf<CategoryExample>()
        for (tx in txs) {
            if (!isEligibleExample(tx, excludeId)) continue
            examples.add(CategoryExample(tx!!.merchant, tx.amountPaise, JsCompat.trimJs(tx.category)))
        }
        return CategoryModels.trainCategoryModel(examples)
    }

    fun suggestFor(
        input: CategorySuggestionInput?,
        model: CategoryModel?,
        visibleNames: List<String>?,
    ): GatedCategorySuggestion? {
        if (input == null || input.isIncome == true) return null
        if (MerchantCategory.isPlaceholderMerchant(input.merchant)) return null
        if (model == null || model.totalExamples < MIN_TOTAL_EXAMPLES) return null

        val raw = CategoryModels.suggestCategory(
            model, CategorySuggestInput(input.merchant, input.amountPaise),
        ) ?: return null
        if (raw.category in specialCategoryNames) return null
        if (visibleNames == null || raw.category !in visibleNames) return null
        if (raw.signals.matchedTokens.none { !it.startsWith("amt:") }) return null

        val confidence = raw.confidence
        val examples = raw.signals.examplesForCategory
        val nonAmtMatched = raw.signals.matchedTokens.filter { !it.startsWith("amt:") }.distinct()
        val hasSpecificMatch = nonAmtMatched.any { it.startsWith("m:") } || nonAmtMatched.size >= 2
        if (hasSpecificMatch && confidence >= PRESELECT_CONFIDENCE && examples >= PRESELECT_MIN_EXAMPLES) {
            return GatedCategorySuggestion(raw.category, raw.confidence, raw.signals, CategorySuggestionTier.PRESELECT)
        }
        if (confidence >= HINT_CONFIDENCE && examples >= HINT_MIN_EXAMPLES) {
            return GatedCategorySuggestion(raw.category, raw.confidence, raw.signals, CategorySuggestionTier.HINT)
        }
        return null
    }
}

package io.kharcha.logic

import java.util.Locale
import kotlin.math.ln
import kotlin.math.exp

data class CategoryExample(val merchant: String, val amountPaise: Long, val category: String)
data class CategorySuggestInput(val merchant: String, val amountPaise: Long)
data class CategoryModel(
    val categories: List<String> = emptyList(),
    val tokenCounts: Map<String, Map<String, Long>> = emptyMap(),
    val categoryCounts: Map<String, Long> = emptyMap(),
    val amountSums: Map<String, Long> = emptyMap(),
    val totalExamples: Int = 0,
)
data class CategorySuggestionSignals(val matchedTokens: List<String>, val examplesForCategory: Long)
data class CategorySuggestionResult(
    val category: String,
    val confidence: Double,
    val signals: CategorySuggestionSignals,
)

object CategoryModels {
    private const val MAX_TOKENS = 12
    private const val ALPHA = 1.0

    fun isValidAmount(amountPaise: Long): Boolean =
        amountPaise > 0L && amountPaise <= JsCompat.MAX_SAFE_LONG

    private fun normalizeMerchant(merchant: String): String =
        JsCompat.collapseWhitespace(JsCompat.trimJs(merchant).lowercase(Locale.ROOT))

    // JS: floor(log10(n)) clamped to [0,7]; digit count is exact for integers.
    private fun amountBucket(amountPaise: Long): Int {
        var n = amountPaise
        var log = 0
        while (n >= 10L) { n /= 10L; log++ }
        return minOf(log, 7)
    }

    private fun tokenizeMerchant(merchant: String): List<String> {
        val normalized = normalizeMerchant(merchant)
        if (normalized.isEmpty()) return emptyList()
        val parts = mutableListOf<String>()
        val cur = StringBuilder()
        for (c in normalized) {
            if (c in 'a'..'z' || c in '0'..'9') cur.append(c)
            else if (cur.isNotEmpty()) { parts.add(cur.toString()); cur.clear() }
        }
        if (cur.isNotEmpty()) parts.add(cur.toString())
        val out = mutableListOf<String>()
        for (t in parts) {
            if (t.length < 2) continue
            if (t !in out) out.add(t)
            if (out.size >= MAX_TOKENS) break
        }
        return out
    }

    fun featuresFor(input: CategorySuggestInput): List<String> {
        val normalized = normalizeMerchant(input.merchant)
        val tokens = tokenizeMerchant(input.merchant)
        val feats = mutableListOf<String>()
        if (normalized.isNotEmpty() && normalized.any { it in 'a'..'z' || it in '0'..'9' }) {
            feats.add("m:$normalized")
        }
        feats.addAll(tokens)
        if (isValidAmount(input.amountPaise)) feats.add("amt:${amountBucket(input.amountPaise)}")
        val out = mutableListOf<String>()
        for (f in feats) if (f !in out) out.add(f)
        return out
    }

    private fun hasUsableMerchantToken(input: CategorySuggestInput): Boolean {
        val tokens = tokenizeMerchant(input.merchant)
        val normalized = normalizeMerchant(input.merchant)
        return tokens.isNotEmpty() || (normalized.isNotEmpty() && normalized.any { it in 'a'..'z' || it in '0'..'9' })
    }

    private fun emptyModel() = CategoryModel()

    private fun isValidExample(ex: CategoryExample): Boolean {
        if (normalizeMerchant(ex.merchant).isEmpty()) return false
        if (JsCompat.trimJs(ex.category).isEmpty()) return false
        if (!isValidAmount(ex.amountPaise)) return false
        return true
    }

    fun trainCategoryModel(examples: List<CategoryExample>): CategoryModel =
        addExamples(emptyModel(), examples)

    fun addExamples(model: CategoryModel, examples: List<CategoryExample>): CategoryModel {
        val categories = model.categories.toMutableList()
        val categoryCounts = LinkedHashMap(model.categoryCounts)
        val amountSums = LinkedHashMap(model.amountSums)
        val tokenCounts = LinkedHashMap<String, LinkedHashMap<String, Long>>()
        for ((cat, bag) in model.tokenCounts) tokenCounts[cat] = LinkedHashMap(bag)
        var totalExamples = model.totalExamples
        for (ex in examples) {
            if (!isValidExample(ex)) continue
            val category = JsCompat.trimJs(ex.category)
            val feats = featuresFor(CategorySuggestInput(ex.merchant, ex.amountPaise))
            if (feats.isEmpty()) continue
            if (!categoryCounts.containsKey(category)) {
                categoryCounts[category] = 0L
                tokenCounts[category] = LinkedHashMap()
                amountSums[category] = 0L
                if (category !in categories) categories.add(category)
            }
            categoryCounts[category] = (categoryCounts[category] ?: 0L) + 1L
            amountSums[category] = saturatingAdd((amountSums[category] ?: 0L), ex.amountPaise)
            totalExamples += 1
            val bag = tokenCounts.getOrPut(category) { LinkedHashMap() }
            for (f in feats) bag[f] = (bag[f] ?: 0L) + 1L
        }
        categories.sortWith { a, b -> JsCompat.localeCompare(a, b) }
        val outTokenCounts = LinkedHashMap<String, Map<String, Long>>()
        for ((cat, bag) in tokenCounts) outTokenCounts[cat] = LinkedHashMap(bag)
        return CategoryModel(categories, outTokenCounts, categoryCounts, amountSums, totalExamples)
    }

    /** Saturating add clamped to ±MAX_SAFE (doubt review F5: plain + wraps). */
    private fun saturatingAdd(a: Long, b: Long): Long {
        val max = JsCompat.MAX_SAFE_LONG
        return when {
            b > 0 && a > max - b -> max
            b < 0 && a < -max - b -> -max
            else -> (a + b).coerceIn(-max, max)
        }
    }

    private fun vocab(model: CategoryModel): Set<String> {
        val v = LinkedHashSet<String>()
        for (bag in model.tokenCounts.values) v.addAll(bag.keys)
        return v
    }

    private fun totalTokensOfCategory(model: CategoryModel, category: String): Long {
        val bag = model.tokenCounts[category] ?: return 0L
        var sum = 0L
        for (n in bag.values) sum += n
        return sum
    }

    fun suggestCategory(model: CategoryModel, input: CategorySuggestInput): CategorySuggestionResult? {
        if (model.totalExamples <= 0 || model.categories.isEmpty()) return null
        val hasMerchant = hasUsableMerchantToken(input)
        val hasAmount = isValidAmount(input.amountPaise)
        if (!hasMerchant && !hasAmount) return null

        val feats = featuresFor(input)
        if (feats.isEmpty()) return null

        val v = vocab(model)
        val vSize = v.size
        if (vSize == 0) return null

        val totals = HashMap<String, Long>()
        var allTotal = 0L
        for (c in model.categories) {
            val t = totalTokensOfCategory(model, c)
            totals[c] = t
            allTotal += t
        }

        data class Scored(val category: String, val score: Double, val examplesForCategory: Long)
        val scored = model.categories.map { category ->
            val complementTotal = allTotal - (totals[category] ?: 0L)
            val denom = complementTotal.toDouble() + ALPHA * vSize
            var score = 0.0
            val catBag = model.tokenCounts[category] ?: emptyMap()
            for (t in feats) {
                var totalT = 0L
                for (c in model.categories) {
                    val bag = model.tokenCounts[c]
                    totalT += bag?.get(t) ?: 0L
                }
                val complementT = totalT - (catBag[t] ?: 0L)
                score += ln((complementT.toDouble() + ALPHA) / denom)
            }
            Scored(category, score, model.categoryCounts[category] ?: 0L)
        }.sortedWith { a, b ->
            // NaN scores (corrupt models) tie at 0 like JS — never break TimSort.
            val sa = if (a.score.isNaN()) 0.0 else a.score
            val sb = if (b.score.isNaN()) 0.0 else b.score
            when {
                sa != sb -> if (sa < sb) -1 else 1
                a.examplesForCategory != b.examplesForCategory ->
                    if (b.examplesForCategory > a.examplesForCategory) 1 else -1
                else -> JsCompat.localeCompare(a.category, b.category)
            }
        }

        val best = scored[0]
        val negScores = scored.map { -it.score }
        val maxNeg = negScores.max()
        var sumExp = 0.0
        val exps = negScores.map { n -> val e = exp(n - maxNeg); sumExp += e; e }
        val confidence = if (sumExp > 0.0) exps[0] / sumExp else 0.0
        val matchedTokens = feats.filter { it in v }

        return CategorySuggestionResult(
            best.category, confidence,
            CategorySuggestionSignals(matchedTokens, best.examplesForCategory),
        )
    }
}

package io.kharcha.nativeapp.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.CategoryRegistry
import io.kharcha.logic.Money
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

data class QuickAddUiState(
    val amountText: String = "",
    val merchant: String = "",
    val category: String = CategoryRegistry.BUILTIN_CATEGORIES.first().name,
    val isIncome: Boolean = false,
    val isSaving: Boolean = false,
    val error: String? = null,
    val saved: Boolean = false,
) {
    /** Amount in paise; null while the field is still an unevaluated expression. */
    val amountPaise: Long? get() = Money.parseRupeesToPaise(amountText)

    val canSave: Boolean get() = !isSaving && (amountPaise ?: 0L) > 0L
}

/** Fields a spoken phrase can fill; every field is optional. */
data class SpokenEntry(
    val amountPaise: Long? = null,
    val merchant: String? = null,
    val category: String? = null,
)

private val SPOKEN_WHITESPACE = Regex("\\s+")
private val SPOKEN_DIGITS = Regex("^\\d[\\d,]*(?:\\.\\d+)?$")

private val NUMBER_UNIT_WORDS = mapOf(
    "zero" to 0L, "one" to 1L, "two" to 2L, "three" to 3L, "four" to 4L,
    "five" to 5L, "six" to 6L, "seven" to 7L, "eight" to 8L, "nine" to 9L,
    "ten" to 10L, "eleven" to 11L, "twelve" to 12L, "thirteen" to 13L,
    "fourteen" to 14L, "fifteen" to 15L, "sixteen" to 16L, "seventeen" to 17L,
    "eighteen" to 18L, "nineteen" to 19L, "twenty" to 20L,
)
private val NUMBER_TENS_WORDS = mapOf(
    "thirty" to 30L, "forty" to 40L, "fifty" to 50L, "sixty" to 60L,
    "seventy" to 70L, "eighty" to 80L, "ninety" to 90L,
)
private val NUMBER_SCALE_WORDS = mapOf(
    "hundred" to 100L, "thousand" to 1_000L, "lakh" to 100_000L, "lakhs" to 100_000L,
)
private val NUMBER_GLUE_WORDS = setOf("and")
private val SPOKEN_CURRENCY_WORDS = setOf(
    "rupee", "rupees", "rupaye", "rupiya", "rupaya", "rs", "inr",
)
private val SPOKEN_MERCHANT_FILLER = setOf(
    "paid", "pay", "spent", "spend", "bought", "purchase", "purchased",
    "at", "on", "for", "to", "from", "via", "using", "with", "of", "the", "a", "an",
    "cost", "costs", "was", "is", "my", "by",
)

private data class AmountCandidate(val start: Int, val endExclusive: Int, val paise: Long)
private data class WordAmount(val paise: Long, val endExclusive: Int)

/**
 * Parses a spoken quick-add phrase into the fields it can fill. Pure and
 * total: unknown words are ignored and junk never throws.
 *
 * Amount: a digit run ("500", "1,200", "500.50") or English number words
 * ("five hundred", "two lakh fifty thousand"). A number next to a currency
 * word wins; otherwise the largest number wins, so quantities like
 * "2 coffees 500" still pick the money. Merchant: leftover words once the
 * amount, category, currency and filler words are removed; only reported
 * when an amount was found. Category: the first built-in category name that
 * appears as a word, case-insensitive.
 */
fun parseSpokenEntry(text: String): SpokenEntry {
    val rawTokens = text.trim().split(SPOKEN_WHITESPACE).filter { it.isNotEmpty() }
    if (rawTokens.isEmpty()) return SpokenEntry()
    val displayTokens = rawTokens.map { token -> token.trim { ch -> !ch.isLetterOrDigit() } }
    val tokens = displayTokens.map { it.lowercase(Locale.ROOT) }

    val candidates = mutableListOf<AmountCandidate>()
    var index = 0
    while (index < tokens.size) {
        val digit = parseDigitAmount(tokens[index])
        if (digit != null) {
            candidates += AmountCandidate(index, index + 1, digit)
            index++
            continue
        }
        val words = parseWordAmount(tokens, index)
        if (words != null) {
            candidates += AmountCandidate(index, words.endExclusive, words.paise)
            index = words.endExclusive
            continue
        }
        index++
    }
    fun currencyAt(position: Int): Boolean =
        tokens.getOrNull(position)?.let { it in SPOKEN_CURRENCY_WORDS } == true
    val amount = candidates.firstOrNull { currencyAt(it.start - 1) || currencyAt(it.endExclusive) }
        ?: candidates.maxByOrNull { it.paise }

    var category: String? = null
    var categoryIndex = -1
    for (position in tokens.indices) {
        val match = CategoryRegistry.BUILTIN_CATEGORIES.firstOrNull {
            it.name.equals(tokens[position], ignoreCase = true)
        }
        if (match != null) {
            category = match.name
            categoryIndex = position
            break
        }
    }

    val consumed = mutableSetOf<Int>()
    if (amount != null) for (position in amount.start until amount.endExclusive) consumed += position
    if (categoryIndex >= 0) consumed += categoryIndex
    val merchant = if (amount == null) {
        null
    } else {
        tokens.indices
            .filter { position ->
                position !in consumed &&
                    tokens[position].isNotEmpty() &&
                    tokens[position] !in SPOKEN_CURRENCY_WORDS &&
                    tokens[position] !in SPOKEN_MERCHANT_FILLER
            }
            .map { displayTokens[it] }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .takeIf { it.isNotBlank() }
    }

    return SpokenEntry(amountPaise = amount?.paise, merchant = merchant, category = category)
}

private fun parseDigitAmount(token: String): Long? {
    if (!SPOKEN_DIGITS.matches(token)) return null
    val result = QuickAddExpression.evaluate(token.replace(",", ""))
    val paise = (result as? QuickAddExpression.Result.Success)?.paise ?: return null
    return paise.takeIf { it > 0L }
}

private fun parseWordAmount(tokens: List<String>, start: Int): WordAmount? {
    var total = 0L
    var current = 0L
    var index = start
    var sawNumber = false
    while (index < tokens.size) {
        val token = tokens[index]
        val unit = NUMBER_UNIT_WORDS[token]
        val tens = NUMBER_TENS_WORDS[token]
        val scale = NUMBER_SCALE_WORDS[token]
        when {
            unit != null -> { current += unit; sawNumber = true; index++ }
            tens != null -> { current += tens; sawNumber = true; index++ }
            scale != null -> {
                val base = if (current == 0L) 1L else current
                if (base > Long.MAX_VALUE / scale) return null
                current = base * scale
                if (scale >= 1_000L) {
                    if (total > Long.MAX_VALUE - current) return null
                    total += current
                    current = 0L
                }
                sawNumber = true
                index++
            }
            token in NUMBER_GLUE_WORDS && sawNumber -> index++
            else -> break
        }
    }
    if (!sawNumber) return null
    val rupees = total + current
    if (rupees <= 0L) return null
    val result = QuickAddExpression.evaluate(rupees.toString())
    val paise = (result as? QuickAddExpression.Result.Success)?.paise ?: return null
    return WordAmount(paise, index)
}

/**
 * Owns the quick-add sheet state and the single insert through the
 * KharchaRepository seam. Save is honest: disabled until the amount parses
 * to a positive paise value, and a failed insert keeps the sheet open with
 * the error shown.
 */
class QuickAddViewModel(
    private val repository: KharchaRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val _uiState = MutableStateFlow(QuickAddUiState())
    val uiState: StateFlow<QuickAddUiState> = _uiState.asStateFlow()

    fun onAmountTextChange(text: String) {
        _uiState.update { it.copy(amountText = text, error = null) }
    }

    fun onKey(key: String) {
        _uiState.update { state ->
            when (key) {
                "⌫" -> state.copy(amountText = state.amountText.dropLast(1), error = null)
                "=" -> when (val result = QuickAddExpression.evaluate(state.amountText)) {
                    is QuickAddExpression.Result.Success ->
                        state.copy(amountText = QuickAddExpression.rupeesText(result.paise), error = null)
                    is QuickAddExpression.Result.Failure ->
                        state.copy(error = result.message)
                }
                else -> if (state.amountText.length >= 40) state
                else state.copy(amountText = state.amountText + key, error = null)
            }
        }
    }

    fun onMerchantChange(merchant: String) {
        _uiState.update { it.copy(merchant = merchant) }
    }

    fun onCategoryChange(category: String) {
        _uiState.update { it.copy(category = category) }
    }

    fun onKindChange(isIncome: Boolean) {
        _uiState.update { state ->
            if (state.isIncome == isIncome) return@update state
            val nextCategory = if (isIncome) {
                if (state.category == "Food" || state.category == "Other") "Income" else state.category
            } else {
                if (state.category == "Income") "Food" else state.category
            }
            state.copy(isIncome = isIncome, category = nextCategory)
        }
    }

    /** Fills whatever the spoken phrase gave us, leaving the rest untouched. */
    fun applySpokenEntry(text: String) {
        val entry = parseSpokenEntry(text)
        _uiState.update { state ->
            val amountText = entry.amountPaise?.let { QuickAddExpression.rupeesText(it) }
            state.copy(
                amountText = amountText ?: state.amountText,
                merchant = entry.merchant ?: state.merchant,
                category = entry.category ?: state.category,
                error = if (entry.amountPaise == null && entry.merchant == null && entry.category == null) {
                    "I heard \"${text.trim()}\" but couldn't pick out an amount."
                } else {
                    null
                },
            )
        }
    }

    fun consumeSaved() {
        _uiState.update { it.copy(saved = false) }
    }

    fun save() {
        val state = _uiState.value
        val amountPaise = state.amountPaise ?: return
        if (state.isSaving || amountPaise <= 0L) return
        _uiState.update { it.copy(isSaving = true, error = null) }
        viewModelScope.launch {
            try {
                val row = StoredTransaction(
                    id = 0L,
                    amountPaise = amountPaise,
                    merchant = state.merchant.trim().ifEmpty { "Manual entry" },
                    category = state.category,
                    isIncome = state.isIncome,
                    upiRef = null,
                    balancePaise = null,
                    accountMask = null,
                    bankName = null,
                    needsReview = false,
                    paymentMethod = "CASH",
                    note = null,
                    sender = "MANUAL",
                    timestampMs = nowMs(),
                    contentHash = "0", // Manual rows are exempt from the unique hash index.
                    isDeleted = false,
                )
                val ids = withContext(ioDispatcher) { repository.insertTransactions(listOf(row)) }
                if (ids.isNotEmpty() && ids.first() > 0L) {
                    _uiState.update { it.copy(isSaving = false, saved = true) }
                } else {
                    _uiState.update { it.copy(isSaving = false, error = "Couldn't save transaction. Nothing was saved.") }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isSaving = false, error = "Couldn't save transaction. ${e.message ?: "Try again."}")
                }
            }
        }
    }
}

fun quickAddViewModelFactory(repository: KharchaRepository): ViewModelProvider.Factory =
    kharchaViewModelFactory { QuickAddViewModel(repository) }

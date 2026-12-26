package io.kharcha.nativeapp.ui

import io.kharcha.engine.StoredTransaction
import io.kharcha.logic.CategoryModel
import io.kharcha.logic.CategoryRegistry
import io.kharcha.logic.CategorySuggestionGate
import io.kharcha.logic.CategorySuggestionInput
import io.kharcha.logic.CategorySuggestionTier
import io.kharcha.logic.CategorySuggestionTxLike
import io.kharcha.logic.ShareIntake
import io.kharcha.logic.ShareIntakeGuard
import io.kharcha.logic.ShareIntakeResult
import io.kharcha.logic.ShareOutcomeLike
import io.kharcha.logic.SharePaymentLike
import io.kharcha.logic.SharePrefill
import io.kharcha.logic.ShareRejectReason
import uniffi.kharcha_core.ParseOutcome

/**
 * One Android ACTION_SEND delivery. [sequence] makes re-delivery of identical
 * text a distinct event, so the shell navigates each share exactly once.
 */
data class SharedTextDelivery(val text: String, val sequence: Long)

/** Honest intake screen states, mirroring the JS route's IntakeState union. */
sealed interface ShareIntakeStage {
    data object Loading : ShareIntakeStage
    data object Veto : ShareIntakeStage
    data class NotPayment(val kind: String) : ShareIntakeStage
    data class Reject(val reason: ShareRejectReason) : ShareIntakeStage
    data object Duplicate : ShareIntakeStage
    data class Ready(val result: ShareIntakeResult, val text: String) : ShareIntakeStage {
        val prefill: SharePrefill? get() = (result as? ShareIntakeResult.Prefill)?.prefill
    }
}

/**
 * Pure helpers for the share-intake screen (the JS route's inline effect
 * logic). No Android types here: delivery, parsing and booking stay in
 * ShareIntakeScreen.kt.
 */
object ShareIntakeState {
    /**
     * Flattens a [ParseOutcome] into the resolver's [ShareOutcomeLike] shape.
     * `kind` is kept even without a payment so a parsed non-payment is named
     * honestly (the JS flat bridge nulls those; the resolver contract keeps
     * the kind).
     */
    fun shareOutcomeFrom(outcome: ParseOutcome?): ShareOutcomeLike? {
        if (outcome == null) return null
        val payment = outcome.payment?.payment
        return ShareOutcomeLike(
            kind = outcome.kind,
            payment = payment?.let { SharePaymentLike(it.amountPaise, it.merchant, it.isIncome) },
            amountPaise = payment?.amountPaise,
            merchant = payment?.merchant,
            isIncome = payment?.isIncome,
            secretContext = outcome.infoReasons.contains("secret_context"),
            infoReasons = outcome.infoReasons,
            reviewReasons = outcome.reviewReasons,
        )
    }

    /**
     * Resolves one delivered text into a screen stage. The guard is claimed
     * only for prefill/manual, exactly like the JS effect (veto, non-payment
     * and rejects stay inspectable on re-delivery; a second claim duplicates).
     */
    fun resolveStage(text: String, outcome: ParseOutcome?, guard: ShareIntakeGuard): ShareIntakeStage =
        when (val result = ShareIntake.resolveShareIntake(text = text, outcome = shareOutcomeFrom(outcome))) {
            ShareIntakeResult.Veto -> ShareIntakeStage.Veto
            is ShareIntakeResult.NotPayment -> ShareIntakeStage.NotPayment(result.kind)
            is ShareIntakeResult.Reject -> ShareIntakeStage.Reject(result.reason)
            is ShareIntakeResult.Manual ->
                if (guard.claim(result.key)) ShareIntakeStage.Ready(result, text) else ShareIntakeStage.Duplicate
            is ShareIntakeResult.Prefill ->
                if (guard.claim(result.key)) ShareIntakeStage.Ready(result, text) else ShareIntakeStage.Duplicate
        }

    /** Direct navigation without a share is an honest empty reject, not a spinner. */
    fun displayedStage(hasShareIntent: Boolean, stage: ShareIntakeStage): ShareIntakeStage =
        if (!hasShareIntent && stage == ShareIntakeStage.Loading) {
            ShareIntakeStage.Reject(ShareRejectReason.EMPTY)
        } else {
            stage
        }

    /**
     * Category suggestion for the prefill: only a preselect-tier suggestion
     * seeds the form; hints stay for the quick-add's own display. Income never
     * suggests.
     */
    fun suggestedCategoryFor(
        prefill: SharePrefill?,
        model: CategoryModel?,
        visibleNames: List<String>?,
    ): String? {
        if (prefill == null || prefill.isIncome) return null
        val suggestion = CategorySuggestionGate.suggestFor(
            CategorySuggestionInput(prefill.merchant, prefill.amountPaise, isIncome = false),
            model,
            visibleNames,
        ) ?: return null
        return if (suggestion.tier == CategorySuggestionTier.PRESELECT) suggestion.category else null
    }

    /** Seeds the quick-add form; a manual intake opens it empty (defaults only). */
    fun initialQuickAddState(prefill: SharePrefill?, suggestedCategory: String?): QuickAddUiState {
        if (prefill == null) return QuickAddUiState()
        return QuickAddUiState(
            amountText = QuickAddExpression.rupeesText(prefill.amountPaise),
            merchant = prefill.merchant,
            category = suggestedCategory ?: prefill.category
                ?: CategoryRegistry.BUILTIN_CATEGORIES.first().name,
            isIncome = prefill.isIncome,
        )
    }

    /** Trains the on-demand category model from eligible ledger rows. */
    fun categoryModelFrom(transactions: List<StoredTransaction>): CategoryModel =
        CategorySuggestionGate.buildCategoryModel(
            transactions.map {
                CategorySuggestionTxLike(
                    id = it.id,
                    merchant = it.merchant,
                    category = it.category,
                    amountPaise = it.amountPaise,
                    isIncome = it.isIncome,
                    needsReview = it.needsReview,
                    isDeleted = it.isDeleted,
                )
            },
        )

    fun visibleCategoryNames(): List<String> =
        CategoryRegistry.visibleCategories(CategoryRegistry.BUILTIN_CATEGORIES).map { it.name }
}

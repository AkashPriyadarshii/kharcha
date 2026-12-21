package io.kharcha.nativeapp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.ShareIntake
import io.kharcha.logic.ShareRejectReason
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaInitialTile
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaStatTile
import io.kharcha.nativeapp.ui.design.MoneyText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.kharcha_core.parseCaptureOutcome

// Session-lived exactly-once guard (mirrors the JS module-level guard):
// re-delivery of the same share (cold-start replay, onNewIntent re-emit) must
// not spawn a second draft.
private val shareIntakeSessionGuard = ShareIntake.createShareIntakeGuard()

/**
 * Share-intent quick-add (Android ACTION_SEND text/plain). Shared text is
 * parsed ONLY through the parse-only core binding ([parseCaptureOutcome]) -
 * never through the capture pipeline, which books. Booking happens
 * exclusively on the user's Save in [QuickAddSheet]'s confirm flow.
 */
@Composable
fun ShareIntakeRoute(
    repository: KharchaRepository,
    sharedText: String?,
    onDone: () -> Unit,
    stealth: Boolean = false,
) {
    var stage by remember { mutableStateOf<ShareIntakeStage>(ShareIntakeStage.Loading) }
    var processedHash by remember { mutableStateOf<String?>(null) }
    var suggestedCategory by remember { mutableStateOf<String?>(null) }
    var showQuickAdd by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(sharedText) {
        if (sharedText == null) return@LaunchedEffect
        val hash = ShareIntake.contentHashText(sharedText)
        if (processedHash == hash) return@LaunchedEffect
        processedHash = hash
        // Parse-only, capped like the JS bridge slice; a parse failure
        // degrades to manual entry, never to a booking.
        val outcome = withContext(Dispatchers.Default) {
            try {
                parseCaptureOutcome(
                    sharedText.take(ShareIntake.SHARE_TEXT_CAP),
                    "SHARE",
                    System.currentTimeMillis(),
                )
            } catch (_: Exception) {
                null
            }
        }
        stage = ShareIntakeState.resolveStage(sharedText, outcome, shareIntakeSessionGuard)
    }

    val displayed = ShareIntakeState.displayedStage(sharedText != null, stage)
    val prefill = (displayed as? ShareIntakeStage.Ready)?.prefill

    // Suggestion model is derived on demand from the live ledger; only a
    // preselect-tier result seeds the form (income never suggests).
    LaunchedEffect(prefill) {
        suggestedCategory = null
        if (prefill == null) return@LaunchedEffect
        suggestedCategory = withContext(Dispatchers.IO) {
            val model = runCatching {
                ShareIntakeState.categoryModelFrom(repository.liveTransactions())
            }.getOrNull()
            ShareIntakeState.suggestedCategoryFor(prefill, model, ShareIntakeState.visibleCategoryNames())
        }
    }

    val quickAddViewModel: QuickAddViewModel = viewModel(factory = quickAddViewModelFactory(repository))
    val quickAddState by quickAddViewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(quickAddState.saved) {
        if (quickAddState.saved) {
            quickAddViewModel.consumeSaved()
            showQuickAdd = false
            onDone()
        }
    }

    ShareIntakeScreen(
        stage = displayed,
        onReview = {
            // Seed the existing quick-add form; its Save is the booking tap.
            val initial = ShareIntakeState.initialQuickAddState(prefill, suggestedCategory)
            quickAddViewModel.onAmountTextChange(initial.amountText)
            quickAddViewModel.onMerchantChange(initial.merchant)
            quickAddViewModel.onCategoryChange(initial.category)
            quickAddViewModel.onKindChange(initial.isIncome)
            showQuickAdd = true
        },
        onDone = onDone,
        stealth = stealth,
    )

    if (showQuickAdd) {
        QuickAddSheet(
            state = quickAddState,
            onAmountChange = quickAddViewModel::onAmountTextChange,
            onKey = quickAddViewModel::onKey,
            onMerchantChange = quickAddViewModel::onMerchantChange,
            onCategoryChange = quickAddViewModel::onCategoryChange,
            onKindChange = quickAddViewModel::onKindChange,
            onSave = quickAddViewModel::save,
            onDismiss = { showQuickAdd = false },
        )
    }
}

@Composable
fun ShareIntakeScreen(
    stage: ShareIntakeStage,
    onReview: () -> Unit,
    onDone: () -> Unit,
    stealth: Boolean = false,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ShareHero(stage)
        if (stage is ShareIntakeStage.Ready) {
            stage.prefill?.let { prefill ->
                KharchaStatTile(
                    label = "Amount",
                    value = "",
                    footnote = prefill.merchant.takeIf { it.isNotBlank() },
                    valueContent = {
                        MoneyText(
                            paise = prefill.amountPaise,
                            stealth = stealth,
                            isIncome = prefill.isIncome,
                            style = MaterialTheme.typography.headlineMedium,
                        )
                    },
                )
            }
            KharchaCard {
                Text(
                    text = stage.text.take(ShareIntake.SHARE_TEXT_CAP),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            KharchaPill(
                text = "Review and add",
                selected = true,
                onClick = onReview,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        OutlinedButton(
            onClick = onDone,
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        ) {
            Text("Done")
        }
    }
}

/**
 * Stage hero: tone-tinted initial + the screen title + the stage's honest
 * message (which keeps the polite live-region semantics of the JS route).
 */
@Composable
private fun ShareHero(stage: ShareIntakeStage) {
    val extra = LocalKharchaExtraColors.current
    val tone = when (stage) {
        ShareIntakeStage.Loading -> MaterialTheme.colorScheme.onSurfaceVariant
        ShareIntakeStage.Veto -> extra.warn
        is ShareIntakeStage.NotPayment -> MaterialTheme.colorScheme.onSurfaceVariant
        is ShareIntakeStage.Reject -> MaterialTheme.colorScheme.onSurfaceVariant
        ShareIntakeStage.Duplicate -> MaterialTheme.colorScheme.onSurfaceVariant
        is ShareIntakeStage.Ready -> MaterialTheme.colorScheme.primary
    }
    val initial = when (stage) {
        ShareIntakeStage.Loading -> "…"
        ShareIntakeStage.Veto -> "!"
        is ShareIntakeStage.NotPayment -> "?"
        is ShareIntakeStage.Reject -> "!"
        ShareIntakeStage.Duplicate -> "↻"
        is ShareIntakeStage.Ready -> "₹"
    }
    KharchaCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KharchaInitialTile(text = initial, tint = tone)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("Add from shared text", style = MaterialTheme.typography.titleLarge)
                IntakeMessage(stageMessage(stage))
            }
        }
    }
}

/** Exact copy of each stage's existing message. */
private fun stageMessage(stage: ShareIntakeStage): String = when (stage) {
    ShareIntakeStage.Loading -> "Reading shared text…"
    ShareIntakeStage.Veto ->
        "This shared text looks like a code or secret, so Kharcha won’t prefill it into an expense. Nothing was added."
    is ShareIntakeStage.NotPayment ->
        "This shared text doesn’t look like a payment, so Kharcha won’t prefill it into an expense. Nothing was added."
    is ShareIntakeStage.Reject ->
        if (stage.reason == ShareRejectReason.TOO_LONG) {
            "This shared text is too long to add as an expense. Nothing was added."
        } else {
            "No shared text was received. Share text to Kharcha from another app and it will appear here."
        }
    ShareIntakeStage.Duplicate ->
        "You’ve already opened this shared text. Nothing was added twice."
    is ShareIntakeStage.Ready ->
        if (stage.prefill != null) {
            "We read an amount and merchant from the shared text. Review the prefilled expense — nothing is booked until you save it."
        } else {
            "We couldn’t read an amount from this text automatically, so add it manually. Nothing is booked until you save."
        }
}

@Composable
private fun IntakeMessage(message: String) {
    Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        // Mirrors the JS accessibilityLiveRegion="polite" on intake messages.
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

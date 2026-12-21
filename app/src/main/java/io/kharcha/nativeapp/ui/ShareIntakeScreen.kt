package io.kharcha.nativeapp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Add from shared text", style = MaterialTheme.typography.headlineMedium)
        when (stage) {
            ShareIntakeStage.Loading -> IntakeMessage("Reading shared text…")
            ShareIntakeStage.Veto -> IntakeMessage(
                "This shared text looks like a code or secret, so Kharcha won’t prefill it into an expense. Nothing was added.",
            )
            is ShareIntakeStage.NotPayment -> IntakeMessage(
                "This shared text doesn’t look like a payment, so Kharcha won’t prefill it into an expense. Nothing was added.",
            )
            is ShareIntakeStage.Reject -> IntakeMessage(
                if (stage.reason == ShareRejectReason.TOO_LONG) {
                    "This shared text is too long to add as an expense. Nothing was added."
                } else {
                    "No shared text was received. Share text to Kharcha from another app and it will appear here."
                },
            )
            ShareIntakeStage.Duplicate -> IntakeMessage(
                "You’ve already opened this shared text. Nothing was added twice.",
            )
            is ShareIntakeStage.Ready -> {
                IntakeMessage(
                    if (stage.prefill != null) {
                        "We read an amount and merchant from the shared text. Review the prefilled expense — nothing is booked until you save it."
                    } else {
                        "We couldn’t read an amount from this text automatically, so add it manually. Nothing is booked until you save."
                    },
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text(
                        text = stage.text.take(ShareIntake.SHARE_TEXT_CAP),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                Button(
                    onClick = onReview,
                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                ) {
                    Text("Review and add")
                }
            }
        }
        OutlinedButton(
            onClick = onDone,
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        ) {
            Text("Done")
        }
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

package io.kharcha.nativeapp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.Money
import io.kharcha.logic.SplitLogic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class SplitParticipant(
    val id: String,
    val name: String = "",
    val netRupees: String = "",
)

data class SettlementLine(
    val debtorName: String,
    val creditorName: String,
    val amountPaise: Long,
)

data class SplitUiState(
    val participants: List<SplitParticipant> = listOf(
        SplitParticipant(id = "p-1"),
        SplitParticipant(id = "p-2"),
    ),
    val prepared: SplitLogic.PreparedBalances? = null,
    val settlements: List<SettlementLine> = emptyList(),
    val sumBlocked: Boolean = false,
    /** True only while a save is in flight (button disabled, size reserved). */
    val isSaving: Boolean = false,
    val saveError: String? = null,
    /** The exact settlement lines already persisted; re-saving them stays disabled. */
    val savedLines: List<SettlementLine>? = null,
)

class SplitViewModel(
    private val repository: KharchaRepository?,
) : ViewModel() {
    private val stateFlow = MutableStateFlow(recompute(SplitUiState().participants))
    val uiState: StateFlow<SplitUiState> = stateFlow.asStateFlow()

    private var nextId = 3

    fun onNameChange(id: String, value: String) {
        updateParticipant(id) { it.copy(name = value) }
    }

    fun onBalanceChange(id: String, value: String) {
        updateParticipant(id) { it.copy(netRupees = value) }
    }

    fun onAddParticipant() {
        val participants = stateFlow.value.participants + SplitParticipant(id = "p-${nextId++}")
        scheduleRecompute(participants)
    }

    fun onRemoveParticipant(id: String) {
        val current = stateFlow.value.participants
        if (current.size <= 2) return
        scheduleRecompute(current.filterNot { it.id == id })
    }

    /**
     * Persist each settlement line through the existing insertTransactions
     * seam (no seam-v2 method needed, so no adapter gate). Payload mirrors
     * JS addManual: sender "MANUAL", paymentMethod "CASH", contentHash "0"
     * (exempt from the unique hash index), category/note from
     * SplitLogic.buildSettlementTxPayload. Honestly blocked when sums are
     * invalid/non-zero, already saving, or these exact lines were saved.
     */
    fun onSaveSettlements() {
        val repo = repository ?: run {
            stateFlow.update { it.copy(saveError = "Saving isn't available in this build yet.") }
            return
        }
        val current = stateFlow.value
        if (current.isSaving || current.settlements.isEmpty() || current.sumBlocked) return
        if (current.prepared?.hasInvalid == true) return
        if (current.savedLines == current.settlements) return
        val lines = current.settlements
        stateFlow.update { it.copy(isSaving = true, saveError = null) }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ok = try {
                val nowMs = System.currentTimeMillis()
                val rows = lines.mapIndexed { index, line ->
                    val payload = SplitLogic.buildSettlementTxPayload(
                        debtor = line.debtorName,
                        creditor = line.creditorName,
                        amountPaise = line.amountPaise,
                    )
                    StoredTransaction(
                        id = 0L,
                        amountPaise = payload.amountPaise,
                        merchant = payload.merchant,
                        category = payload.category,
                        isIncome = false,
                        upiRef = null,
                        balancePaise = null,
                        accountMask = null,
                        bankName = null,
                        needsReview = false,
                        paymentMethod = "CASH",
                        note = payload.note,
                        sender = "MANUAL",
                        timestampMs = nowMs + index,
                        contentHash = "0",
                        isDeleted = false,
                    )
                }
                val ids = repo.insertTransactions(rows)
                ids.size == rows.size && ids.all { it > 0L }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            stateFlow.update {
                if (ok) {
                    it.copy(isSaving = false, savedLines = lines, saveError = null)
                } else {
                    it.copy(
                        isSaving = false,
                        saveError = "Couldn't save settlements. Nothing was saved — try again.",
                    )
                }
            }
        }
    }

    private var recomputeJob: kotlinx.coroutines.Job? = null

    private fun scheduleRecompute(participants: List<SplitParticipant>) {
        recomputeJob?.cancel()
        recomputeJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val next = recompute(participants)
            stateFlow.update {
                it.copy(
                    participants = next.participants,
                    prepared = next.prepared,
                    settlements = next.settlements,
                    sumBlocked = next.sumBlocked,
                )
            }
        }
    }

    private fun updateParticipant(id: String, transform: (SplitParticipant) -> SplitParticipant) {
        val participants = stateFlow.value.participants.map { if (it.id == id) transform(it) else it }
        scheduleRecompute(participants)
    }

    // TODO(port): logic has no simplifyDebts port yet (Rust-only); greedy lines below are the wave-2 local solver.
    private fun recompute(participants: List<SplitParticipant>): SplitUiState {
        val drafts = participants.map {
            SplitLogic.BalanceDraft(id = it.id, name = it.name, netRupees = it.netRupees)
        }
        val prepared = SplitLogic.prepareBalancesForSettlement(drafts, Money::parseSignedRupeesToPaise)
        val blocked = !prepared.hasInvalid && prepared.hasNonZero && prepared.sumPaise != 0L
        val settlements = if (prepared.hasInvalid || prepared.hasNonZero.not() || prepared.sumPaise != 0L) {
            emptyList()
        } else {
            greedySettlements(prepared.parsed)
        }
        return SplitUiState(
            participants = participants,
            prepared = prepared,
            settlements = settlements,
            sumBlocked = blocked,
            isSaving = stateFlow.value.isSaving,
            saveError = stateFlow.value.saveError,
            savedLines = stateFlow.value.savedLines,
        )
    }

    private fun greedySettlements(parsed: List<SplitLogic.PreparedBalance>): List<SettlementLine> {
        val debtors = parsed.filter { it.netBalancePaise < 0 }
            .map { it.name to -it.netBalancePaise }.toMutableList()
        val creditors = parsed.filter { it.netBalancePaise > 0 }
            .map { it.name to it.netBalancePaise }.toMutableList()
        val lines = mutableListOf<SettlementLine>()
        while (debtors.isNotEmpty() && creditors.isNotEmpty()) {
            val (debtor, debt) = debtors[0]
            val (creditor, credit) = creditors[0]
            val amount = minOf(debt, credit)
            lines += SettlementLine(debtorName = debtor, creditorName = creditor, amountPaise = amount)
            if (debt == amount) debtors.removeAt(0) else debtors[0] = debtor to (debt - amount)
            if (credit == amount) creditors.removeAt(0) else creditors[0] = creditor to (credit - amount)
        }
        return lines
    }
}

fun splitViewModelFactory(repository: KharchaRepository?): androidx.lifecycle.ViewModelProvider.Factory =
    kharchaViewModelFactory { SplitViewModel(repository) }

@Composable
fun SplitRoute(
    repository: KharchaRepository?,
    modifier: Modifier = Modifier,
) {
    val viewModel: SplitViewModel = viewModel(factory = splitViewModelFactory(repository))
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    SplitScreen(
        uiState = uiState,
        onNameChange = viewModel::onNameChange,
        onBalanceChange = viewModel::onBalanceChange,
        onAddParticipant = viewModel::onAddParticipant,
        onRemoveParticipant = viewModel::onRemoveParticipant,
        onSaveSettlements = viewModel::onSaveSettlements,
        modifier = modifier,
    )
}

@Composable
fun SplitScreen(
    uiState: SplitUiState,
    onNameChange: (String, String) -> Unit,
    onBalanceChange: (String, String) -> Unit,
    onAddParticipant: () -> Unit,
    onRemoveParticipant: (String) -> Unit,
    modifier: Modifier = Modifier,
    onSaveSettlements: () -> Unit = {},
) {
    val prepared = uiState.prepared
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text = "Split", style = MaterialTheme.typography.headlineMedium)
        Text(
            text = "Enter each person's net balance: positive if they should receive money, negative if they owe.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        uiState.participants.forEachIndexed { index, participant ->
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Stacked full-width fields: stay usable at 320dp / 200% font.
                OutlinedTextField(
                    value = participant.name,
                    onValueChange = { onNameChange(participant.id, it) },
                    label = { Text(text = "Name") },
                    placeholder = { Text(text = "Person ${index + 1}") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .sizeIn(minHeight = 48.dp)
                        .semantics { contentDescription = "Participant ${index + 1} name" },
                )
                OutlinedTextField(
                    value = participant.netRupees,
                    onValueChange = { onBalanceChange(participant.id, it) },
                    label = { Text(text = "Balance (₹)") },
                    placeholder = { Text(text = "0") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .sizeIn(minHeight = 48.dp)
                        .semantics { contentDescription = "Participant ${index + 1} balance in rupees" },
                )
                if (uiState.participants.size > 2) {
                    TextButton(
                        onClick = { onRemoveParticipant(participant.id) },
                        modifier = Modifier.sizeIn(minHeight = 48.dp),
                    ) {
                        Text(text = "Remove")
                    }
                }
            }
        }
        OutlinedButton(
            onClick = onAddParticipant,
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        ) {
            Text(text = "Add participant")
        }

        if (prepared != null && prepared.hasInvalid) {
            // hasInvalid blocks settlement lines in the ViewModel — honest block, no partial math.
            Text(
                text = "Couldn't read the balance for ${prepared.invalidLabels.joinToString(", ")}. Fix it to see settlements.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.sizeIn(minHeight = 48.dp),
            )
        } else if (uiState.sumBlocked && prepared != null) {
            Text(
                text = "Balances add up to ${Money.formatPaise(prepared.sumPaise)} — they need to add up to ₹0 to settle.",
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.sizeIn(minHeight = 48.dp),
            )
        } else if (uiState.settlements.isNotEmpty()) {
            Text(text = "Settlements", style = MaterialTheme.typography.titleMedium)
            uiState.settlements.forEach { line ->
                val payload = SplitLogic.buildSettlementTxPayload(
                    debtor = line.debtorName,
                    creditor = line.creditorName,
                    amountPaise = line.amountPaise,
                )
                Text(
                    text = "${payload.merchant} — ${Money.formatPaise(line.amountPaise)}",
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                )
            }
            val alreadySaved = uiState.savedLines != null && uiState.savedLines == uiState.settlements
            Button(
                onClick = onSaveSettlements,
                enabled = !uiState.isSaving && !alreadySaved,
                modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
            ) {
                Text(
                    text = when {
                        uiState.isSaving -> "Saving…"
                        alreadySaved -> "Saved ✓"
                        uiState.settlements.size == 1 -> "Save settlement"
                        else -> "Save ${uiState.settlements.size} settlements"
                    },
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                )
            }
            if (uiState.saveError != null) {
                Text(
                    text = uiState.saveError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                )
            } else if (alreadySaved) {
                Text(
                    text = "Saved to your ledger as Transfer settlements.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else if (prepared != null && !prepared.hasNonZero) {
            Text(
                text = "Enter at least one non-zero balance to see who pays whom.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

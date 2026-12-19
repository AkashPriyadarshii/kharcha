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
import io.kharcha.logic.Money
import io.kharcha.logic.SplitLogic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
)

class SplitViewModel : ViewModel() {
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

    private var recomputeJob: kotlinx.coroutines.Job? = null

    private fun scheduleRecompute(participants: List<SplitParticipant>) {
        recomputeJob?.cancel()
        recomputeJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            stateFlow.value = recompute(participants)
        }
    }

    private fun updateParticipant(id: String, transform: (SplitParticipant) -> SplitParticipant) {
        val participants = stateFlow.value.participants.map { if (it.id == id) transform(it) else it }
        scheduleRecompute(participants)
    }

    // TODO(port): logic has no simplifyDebts port yet (Rust-only) and settlements aren't persisted.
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

@Composable
fun SplitRoute(modifier: Modifier = Modifier) {
    val viewModel: SplitViewModel = viewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    SplitScreen(
        uiState = uiState,
        onNameChange = viewModel::onNameChange,
        onBalanceChange = viewModel::onBalanceChange,
        onAddParticipant = viewModel::onAddParticipant,
        onRemoveParticipant = viewModel::onRemoveParticipant,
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
            Text(
                text = "Settlements here aren't saved yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (prepared != null && !prepared.hasNonZero) {
            Text(
                text = "Enter at least one non-zero balance to see who pays whom.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

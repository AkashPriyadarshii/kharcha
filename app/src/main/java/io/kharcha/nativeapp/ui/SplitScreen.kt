package io.kharcha.nativeapp.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.Money
import io.kharcha.logic.SplitLogic
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.MoneyText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Split + Settle Up, ported from `kharcha/app/(tabs)/split.tsx`.
 *
 * The JS screen keeps every piece of state in the component; here it lives in
 * [SplitViewModel] so configuration changes survive. Logged-row keys and payee
 * VPAs are deliberately never cleared when participants change (renaming must
 * not orphan a VPA or un-mark an already-booked settlement).
 */
class SplitViewModel(
    private val repository: KharchaRepository?,
) : ViewModel() {
    private var nextId = 3
    private val stateFlow = MutableStateFlow(initialState())
    val uiState: StateFlow<SplitUiState> = stateFlow.asStateFlow()

    init {
        refreshRecentExpenses()
        if (repository != null) {
            viewModelScope.launch {
                repository.transactionRevisions.drop(1).collect { refreshRecentExpenses() }
            }
        }
    }

    private fun initialState(): SplitUiState {
        val participants = listOf(SplitParticipant(id = "p-1"), SplitParticipant(id = "p-2"))
        val computation = computeSettlement(participants)
        return SplitUiState(
            participants = participants,
            prepared = computation.prepared,
            settlements = computation.settlements,
            sumBlocked = computation.sumBlocked,
            splitParts = splitPartsFor(billRupees = "", peopleInput = "3"),
        )
    }

    private fun newParticipant(): SplitParticipant = SplitParticipant(id = "p-${nextId++}")

    fun onModeChange(mode: SplitMode) {
        stateFlow.update { it.copy(mode = mode) }
    }

    fun onBillChange(value: String) {
        stateFlow.update {
            it.copy(billRupees = value, splitParts = splitPartsFor(value, it.peopleInput))
        }
    }

    fun onPeopleChange(value: String) {
        val sanitized = SplitScreenState.sanitizePeopleInput(value)
        stateFlow.update {
            it.copy(peopleInput = sanitized, splitParts = splitPartsFor(it.billRupees, sanitized))
        }
    }

    fun onPeopleStep(delta: Int) {
        stateFlow.update {
            val next = (SplitScreenState.peopleCount(it.peopleInput) + delta)
                .coerceIn(SplitScreenState.MIN_PEOPLE, SplitScreenState.MAX_PEOPLE)
            it.copy(
                peopleInput = next.toString(),
                splitParts = splitPartsFor(it.billRupees, next.toString()),
            )
        }
    }

    fun onPresetPeople(count: Int) {
        stateFlow.update {
            it.copy(
                peopleInput = count.toString(),
                splitParts = splitPartsFor(it.billRupees, count.toString()),
            )
        }
    }

    fun onUseRecent(expense: RecentExpense) {
        val rupees = SplitScreenState.rupeesText(expense.amountPaise)
        stateFlow.update {
            it.copy(billRupees = rupees, splitParts = splitPartsFor(rupees, it.peopleInput))
        }
    }

    fun onNameChange(id: String, value: String) = updateParticipants { participants ->
        participants.map { if (it.id == id) it.copy(name = value) else it }
    }

    fun onBalanceChange(id: String, value: String) = updateParticipants { participants ->
        participants.map { if (it.id == id) it.copy(netRupees = value) else it }
    }

    fun onToggleSign(id: String) = updateParticipants { participants ->
        participants.map {
            if (it.id == id) it.copy(netRupees = SplitScreenState.toggleSign(it.netRupees)) else it
        }
    }

    fun onAddParticipant() = updateParticipants { it + newParticipant() }

    fun onRemoveParticipant(id: String) = updateParticipants { participants ->
        if (participants.size <= 2) participants else participants.filterNot { it.id == id }
    }

    fun onResetParticipants() = applyParticipants(listOf(newParticipant(), newParticipant()))

    fun onVpaChange(creditorId: String, value: String) {
        stateFlow.update {
            it.copy(
                payeeVpaByCreditorId = it.payeeVpaByCreditorId + (creditorId to value),
                upiError = null,
            )
        }
    }

    fun onUpiError(message: String?) {
        stateFlow.update { it.copy(upiError = message) }
    }

    /**
     * Books one settlement row through the existing insert seam (JS `addManual`):
     * sender "MANUAL", paymentMethod "CASH", contentHash "0" (exempt from the
     * unique hash index), Transfer category and "Split settlement" note.
     */
    fun onLogSettlement(line: SettlementLine) {
        val rowKey = SplitScreenState.settlementRowKey(line)
        val current = stateFlow.value
        if (rowKey in current.loggedKeys || rowKey in current.loggingKeys) return
        val repo = repository
        if (repo == null) {
            stateFlow.update { it.copy(logError = "Logging isn't available in this build yet.") }
            return
        }
        stateFlow.update {
            it.copy(loggingKeys = it.loggingKeys + rowKey, logError = null)
        }
        viewModelScope.launch(Dispatchers.IO) {
            val saved = try {
                val ids = repo.insertTransactions(listOf(settlementRow(line)))
                ids.size == 1 && ids.first() > 0L
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            stateFlow.update {
                if (saved) {
                    it.copy(
                        loggingKeys = it.loggingKeys - rowKey,
                        loggedKeys = it.loggedKeys + rowKey,
                    )
                } else {
                    it.copy(
                        loggingKeys = it.loggingKeys - rowKey,
                        logError = "Couldn't log this settlement. Nothing was saved — try again.",
                    )
                }
            }
            if (saved) refreshRecentExpenses()
        }
    }

    private fun settlementRow(line: SettlementLine): StoredTransaction {
        val payload = SplitScreenState.settlementPayload(line)
        return StoredTransaction(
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
            timestampMs = System.currentTimeMillis(),
            contentHash = "0",
            isDeleted = false,
        )
    }

    private fun refreshRecentExpenses() {
        val repo = repository ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val recent = try {
                repo.liveTransactions()
                    .filter { !it.isDeleted && !it.isIncome && it.amountPaise > 0 }
                    .sortedByDescending { it.timestampMs }
                    .take(4)
                    .map { RecentExpense(id = it.id, merchant = it.merchant, amountPaise = it.amountPaise) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            stateFlow.update { it.copy(recentExpenses = recent) }
        }
    }

    private fun splitPartsFor(billRupees: String, peopleInput: String): List<Long> {
        val billPaise = Money.parseRupeesToPaise(billRupees) ?: 0L
        return SplitScreenState.splitBill(billPaise, SplitScreenState.peopleCount(peopleInput))
    }

    private fun updateParticipants(transform: (List<SplitParticipant>) -> List<SplitParticipant>) {
        applyParticipants(transform(stateFlow.value.participants))
    }

    private fun applyParticipants(participants: List<SplitParticipant>) {
        val computation = computeSettlement(participants)
        stateFlow.update {
            it.copy(
                participants = participants,
                prepared = computation.prepared,
                settlements = computation.settlements,
                sumBlocked = computation.sumBlocked,
            )
        }
    }

    private fun computeSettlement(participants: List<SplitParticipant>): SettlementComputation {
        val drafts = participants.map {
            SplitLogic.BalanceDraft(id = it.id, name = it.name, netRupees = it.netRupees)
        }
        val prepared = SplitLogic.prepareBalancesForSettlement(
            drafts,
            Money::parseSignedRupeesToPaise,
        )
        val blocked = !prepared.hasInvalid && prepared.hasNonZero && prepared.sumPaise != 0L
        val settlements = if (prepared.hasInvalid || !prepared.hasNonZero || prepared.sumPaise != 0L) {
            emptyList()
        } else {
            simplifyDebts(prepared.parsed)
        }
        return SettlementComputation(prepared, settlements, blocked)
    }

    /**
     * Same greedy pass as the JS fallback `simplifyDebts`: largest debtor pays
     * largest creditor each round (stable descending sort). The Rust solver is
     * not part of the Kotlin logic module yet, so this is the local equivalent.
     */
    private fun simplifyDebts(parsed: List<SplitLogic.PreparedBalance>): List<SettlementLine> {
        data class Obligation(val id: String, val name: String, val amount: Long)

        val debtors = parsed.filter { it.netBalancePaise < 0 }
            .map { Obligation(it.id, it.name, -it.netBalancePaise) }
            .toMutableList()
        val creditors = parsed.filter { it.netBalancePaise > 0 }
            .map { Obligation(it.id, it.name, it.netBalancePaise) }
            .toMutableList()
        val lines = mutableListOf<SettlementLine>()
        while (debtors.isNotEmpty() && creditors.isNotEmpty()) {
            debtors.sortByDescending { it.amount }
            creditors.sortByDescending { it.amount }
            val debtor = debtors.removeAt(0)
            val creditor = creditors.removeAt(0)
            val pay = minOf(debtor.amount, creditor.amount)
            lines += SettlementLine(
                debtorId = debtor.id,
                debtorName = debtor.name,
                creditorId = creditor.id,
                creditorName = creditor.name,
                amountPaise = pay,
            )
            if (debtor.amount > pay) {
                debtors += Obligation(debtor.id, debtor.name, debtor.amount - pay)
            }
            if (creditor.amount > pay) {
                creditors += Obligation(creditor.id, creditor.name, creditor.amount - pay)
            }
        }
        return lines
    }
}

private data class SettlementComputation(
    val prepared: SplitLogic.PreparedBalances,
    val settlements: List<SettlementLine>,
    val sumBlocked: Boolean,
)

fun splitViewModelFactory(repository: KharchaRepository?): androidx.lifecycle.ViewModelProvider.Factory =
    kharchaViewModelFactory { SplitViewModel(repository) }

/** Single masking boundary for Split's inline money figures. */
private fun splitMoney(paise: Long, stealth: Boolean): String =
    if (stealth) "•••••" else Money.formatPaise(paise)

/** Callbacks the stateless screen raises; the route wires them to the ViewModel. */
data class SplitActions(
    val onModeChange: (SplitMode) -> Unit,
    val onBillChange: (String) -> Unit,
    val onPeopleChange: (String) -> Unit,
    val onPeopleStep: (Int) -> Unit,
    val onPresetPeople: (Int) -> Unit,
    val onUseRecent: (RecentExpense) -> Unit,
    val onNameChange: (String, String) -> Unit,
    val onBalanceChange: (String, String) -> Unit,
    val onToggleSign: (String) -> Unit,
    val onAddParticipant: () -> Unit,
    val onRemoveParticipant: (String) -> Unit,
    val onResetParticipants: () -> Unit,
    val onVpaChange: (String, String) -> Unit,
    val onPayViaUpi: (SettlementLine, String) -> Unit,
    val onLogSettlement: (SettlementLine) -> Unit,
)

@Composable
fun SplitRoute(
    repository: KharchaRepository?,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
) {
    val viewModel: SplitViewModel = viewModel(factory = splitViewModelFactory(repository))
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val actions = remember(viewModel, context) {
        SplitActions(
            onModeChange = viewModel::onModeChange,
            onBillChange = viewModel::onBillChange,
            onPeopleChange = viewModel::onPeopleChange,
            onPeopleStep = viewModel::onPeopleStep,
            onPresetPeople = viewModel::onPresetPeople,
            onUseRecent = viewModel::onUseRecent,
            onNameChange = viewModel::onNameChange,
            onBalanceChange = viewModel::onBalanceChange,
            onToggleSign = viewModel::onToggleSign,
            onAddParticipant = viewModel::onAddParticipant,
            onRemoveParticipant = viewModel::onRemoveParticipant,
            onResetParticipants = viewModel::onResetParticipants,
            onVpaChange = viewModel::onVpaChange,
            onPayViaUpi = { line, rawVpa ->
                val validation = SplitScreenState.vpaError(rawVpa)
                if (validation != null) {
                    viewModel.onUpiError(validation)
                } else {
                    viewModel.onUpiError(null)
                    val uri = SplitScreenState.buildUpiUri(line.creditorName, rawVpa, line.amountPaise)
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
                    } catch (e: ActivityNotFoundException) {
                        viewModel.onUpiError(SplitScreenState.upiLaunchError(e.message))
                    } catch (e: Exception) {
                        viewModel.onUpiError(SplitScreenState.upiLaunchError(e.message))
                    }
                }
            },
            onLogSettlement = viewModel::onLogSettlement,
        )
    }
    SplitScreen(uiState = uiState, actions = actions, modifier = modifier, stealth = stealth)
}

@Composable
fun SplitScreen(
    uiState: SplitUiState,
    actions: SplitActions,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .imePadding()
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text = "Split", style = MaterialTheme.typography.headlineMedium)
        SplitModeCapsule(
            selectedMode = uiState.mode,
            onModeChange = actions.onModeChange,
        )
        when (uiState.mode) {
            SplitMode.SPLIT -> SplitBillCard(uiState, actions, stealth)
            SplitMode.SETTLE -> SettleUpCard(uiState, actions, stealth)
        }
    }
}

@Composable
private fun SplitModeCapsule(
    selectedMode: SplitMode,
    onModeChange: (SplitMode) -> Unit,
) {
    val extra = LocalKharchaExtraColors.current
    val pillShape = RoundedCornerShape(12.dp)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = pillShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, extra.hairline),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf(
                SplitMode.SPLIT to "Split Bill",
                SplitMode.SETTLE to "Settle Up",
            ).forEach { (mode, label) ->
                val selected = selectedMode == mode
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(pillShape)
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            onClick = { onModeChange(mode) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = pillShape,
                        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SplitBillCard(state: SplitUiState, actions: SplitActions, stealth: Boolean) {
    val billPaise = Money.parseRupeesToPaise(state.billRupees) ?: 0L
    val people = SplitScreenState.peopleCount(state.peopleInput)
    val extra = LocalKharchaExtraColors.current
    val pillShape = RoundedCornerShape(12.dp)
    KharchaCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(text = "Split a Bill", style = MaterialTheme.typography.titleMedium)
            val fontScale = LocalDensity.current.fontScale
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val compactSideBySide = maxWidth >= 280.dp && fontScale < 1.3f
                if (compactSideBySide) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "Total (₹)",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            OutlinedTextField(
                                value = state.billRupees,
                                onValueChange = actions.onBillChange,
                                placeholder = {
    Text(
        text = "0",
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
    )
},
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Decimal,
                                    imeAction = ImeAction.Done,
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .semantics { contentDescription = "Total bill amount in rupees" },
                            )
                        }
                        Column(
                            modifier = Modifier.width(148.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "People",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Surface(
                                    onClick = { actions.onPeopleStep(-1) },
                                    enabled = people > SplitScreenState.MIN_PEOPLE,
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, extra.hairline),
                                    modifier = Modifier
                                        .width(48.dp)
                                        .heightIn(min = 48.dp)
                                        .semantics { contentDescription = "Decrease people" },
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = "−",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (people > SplitScreenState.MIN_PEOPLE) {
                                                MaterialTheme.colorScheme.onSurface
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                            },
                                        )
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, extra.hairline),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        BasicTextField(
                                            value = state.peopleInput,
                                            onValueChange = actions.onPeopleChange,
                                            singleLine = true,
                                            textStyle = MaterialTheme.typography.titleMedium.copy(
                                                color = MaterialTheme.colorScheme.onSurface,
                                                textAlign = TextAlign.Center,
                                                fontFeatureSettings = "tnum",
                                            ),
                                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                            keyboardOptions = KeyboardOptions(
                                                keyboardType = KeyboardType.Number,
                                                imeAction = ImeAction.Done,
                                            ),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 2.dp)
                                                .semantics { contentDescription = "Number of people" },
                                        )
                                    }
                                }
                                Surface(
                                    onClick = { actions.onPeopleStep(1) },
                                    enabled = people < SplitScreenState.MAX_PEOPLE,
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, extra.hairline),
                                    modifier = Modifier
                                        .width(48.dp)
                                        .heightIn(min = 48.dp)
                                        .semantics { contentDescription = "Increase people" },
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = "+",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (people < SplitScreenState.MAX_PEOPLE) {
                                                MaterialTheme.colorScheme.onSurface
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                            },
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                listOf(2, 3, 4, 5).forEach { preset ->
                                    val selected = people == preset
                                    val presetShape = RoundedCornerShape(12.dp)
                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .clip(presetShape)
                                            .selectable(
                                                selected = selected,
                                                role = Role.Button,
                                                onClick = { actions.onPresetPeople(preset) },
                                            ),
                                        shape = presetShape,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.surface
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant
                                        },
                                        border = BorderStroke(
                                            width = if (selected) 1.5.dp else 1.dp,
                                            color = if (selected) MaterialTheme.colorScheme.primary else extra.hairline,
                                        ),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = preset.toString(),
                                                style = MaterialTheme.typography.labelLarge.copy(
                                                    fontFeatureSettings = "tnum",
                                                ),
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                                color = if (selected) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurface
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(
                            value = state.billRupees,
                            onValueChange = actions.onBillChange,
                            label = { Text("Total (₹)") },
                            placeholder = {
    Text(
        text = "0",
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
    )
},
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Decimal,
                                imeAction = ImeAction.Done,
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .semantics { contentDescription = "Total bill amount in rupees" },
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = { actions.onPeopleStep(-1) },
                                enabled = people > SplitScreenState.MIN_PEOPLE,
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier.width(48.dp).heightIn(min = 48.dp),
                            ) {
                                Text("−")
                            }
                            OutlinedTextField(
                                value = state.peopleInput,
                                onValueChange = actions.onPeopleChange,
                                label = { Text("People") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number,
                                    imeAction = ImeAction.Done,
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .semantics { contentDescription = "Number of people" },
                            )
                            OutlinedButton(
                                onClick = { actions.onPeopleStep(1) },
                                enabled = people < SplitScreenState.MAX_PEOPLE,
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier.width(48.dp).heightIn(min = 48.dp),
                            ) {
                                Text("+")
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(2, 3, 4, 5).forEach { preset ->
                                val selected = people == preset
                                val presetShape = RoundedCornerShape(12.dp)
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .clip(presetShape)
                                        .selectable(
                                            selected = selected,
                                            role = Role.Button,
                                            onClick = { actions.onPresetPeople(preset) },
                                        ),
                                    shape = presetShape,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.surface
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    },
                                    border = BorderStroke(
                                        width = if (selected) 1.5.dp else 1.dp,
                                        color = if (selected) MaterialTheme.colorScheme.primary else extra.hairline,
                                    ),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = preset.toString(),
                                            style = MaterialTheme.typography.labelLarge.copy(
                                                fontFeatureSettings = "tnum",
                                            ),
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (state.recentExpenses.isNotEmpty()) {
                Text(text = "Pick from recent", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.recentExpenses.forEach { expense ->
                        val selected = billPaise == expense.amountPaise
                        Surface(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(pillShape)
                                .clickable(
                                    role = Role.Button,
                                    onClick = { actions.onUseRecent(expense) },
                                ),
                            shape = pillShape,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                            border = if (selected) null else BorderStroke(1.dp, extra.hairline),
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            ) {
                                Text(
                                    text = "${expense.merchant} ${splitMoney(expense.amountPaise, stealth)}",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFeatureSettings = "tnum",
                                    ),
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
            if (billPaise <= 0L) {
                Text(
                    text = "Enter a total bill amount to see each person's share.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (state.splitParts.isNotEmpty()) {
                val perPerson = state.splitParts.first()
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${splitMoney(perPerson, stealth)} / person",
                                style = MaterialTheme.typography.headlineSmall.copy(
                                    fontFeatureSettings = "tnum",
                                ),
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "$people people",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            state.splitParts.withIndex().forEach { indexed ->
                                Surface(
                                    shape = pillShape,
                                    color = MaterialTheme.colorScheme.surface,
                                ) {
                                    Text(
                                        text = "P${indexed.index + 1}: ${splitMoney(indexed.value, stealth)}",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontFeatureSettings = "tnum",
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettleUpCard(state: SplitUiState, actions: SplitActions, stealth: Boolean) {
    val prepared = state.prepared
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = "Settle Up", style = MaterialTheme.typography.titleMedium)
            TextButton(
                onClick = actions.onResetParticipants,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text("Reset")
            }
        }
        state.participants.forEachIndexed { index, participant ->
            val rawBalance = participant.netRupees.trim()
            val negative = rawBalance.startsWith("-")
            val balanceError = rawBalance.isNotEmpty() && Money.parseSignedRupeesToPaise(rawBalance) == null
            val label = participant.name.ifBlank { "Participant ${index + 1}" }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = participant.name,
                    onValueChange = { actions.onNameChange(participant.id, it) },
                    label = { Text("Name") },
                    placeholder = { Text("Person ${index + 1}") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .semantics { contentDescription = "Participant ${index + 1} name" },
                )
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { actions.onToggleSign(participant.id) },
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.width(48.dp).heightIn(min = 48.dp),
                    ) {
                        Text(if (negative) "−" else "+")
                    }
                    OutlinedTextField(
                        value = participant.netRupees,
                        onValueChange = { actions.onBalanceChange(participant.id, it) },
                        label = { Text("Balance (₹)") },
                        placeholder = { Text("0") },
                        singleLine = true,
                        isError = balanceError,
                        supportingText = if (balanceError) {
                            { Text("Enter a valid number, e.g. 100") }
                        } else {
                            null
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Decimal,
                            imeAction = ImeAction.Done,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .semantics {
                                contentDescription = "$label net balance in rupees"
                            },
                    )
                    if (state.participants.size > 2) {
                        OutlinedButton(
                            onClick = { actions.onRemoveParticipant(participant.id) },
                            contentPadding = PaddingValues(0.dp),
                            modifier = Modifier.width(48.dp).heightIn(min = 48.dp),
                        ) {
                            Text("×")
                        }
                    }
                }
            }
        }
        OutlinedButton(
            onClick = actions.onAddParticipant,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text("+ Add person")
        }
        if (state.settlements.isNotEmpty()) {
            Text(
                text = "Optional: add each payee's UPI ID (VPA) below if your UPI app requires it to prefill payments.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        when {
            prepared != null && prepared.hasInvalid -> WarningPill(
                text = "Enter a valid net balance for ${prepared.invalidLabels.joinToString(", ")}. " +
                    "Settlements are blocked until then.",
            )
            state.sumBlocked && prepared != null -> WarningPill(
                text = "Off by ${splitMoney(kotlin.math.abs(prepared.sumPaise), stealth)} — " +
                    "net balances must sum to ₹0.",
            )
            state.settlements.isEmpty() -> Text(
                text = if (prepared?.hasNonZero == true) {
                    "Everyone is settled up."
                } else {
                    "Enter each person's net balance (+owed, -owes) to simplify debts."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> state.settlements.forEach { line ->
                key(SplitScreenState.settlementRowKey(line)) {
                    SettlementRow(line = line, state = state, actions = actions, stealth = stealth)
                }
            }
        }
        val combinedError = listOfNotNull(
            state.upiError?.takeIf { it.isNotBlank() },
            state.logError?.takeIf { it.isNotBlank() },
        ).distinct().joinToString("\n").takeIf { it.isNotEmpty() }
        combinedError?.let { WarningPill(text = it, isError = true) }
    }
}

@Composable
private fun SettlementRow(
    line: SettlementLine,
    state: SplitUiState,
    actions: SplitActions,
    stealth: Boolean,
) {
    val rowKey = SplitScreenState.settlementRowKey(line)
    val isLogged = rowKey in state.loggedKeys
    val isLogging = rowKey in state.loggingKeys
    val vpa = state.payeeVpaByCreditorId[line.creditorId].orEmpty()
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "${line.debtorName} pays ${line.creditorName}",
                style = MaterialTheme.typography.bodyMedium,
            )
            MoneyText(
                paise = line.amountPaise,
                stealth = stealth,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            OutlinedTextField(
                value = vpa,
                onValueChange = { actions.onVpaChange(line.creditorId, it) },
                label = { Text("UPI ID (optional)") },
                placeholder = { Text("${line.creditorName} UPI ID (optional)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .semantics { contentDescription = "Optional payee UPI ID for ${line.creditorName}" },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { actions.onPayViaUpi(line, vpa) },
                    enabled = !isLogging,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text("Pay via UPI")
                }
                Button(
                    onClick = { actions.onLogSettlement(line) },
                    enabled = !isLogged && !isLogging,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text(
                        text = when {
                            isLogged -> "Logged ✓"
                            isLogging -> "Logging..."
                            else -> "Log settlement"
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun WarningPill(text: String, isError: Boolean = true) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (isError) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = if (isError) {
                MaterialTheme.colorScheme.onErrorContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }
}

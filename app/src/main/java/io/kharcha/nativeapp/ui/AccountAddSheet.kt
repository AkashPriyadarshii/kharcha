package io.kharcha.nativeapp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.kharcha.logic.Money

enum class AccountFormType(val label: String) {
    BANK("Bank"),
    CARD("Card"),
    LOAN("Loan"),
    WALLET("Wallet"),
}

data class AccountDraft(
    val key: String,
    val type: AccountFormType,
    val creditLimitPaise: Long?,
    val statementDay: Int?,
)

private val STATEMENT_PRESETS = listOf(1 to "1st", 15 to "15th")

/**
 * Add-account sheet. Validation and the canonical key preview are the same
 * pure rules as the JS screen ([accountKeyPreview], [validateAccountInput],
 * [parseStatementDayInput]). [onSave] returns an error message to display,
 * or null when the draft was accepted (the sheet then dismisses). The
 * repository currently has no account insert method, so the route's
 * [onSave] reports that instead of pretending to persist.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountAddSheet(
    existingKeys: Set<String>,
    onDismiss: () -> Unit,
    onSave: (AccountDraft) -> String?,
) {
    var bankName by rememberSaveable { mutableStateOf("") }
    var mask by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf(AccountFormType.BANK) }
    var creditLimitText by rememberSaveable { mutableStateOf("") }
    var statementDayText by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    val isCardLoan = type == AccountFormType.CARD || type == AccountFormType.LOAN
    val preview = accountKeyPreview(bankName, mask)
    val liveValidation = validateAccountInput(bankName, mask, existingKeys)

    fun submit() {
        val validation = validateAccountInput(bankName, mask, existingKeys)
        if (validation != null) {
            error = validation.message
            return
        }
        var creditLimitPaise: Long? = null
        if (isCardLoan && creditLimitText.isNotBlank()) {
            val parsed = Money.parseRupeesToPaise(creditLimitText)
            if (parsed == null || parsed <= 0L) {
                error = "Enter a valid credit limit"
                return
            }
            creditLimitPaise = parsed
        }
        var statementDay: Int? = null
        if (isCardLoan) {
            when (val parsedDay = parseStatementDayInput(statementDayText)) {
                StatementDayParse.Invalid -> {
                    error = "Enter a day from 1 to 28"
                    return
                }
                is StatementDayParse.Ok -> statementDay = parsedDay.value
            }
        }
        val key = accountKeyPreview(bankName, mask) ?: return
        val saveError = onSave(AccountDraft(key, type, creditLimitPaise, statementDay))
        if (saveError != null) error = saveError else onDismiss()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text = "Add account", style = MaterialTheme.typography.titleLarge)

            OutlinedTextField(
                value = bankName,
                onValueChange = { bankName = it; error = null },
                label = { Text("Bank name") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = mask,
                onValueChange = { mask = maskInput(it); error = null },
                label = { Text("Last digits") },
                supportingText = { Text("Last 4 digits, if you know them. A bank name alone is enough.") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            Text(
                text = "Canonical key preview",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = preview ?: "Add a bank name or last digits",
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontFeatureSettings = "tnum",
                ),
                color = if (preview != null) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )

            Text(text = "Type", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AccountFormType.entries.forEach { option ->
                    FilterChip(
                        selected = type == option,
                        onClick = { type = option; error = null },
                        label = { Text(option.label) },
                        modifier = Modifier.sizeIn(minHeight = 48.dp),
                    )
                }
            }

            if (isCardLoan) {
                OutlinedTextField(
                    value = creditLimitText,
                    onValueChange = { creditLimitText = it; error = null },
                    label = { Text("Credit limit (optional)") },
                    placeholder = { Text("₹0") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(text = "Statement day (optional)", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    STATEMENT_PRESETS.forEach { (day, label) ->
                        FilterChip(
                            selected = statementDayText.trim() == day.toString(),
                            onClick = { statementDayText = day.toString(); error = null },
                            label = { Text(label) },
                            modifier = Modifier.sizeIn(minHeight = 48.dp),
                        )
                    }
                    OutlinedTextField(
                        value = statementDayText,
                        onValueChange = { text ->
                            statementDayText = text.filter { it in '0'..'9' }.take(2)
                            error = null
                        },
                        placeholder = { Text("Other day") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    text = "Day of the month, 1 to 28.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            error?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Button(
                onClick = { submit() },
                enabled = liveValidation == null,
                modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
            ) {
                Text("Add account")
            }
            if (liveValidation == null) {
                Text(
                    text = "Account details are read-only in this build: the repository has no account insert method.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

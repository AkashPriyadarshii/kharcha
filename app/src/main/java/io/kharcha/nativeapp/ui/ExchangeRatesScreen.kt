package io.kharcha.nativeapp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.kharcha.data.DEFAULT_EXCHANGE_RATES
import io.kharcha.data.ExchangeRateStore
import io.kharcha.data.ExchangeRates
import io.kharcha.data.RATE_SCALE
import io.kharcha.data.SettingsStore
import io.kharcha.data.formatScaledRate
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import kotlinx.coroutines.launch

/**
 * Exchange-rates settings sub-screen: manual rates only (no network), one row
 * per currency the ledger uses plus a few common ones, a base-currency
 * selector and a live "1 USD = 83.20 INR" preview per row. Saves go through
 * [ExchangeRateStore] under `exchange.rates.v1`.
 *
 * Hosted from the Profile hub in place (no nav route of its own) so the
 * profile screen owns the back behavior; see ProfileScreen.
 */
@Composable
fun ExchangeRatesRoute(
    settingsStore: SettingsStore?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    ledgerCurrencies: List<String> = emptyList(),
) {
    val store = remember(settingsStore) { ExchangeRateStore(settingsStore) }
    val ratesFlow = remember(store) { store.ratesFlow() }
    val saved by ratesFlow.collectAsStateWithLifecycle(initialValue = DEFAULT_EXCHANGE_RATES)
    val scope = rememberCoroutineScope()
    val options = remember(ledgerCurrencies) { currencyOptions(ledgerCurrencies) }
    ExchangeRatesScreen(
        saved = saved,
        currencyOptions = options,
        onSave = { rates -> scope.launch { store.setRates(rates) } },
        onReset = { scope.launch { store.resetRates() } },
        onBack = onBack,
        modifier = modifier,
    )
}

@Composable
fun ExchangeRatesScreen(
    saved: ExchangeRates,
    currencyOptions: List<String>,
    onSave: (ExchangeRates) -> Unit,
    onReset: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extra = LocalKharchaExtraColors.current
    // Drafts reset whenever the persisted rates change (save, reset or an
    // outside write), so the fields never show values the store does not have.
    var base by remember(saved) { mutableStateOf(saved.base) }
    var drafts by remember(saved) {
        mutableStateOf(saved.rates.mapValues { (_, rate) -> formatScaledRate(rate) })
    }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val foreignCurrencies = remember(currencyOptions, base) {
        currencyOptions.filter { it != base }
    }
    val draftRates = remember(base, drafts) { ratesFromDrafts(base, drafts) }
    val allDraftsValid = remember(drafts) { draftsValid(drafts) }
    val dirty = draftRates != saved

    fun selectBase(code: String) {
        if (code == base) return
        val (nextBase, nextDrafts) = rebaseDrafts(base, drafts, code)
        base = nextBase
        drafts = nextDrafts
        statusMessage = null
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TextButton(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
            Text(text = "Back")
        }
        Text(
            text = "Exchange rates",
            style = MaterialTheme.typography.headlineMedium,
        )
        Text(
            text = "Manual rates only - no network. Enter what 1 unit of each " +
                "currency is worth in your base currency; ledger totals convert into the base.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = savedRatesSummary(saved),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        KharchaSectionHeader(title = "Base currency")
        KharchaCard {
            Text(
                text = "The base always has a rate of 1. Switch to re-express the rates below.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                currencyOptions.forEach { code ->
                    KharchaPill(
                        text = code,
                        selected = code == base,
                        selectable = true,
                        onClick = { selectBase(code) },
                    )
                }
            }
        }

        KharchaSectionHeader(title = "Rates", count = foreignCurrencies.size)
        KharchaCard {
            if (foreignCurrencies.isEmpty()) {
                Text(
                    text = "No other currencies to configure.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                foreignCurrencies.forEachIndexed { index, code ->
                    if (index > 0) HorizontalDivider(color = extra.hairline)
                    CurrencyRateRow(
                        base = base,
                        currency = code,
                        draft = drafts[code].orEmpty(),
                        savedRate = saved.rates[code],
                        onDraftChange = { text ->
                            drafts = drafts + (code to text)
                            statusMessage = null
                        },
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = {
                    onSave(draftRates)
                    statusMessage = "Rates saved."
                },
                enabled = allDraftsValid && dirty,
                modifier = Modifier.sizeIn(minHeight = 48.dp),
            ) {
                Text(text = "Save rates")
            }
            TextButton(
                onClick = {
                    onReset()
                    statusMessage = "Reset to defaults."
                },
                enabled = saved != DEFAULT_EXCHANGE_RATES,
                modifier = Modifier.sizeIn(minHeight = 48.dp),
            ) {
                Text(text = "Reset")
            }
        }
        if (!allDraftsValid) {
            Text(
                text = "Fix the invalid rates before saving.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        statusMessage?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun CurrencyRateRow(
    base: String,
    currency: String,
    draft: String,
    savedRate: Long?,
    onDraftChange: (String) -> Unit,
) {
    val check = remember(draft) { checkRateDraft(draft) }
    val warnColor = LocalKharchaExtraColors.current.warn
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = currency,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            if (savedRate != null) {
                Text(
                    text = "saved ${formatScaledRate(savedRate)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        OutlinedTextField(
            value = draft,
            onValueChange = onDraftChange,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            singleLine = true,
            placeholder = { Text(text = "1.00") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            isError = check is RateDraftCheck.Invalid,
            supportingText = {
                when (check) {
                    RateDraftCheck.Empty -> Text(text = NO_RATE_HINT)
                    is RateDraftCheck.Invalid -> Text(text = check.message)
                    is RateDraftCheck.Ok -> {
                        val isExtreme = check.rateScaled > 1_000L * RATE_SCALE ||
                            check.rateScaled < RATE_SCALE / 10_000L
                        if (isExtreme) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(text = ratePreview(base, currency, check.rateScaled))
                                Text(
                                    text = "Unusual rate — double-check before saving.",
                                    color = warnColor,
                                )
                            }
                        } else {
                            Text(text = ratePreview(base, currency, check.rateScaled))
                        }
                    }
                }
            },
        )
    }
}

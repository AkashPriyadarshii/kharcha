package io.kharcha.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.data.SettingsStore
import io.kharcha.engine.api.KharchaRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Achievements state: live transactions through the seam, then the ported
 * [io.kharcha.logic.Achievements] detector via [achievementRows]. There is no
 * achievements table and nothing is persisted.
 */
class AchievementsViewModel(
    private val repository: KharchaRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMsProvider: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val _uiState = MutableStateFlow(AchievementsUiState())
    val uiState: StateFlow<AchievementsUiState> = _uiState.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = it.rows.isEmpty(), error = null) }
            try {
                val nowMs = nowMsProvider()
                val rows = withContext(ioDispatcher) {
                    achievementRows(
                        txs = repository.liveTransactions().map(::achievementTxOf),
                        nowMs = nowMs,
                    )
                }
                _uiState.value = AchievementsUiState(isLoading = false, rows = rows)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(isLoading = false, error = "Couldn't load achievements.") }
            }
        }
    }
}

fun achievementsViewModelFactory(repository: KharchaRepository): ViewModelProvider.Factory =
    kharchaViewModelFactory { AchievementsViewModel(repository) }

/**
 * Route wrapper. [settingsStore] is part of the shell's route contract but is
 * never read or written: the JS achievements route has no dismissals or other
 * persisted state, so every row is derived from history on each load.
 */
@Composable
fun AchievementsRoute(
    repository: KharchaRepository,
    settingsStore: SettingsStore? = null,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val viewModel: AchievementsViewModel = viewModel(
        factory = achievementsViewModelFactory(repository),
    )
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    AchievementsScreen(
        uiState = uiState,
        onBack = onBack,
        onRetry = viewModel::refresh,
        modifier = modifier,
    )
}

@Composable
fun AchievementsScreen(
    uiState: AchievementsUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = {},
) {
    val total = ACHIEVEMENT_CATALOGUE.size
    val unlockedCount = unlockedAchievementCount(uiState.rows)

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                Text("Back")
            }
            Text(
                text = "Achievements",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f),
            )
        }

        if (uiState.error != null && uiState.rows.isNotEmpty()) {
            Text(
                text = uiState.error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        when {
            uiState.rows.isEmpty() && uiState.error != null -> Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ExpressiveEmptyState(
                    title = "Couldn't load achievements",
                    message = uiState.error,
                )
                TextButton(onClick = onRetry, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                    Text("Retry")
                }
            }
            uiState.rows.isEmpty() && uiState.isLoading -> ExpressiveEmptyState(
                title = "Loading achievements…",
                message = "Your badges will appear once your history is read.",
            )
            uiState.rows.isEmpty() -> ExpressiveEmptyState(
                title = "No achievements yet",
                message = "Log a transaction to start earning badges.",
            )
            else -> {
                SummaryCard(unlockedCount = unlockedCount, total = total)
                Text(
                    text = "ACHIEVEMENTS",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    uiState.rows.forEach { row -> AchievementCard(row = row) }
                }
            }
        }
    }
}

@Composable
private fun SummaryCard(unlockedCount: Int, total: Int) {
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = "$unlockedCount of $total achievements unlocked"
            },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "$unlockedCount of $total unlocked",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = "Earned from your real history. Locked achievements show what is left to do.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AchievementCard(row: AchievementRow) {
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (row.unlocked) 1f else 0.75f)
            .semantics(mergeDescendants = true) {
                contentDescription = "${row.title}. ${row.blurb}. ${row.statusLine}."
            },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            AchievementTile(unlocked = row.unlocked)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = row.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (row.unlocked) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                Text(
                    text = row.blurb,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = row.statusLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (row.unlocked) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

/**
 * Badge tile: platform drawables (star / lock) tinted by Material3, matching
 * the shell's no-material-icons dependency decision.
 */
@Composable
private fun AchievementTile(unlocked: Boolean) {
    val tileBackground = if (unlocked) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val tileBorder = if (unlocked) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    val tint = if (unlocked) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(tileBackground)
            .border(1.dp, tileBorder, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(
                if (unlocked) android.R.drawable.btn_star_big_on else android.R.drawable.ic_lock_lock,
            ),
            contentDescription = null,
            tint = tint,
        )
    }
}

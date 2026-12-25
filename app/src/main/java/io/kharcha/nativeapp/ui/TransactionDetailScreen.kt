package io.kharcha.nativeapp.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.kharcha.data.ReceiptRef
import io.kharcha.data.ReceiptStore
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import io.kharcha.nativeapp.ui.design.MoneyText
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Read view for one ledger row: amount, merchant, category, account, date,
 * note, the receipt thumbnail (when attached) and the actions the repository
 * can actually perform.
 *
 * Mounted as a full-screen surface over the ledger (the ledger stays composed
 * underneath, so filters/search survive back). Edit hands the row to the
 * existing [LedgerEditSheet]; delete and duplicate go through the same
 * repository seams the rest of the ledger uses and report their real outcome
 * instead of claiming success up front.
 */
@Composable
fun TransactionDetailScreen(
    tx: StoredTransaction,
    repository: KharchaRepository,
    stealth: Boolean = false,
    onBack: () -> Unit,
    onEdit: () -> Unit = {},
    onDeleted: () -> Unit = {},
    onDuplicated: () -> Unit = {},
) {
    val context = LocalContext.current
    val receiptStore = remember(context) { ReceiptStore(context.filesDir, context.contentResolver) }
    val receipt by produceState<ReceiptRef?>(initialValue = null, key1 = tx.id) {
        value = withContext(Dispatchers.IO) { receiptStore.load(tx.id) }
    }
    val receiptFile = receipt?.let { receiptStore.fileFor(tx.id, it) }
    val fields = remember(tx, stealth) { transactionDetailFields(tx, stealth) }
    val actions = remember(tx) {
        availableDetailActions(
            canEdit = true,
            canDuplicate = canDuplicateTransaction(tx),
            canDelete = true,
        )
    }

    val scope = rememberCoroutineScope()
    var confirmDelete by remember(tx.id) { mutableStateOf(false) }
    var deleting by remember(tx.id) { mutableStateOf(false) }
    var duplicating by remember(tx.id) { mutableStateOf(false) }
    var statusMessage by remember(tx.id) { mutableStateOf<String?>(null) }
    var error by remember(tx.id) { mutableStateOf<String?>(null) }

    BackHandler(enabled = !confirmDelete && !deleting && !duplicating, onBack = onBack)

    val onDuplicate: () -> Unit = {
        if (!duplicating && !deleting && canDuplicateTransaction(tx)) {
            duplicating = true
            statusMessage = null
            error = null
            scope.launch {
                val ids = try {
                    withContext(Dispatchers.IO) {
                        repository.insertTransactions(listOf(duplicateRow(tx)))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
                duplicating = false
                if (ids.isEmpty()) {
                    error = "Couldn't duplicate the transaction. Try again."
                } else {
                    statusMessage = "Duplicated as a new transaction."
                    onDuplicated()
                }
            }
        }
    }

    val onDeleteConfirmed: () -> Unit = {
        confirmDelete = false
        if (!deleting && !duplicating) {
            deleting = true
            error = null
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { repository.softDelete(tx.id) }
                    deleting = false
                    onDeleted()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    deleting = false
                    error = "Couldn't delete the transaction. ${e.message ?: "Try again."}"
                }
            }
        }
    }

    // A full-screen read view over a still-composed ledger must eat taps on its
    // own blank areas, or a tap between rows would reach the list underneath.
    val blocker = remember { MutableInteractionSource() }
    Surface(
        modifier = Modifier
            .fillMaxSize()
            .clickable(interactionSource = blocker, indication = null) {},
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                    Text(text = "Back")
                }
                Text(
                    text = "Transaction",
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.weight(1f),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                KharchaCard {
                    MoneyText(
                        paise = if (tx.isIncome) tx.amountPaise else -tx.amountPaise,
                        stealth = stealth,
                        showPlus = tx.isIncome,
                        style = MaterialTheme.typography.headlineMedium,
                        color = if (tx.isIncome) {
                            LocalKharchaExtraColors.current.income
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                    Text(
                        text = tx.merchant.trim().ifEmpty { "Unknown merchant" },
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = detailDateLabel(tx.timestampMs),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                KharchaSectionHeader(title = "Details")
                KharchaCard {
                    fields.forEachIndexed { index, field ->
                        if (index > 0) {
                            HorizontalDivider(
                                color = LocalKharchaExtraColors.current.hairline,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = field.label,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = field.value,
                                style = MaterialTheme.typography.bodyMedium,
                                textAlign = TextAlign.End,
                                modifier = Modifier.weight(2f),
                            )
                        }
                    }
                }

                val presence = receiptPresenceLabel(receipt)
                if (presence != null) {
                    KharchaSectionHeader(title = "Receipt")
                    KharchaCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            DetailReceiptThumbnail(
                                file = receiptFile,
                                contentDescription = "Receipt for ${tx.merchant}",
                            )
                            Text(
                                text = presence,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                if (tx.needsReview) {
                    Text(
                        text = "Flagged for review. Editing keeps the flag; resolve it from the Review inbox.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                KharchaSectionHeader(title = "Actions")
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (TransactionDetailAction.EDIT in actions) {
                        KharchaPill(text = "Edit transaction", selected = true, onClick = onEdit)
                    }
                    if (TransactionDetailAction.DUPLICATE in actions) {
                        KharchaPill(
                            text = if (duplicating) "Duplicating…" else "Duplicate",
                            enabled = !duplicating && !deleting,
                            onClick = onDuplicate,
                        )
                    }
                    if (TransactionDetailAction.DELETE in actions) {
                        val deleteEnabled = !deleting && !duplicating
                        TextButton(
                            onClick = { confirmDelete = true },
                            enabled = deleteEnabled,
                            modifier = Modifier.sizeIn(minHeight = 48.dp),
                        ) {
                            Text(
                                text = if (deleting) "Deleting…" else "Delete",
                                color = if (deleteEnabled) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                },
                            )
                        }
                    }
                }

                error?.let { message ->
                    Text(
                        text = message,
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
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(text = "Delete transaction?") },
            text = {
                Text(
                    text = "This removes the transaction from your ledger. " +
                        "Undo is available from the ledger's batch-delete notice.",
                )
            },
            confirmButton = {
                TextButton(onClick = onDeleteConfirmed) { Text(text = "Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(text = "Cancel") }
            },
        )
    }
}

@Composable
private fun DetailReceiptThumbnail(file: File?, contentDescription: String?) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, key1 = file) {
        value = withContext(Dispatchers.IO) {
            file?.let { decodeDetailReceiptBitmap(it, targetMaxPx = 160) }
        }
    }
    val shape = MaterialTheme.shapes.small
    val image = bitmap
    if (image != null) {
        Image(
            bitmap = image,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(56.dp).clip(shape),
        )
    } else {
        Box(
            modifier = Modifier
                .size(56.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, shape),
        )
    }
}

/** Bounds-samples first, then decodes at most [targetMaxPx] on the long edge. */
private fun decodeDetailReceiptBitmap(file: File, targetMaxPx: Int): ImageBitmap? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    val sample = receiptDecodeSampleSize(bounds.outWidth, bounds.outHeight, targetMaxPx)
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    BitmapFactory.decodeFile(file.absolutePath, options)?.asImageBitmap()
} catch (_: OutOfMemoryError) {
    null
}

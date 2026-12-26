package io.kharcha.nativeapp.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import io.kharcha.data.ReceiptRef
import io.kharcha.data.ReceiptSaveResult
import io.kharcha.data.ReceiptStore
import io.kharcha.data.receiptMimeForExtension
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.CategoryEntry
import io.kharcha.logic.CategoryRegistry
import io.kharcha.logic.parseEditAmountPaise
import io.kharcha.nativeapp.ui.design.KharchaPill
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Ledger row editor (JS `TransactionEditModal`): amount, merchant, category,
 * note and income flag, plus soft delete behind a confirm dialog.
 *
 * State lives in the composition instead of a ViewModel on purpose: the sheet
 * is mounted per tap, and an Activity-scoped ViewModel keyed by transaction id
 * would keep a stale form (and a spent "saved" flag) the next time the same row
 * is opened.
 *
 * Save goes through [KharchaRepository.updateTransactionPreservingReview] (not
 * the review-clearing `updateTransaction`) for fields, and
 * [KharchaRepository.updateTransactionAmount] for the amount. A field edit
 * must not silently clear a pending review flag; the row stays flagged until
 * the Review inbox resolves it, and the sheet says so.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LedgerEditSheet(
    tx: StoredTransaction,
    repository: KharchaRepository,
    stealth: Boolean = false,
    onDismiss: () -> Unit,
    onFinished: () -> Unit,
    categoryEntries: List<CategoryEntry> = CategoryRegistry.BUILTIN_CATEGORIES,
) {
    val seed = remember(tx.id) { ledgerEditSeed(tx) }
    val categoryOptions = remember(seed.category, categoryEntries) {
        ledgerEditCategoryOptions(categoryEntries, seed.category)
    }
    var form by remember(tx.id) { mutableStateOf(seed) }
    var attemptedSave by remember(tx.id) { mutableStateOf(false) }
    var saving by remember(tx.id) { mutableStateOf(false) }
    var error by remember(tx.id) { mutableStateOf<String?>(null) }
    var confirmDelete by remember(tx.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val validation = validateLedgerEdit(form, categoryOptions)
    val dirty = isLedgerEditDirty(seed, form)
    val merchantError = validation.merchantError
    val categoryError = validation.categoryError
    val amountError = validation.amountError
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val context = LocalContext.current
    val receiptStore = remember(context) { ReceiptStore(context.filesDir, context.contentResolver) }
    var receipt by remember(tx.id) { mutableStateOf<ReceiptRef?>(null) }
    var originalReceipt by remember(tx.id) { mutableStateOf<ReceiptRef?>(null) }
    var receiptLoaded by remember(tx.id) { mutableStateOf(false) }
    var receiptDirty by remember(tx.id) { mutableStateOf(false) }
    var receiptError by remember(tx.id) { mutableStateOf<String?>(null) }
    var receiptBusy by remember(tx.id) { mutableStateOf(false) }
    var confirmRemoveReceipt by remember(tx.id) { mutableStateOf(false) }
    var viewingReceipt by remember(tx.id) { mutableStateOf(false) }
    val receiptFile = receipt?.let { receiptStore.fileFor(tx.id, it) }

    LaunchedEffect(tx.id) {
        val stored = withContext(Dispatchers.IO) { receiptStore.beginEdit(tx.id) }
        originalReceipt = stored
        receipt = stored
        receiptLoaded = true
    }

    // Cancel/dismiss is transactional: a receipt attached this session is
    // discarded, and a replaced one is restored from its pending backup.
    val onCancel: () -> Unit = {
        if (!saving && !receiptBusy) {
            if (!receiptDirty) {
                onDismiss()
            } else {
                receiptBusy = true
                receiptError = null
                scope.launch {
                    val reverted = withContext(Dispatchers.IO) {
                        receiptStore.revertEdit(tx.id, originalReceipt)
                    }
                    receiptBusy = false
                    if (reverted) {
                        receiptDirty = false
                        onDismiss()
                    } else {
                        receiptError = "Couldn't undo the receipt change. Try again."
                    }
                }
            }
        }
    }

    val receiptPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val hadChange = receiptDirty
        receiptBusy = true
        receiptError = null
        scope.launch {
            when (val result = withContext(Dispatchers.IO) {
                receiptStore.saveForEdit(tx.id, uri, originalReceipt)
            }) {
                is ReceiptSaveResult.Saved -> {
                    receipt = result.ref
                    receiptDirty = true
                }
                is ReceiptSaveResult.TooLarge -> {
                    receiptError = "That image is too large. The limit is ${result.maxBytes / (1024 * 1024)} MB."
                    if (!hadChange) {
                        withContext(Dispatchers.IO) { receiptStore.revertEdit(tx.id, originalReceipt) }
                        receipt = originalReceipt
                    }
                }
                is ReceiptSaveResult.Rejected -> {
                    receiptError = result.message
                    if (!hadChange) {
                        withContext(Dispatchers.IO) { receiptStore.revertEdit(tx.id, originalReceipt) }
                        receipt = originalReceipt
                    }
                }
                is ReceiptSaveResult.Failed -> {
                    receiptError = "Couldn't attach the receipt. ${result.message}"
                    if (!hadChange) {
                        withContext(Dispatchers.IO) { receiptStore.revertEdit(tx.id, originalReceipt) }
                        receipt = originalReceipt
                    }
                }
            }
            receiptBusy = false
        }
    }

    val onSave: () -> Unit = {
        attemptedSave = true
        val pending = form
        val pendingAmount = parseEditAmountPaise(pending.amountText)
        if (!saving && !receiptBusy) {
            if (!dirty) {
                // Receipt-only change: nothing to write to the transaction row.
                if (receiptDirty) {
                    scope.launch {
                        withContext(Dispatchers.IO) { receiptStore.commitEdit(tx.id) }
                        receiptDirty = false
                        onFinished()
                    }
                }
            } else if (validation.isValid && pendingAmount != null) {
                val amountToSave = pendingAmount
                saving = true
                error = null
                scope.launch {
                    try {
                        val (fieldsSaved, amountSaved) = withContext(Dispatchers.IO) {
                            val fields = repository.updateTransactionPreservingReview(
                                id = tx.id,
                                merchant = pending.merchant.trim(),
                                category = pending.category.trim(),
                                note = pending.note.trim().ifEmpty { null },
                                isIncome = pending.isIncome,
                            )
                            val amount = if (amountToSave != tx.amountPaise) {
                                repository.updateTransactionAmount(tx.id, amountToSave)
                            } else {
                                true
                            }
                            fields to amount
                        }
                        saving = false
                        when {
                            fieldsSaved && amountSaved -> {
                                if (receiptDirty) {
                                    withContext(Dispatchers.IO) { receiptStore.commitEdit(tx.id) }
                                    receiptDirty = false
                                }
                                onFinished()
                            }
                            !fieldsSaved && !amountSaved -> error =
                                "Couldn't save changes. The transaction may have changed or been deleted."
                            else -> error =
                                "Some changes were saved, but not all. Reopen the transaction to check."
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        saving = false
                        error = "Couldn't save changes. ${e.message ?: "Try again."}"
                    }
                }
            }
        }
    }

    val onDeleteConfirmed: () -> Unit = {
        confirmDelete = false
        saving = true
        error = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { repository.softDelete(tx.id) }
                saving = false
                onFinished()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                saving = false
                error = "Couldn't delete the transaction. ${e.message ?: "Try again."}"
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onCancel,
        sheetState = sheetState,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = if (tx.needsReview) "Review transaction" else "Edit transaction",
                style = MaterialTheme.typography.headlineMedium,
            )

            OutlinedTextField(
                value = form.amountText,
                onValueChange = {
                    form = form.copy(amountText = it)
                    error = null
                },
                label = { Text(text = "Amount (₹)") },
                singleLine = true,
                isError = attemptedSave && amountError != null,
                supportingText = if (attemptedSave && amountError != null) {
                    { Text(text = amountError) }
                } else {
                    null
                },
                visualTransformation = if (stealth) {
                    PasswordVisualTransformation()
                } else {
                    VisualTransformation.None
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = form.merchant,
                onValueChange = {
                    form = form.copy(merchant = it)
                    error = null
                },
                label = { Text(text = "Merchant") },
                singleLine = true,
                isError = attemptedSave && merchantError != null,
                supportingText = if (attemptedSave && merchantError != null) {
                    { Text(text = merchantError) }
                } else {
                    null
                },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            Text(text = "Category", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                categoryOptions.forEach { name ->
                    KharchaPill(
                        text = name,
                        selected = form.category == name,
                        selectable = true,
                        onClick = {
                            form = form.copy(
                                category = name,
                                isIncome = ledgerEditIncomeForCategory(name, form.isIncome),
                            )
                            error = null
                        },
                    )
                }
            }
            if (attemptedSave && categoryError != null) {
                Text(
                    text = categoryError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KharchaPill(
                    text = "Expense",
                    selected = !form.isIncome,
                    selectable = true,
                    onClick = { form = form.copy(isIncome = false) },
                )
                KharchaPill(
                    text = "Income",
                    selected = form.isIncome,
                    selectable = true,
                    onClick = { form = form.copy(isIncome = true) },
                )
            }

            OutlinedTextField(
                value = form.note,
                onValueChange = {
                    form = form.copy(note = it)
                    error = null
                },
                label = { Text(text = "Note (optional)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            Text(text = "Receipt", style = MaterialTheme.typography.labelLarge)
            val currentReceipt = receipt
            if (currentReceipt == null) {
                TextButton(
                    onClick = { receiptPicker.launch(arrayOf("image/*")) },
                    enabled = receiptLoaded && !receiptBusy,
                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                ) {
                    Text(text = if (receiptBusy) "Attaching…" else "Attach receipt")
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ReceiptThumbnail(
                        file = receiptFile,
                        contentDescription = "Receipt for ${tx.merchant}",
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = "Receipt attached", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = currentReceipt.mime,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = { viewingReceipt = true },
                        enabled = receiptFile != null,
                        modifier = Modifier.sizeIn(minHeight = 48.dp),
                    ) {
                        Text(text = "View")
                    }
                    TextButton(
                        onClick = { confirmRemoveReceipt = true },
                        enabled = !receiptBusy,
                        modifier = Modifier.sizeIn(minHeight = 48.dp),
                    ) {
                        Text(text = "Remove", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            receiptError?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            val meta = listOfNotNull(
                tx.bankName,
                tx.accountMask?.let { "••$it" },
                tx.upiRef?.let { "Ref $it" },
            ).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (tx.needsReview) {
                Text(
                    text = "This transaction is flagged for review. Saving keeps the flag; " +
                        "approve it from the Review inbox.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            error?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    onClick = { confirmDelete = true },
                    enabled = !saving,
                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                ) {
                    Text(text = "Delete", color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = onCancel,
                    enabled = !saving && !receiptBusy,
                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                ) {
                    Text(text = "Cancel")
                }
                Button(
                    onClick = onSave,
                    enabled = (dirty || receiptDirty) && !saving && !receiptBusy,
                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                ) {
                    Text(text = if (saving) "Saving…" else "Save")
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(text = "Delete transaction?") },
            text = { Text(text = "This removes the transaction from your ledger. There's no undo in this sheet.") },
            confirmButton = {
                TextButton(onClick = onDeleteConfirmed) {
                    Text(text = "Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(text = "Cancel")
                }
            },
        )
    }

    if (confirmRemoveReceipt) {
        AlertDialog(
            onDismissRequest = { confirmRemoveReceipt = false },
            title = { Text(text = "Remove receipt?") },
            text = { Text(text = "The image is removed from this transaction. Cancel the edit to keep it.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRemoveReceipt = false
                        val hadChange = receiptDirty
                        receiptBusy = true
                        receiptError = null
                        scope.launch {
                            val removed = withContext(Dispatchers.IO) {
                                receiptStore.deleteForEdit(tx.id, originalReceipt)
                            }
                            if (removed) {
                                receipt = null
                                receiptDirty = true
                            } else {
                                receiptError = "Couldn't remove the receipt. Try again."
                                if (!hadChange) {
                                    withContext(Dispatchers.IO) {
                                        receiptStore.revertEdit(tx.id, originalReceipt)
                                    }
                                    receipt = originalReceipt
                                }
                            }
                            receiptBusy = false
                        }
                    },
                ) {
                    Text(text = "Remove")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemoveReceipt = false }) {
                    Text(text = "Cancel")
                }
            },
        )
    }

    if (viewingReceipt) {
        ReceiptViewerDialog(
            file = receiptFile,
            onDismiss = { viewingReceipt = false },
        )
    }
}

@Composable
private fun ReceiptThumbnail(file: File?, contentDescription: String?) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, key1 = file) {
        value = withContext(Dispatchers.IO) {
            file?.let { decodeReceiptBitmap(it, targetMaxPx = 160) }
        }
    }
    val shape = MaterialTheme.shapes.small
    val image = bitmap
    if (image != null) {
        Image(
            bitmap = image,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(56.dp)
                .clip(shape),
        )
    } else {
        Box(
            modifier = Modifier
                .size(56.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, shape),
        )
    }
}

/**
 * In-app receipt viewer. The image stays private by default; the share action
 * hands the file to another app through the app's FileProvider with a
 * read-only URI grant. Nothing is copied out of app storage.
 */
@Composable
private fun ReceiptViewerDialog(file: File?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var shareFailed by remember(file) { mutableStateOf(false) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Receipt",
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = { file?.let { shareFailed = !shareReceiptFile(context, it) } },
                        enabled = file != null,
                        modifier = Modifier.sizeIn(minHeight = 48.dp),
                    ) {
                        Icon(
                            imageVector = ReceiptShareIcon,
                            contentDescription = "Share receipt",
                        )
                    }
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.sizeIn(minHeight = 48.dp),
                    ) {
                        Text(text = "Close")
                    }
                }
                if (shareFailed) {
                    Text(
                        text = "Couldn't open the share sheet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                val bitmap by produceState<ImageBitmap?>(initialValue = null, key1 = file) {
                    value = withContext(Dispatchers.IO) {
                        file?.let { decodeReceiptBitmap(it, targetMaxPx = 1280) }
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    val image = bitmap
                    if (image != null) {
                        Image(
                            bitmap = image,
                            contentDescription = "Receipt image",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Text(
                            text = "Couldn't open the receipt image.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Hands [file] to another app through the app's FileProvider with a read-only
 * URI grant (flag + ClipData for the stream extra). True when a chooser opened.
 * The receipt dir is a `files-path` root, so the URI is the only thing exposed.
 */
private fun shareReceiptFile(context: Context, file: File): Boolean {
    return try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = receiptMimeForExtension(file.extension) ?: "image/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(context.contentResolver, "Receipt", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, "Share receipt").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
        true
    } catch (_: IllegalArgumentException) {
        false
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

/** Bounds-samples first, then decodes at most [targetMaxPx] on the long edge. */
private fun decodeReceiptBitmap(file: File, targetMaxPx: Int): ImageBitmap? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    val sample = receiptDecodeSampleSize(bounds.outWidth, bounds.outHeight, targetMaxPx)
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    BitmapFactory.decodeFile(file.absolutePath, options)?.asImageBitmap()
} catch (_: OutOfMemoryError) {
    null
}

private val ReceiptShareIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "ReceiptShare",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            // Top-right node
            moveTo(20.5f, 5.5f)
            arcTo(2.5f, 2.5f, 0f, true, true, 15.5f, 5.5f)
            arcTo(2.5f, 2.5f, 0f, true, true, 20.5f, 5.5f)
            // Left node
            moveTo(8.5f, 12f)
            arcTo(2.5f, 2.5f, 0f, true, true, 3.5f, 12f)
            arcTo(2.5f, 2.5f, 0f, true, true, 8.5f, 12f)
            // Bottom-right node
            moveTo(20.5f, 18.5f)
            arcTo(2.5f, 2.5f, 0f, true, true, 15.5f, 18.5f)
            arcTo(2.5f, 2.5f, 0f, true, true, 20.5f, 18.5f)
            // Connecting segments
            moveTo(8.2f, 10.8f)
            lineTo(15.8f, 6.7f)
            moveTo(8.2f, 13.2f)
            lineTo(15.8f, 17.3f)
        }
    }.build()
}

package io.kharcha.nativeapp.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.kharcha.data.BackupExportJson
import io.kharcha.data.BackupSettingsInput
import io.kharcha.data.SettingsStore
import io.kharcha.data.StoredRule
import io.kharcha.data.ThemeMode
import io.kharcha.data.buildBackupPayload
import io.kharcha.data.extractBackupSettingsPatch
import io.kharcha.data.sanitizeThemeMode
import io.kharcha.data.storedTransactionFromBackup
import io.kharcha.engine.BackupSchedule
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.BackupCrypto
import io.kharcha.logic.BackupPreview
import io.kharcha.logic.BackupPreviewResult
import io.kharcha.logic.ExportData
import io.kharcha.logic.ExportRange
import io.kharcha.logic.ExportTxLike
import io.kharcha.logic.NumberGrouping
import io.kharcha.nativeapp.ui.design.KharchaBackHeader
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Passphrase-encrypted backup export/restore (JS `EncryptedBackupSheet`).
 *
 * Export builds the same payload as the JS store (`buildBackupPayload` from
 * the current store values), serializes it with [BackupExportJson], encrypts
 * with [BackupCrypto] and writes through SAF CreateDocument.
 *
 * Restore reads a SAF file, decrypts it (stored per-file iteration count, so
 * legacy 1000-iteration envelopes still open), previews what the file carries
 * and applies the settings patch only after an explicit confirmation.
 *
 * Secret hygiene: the passphrase lives in composition state only. It is
 * cleared on mode switch, on success and after a corrupt-file rejection; it is
 * kept after a wrong-passphrase attempt so a typo can be fixed. It is never
 * persisted or logged.
 */

// Settings keys the native app already persists; the rest are introduced here
// because no native screen owned them before the backup port.
const val HAPTICS_SETTINGS_KEY = "prefs.hapticsEnabled"
const val NUMBER_FORMAT_SETTINGS_KEY = "prefs.numberFormat"
const val DATE_FORMAT_SETTINGS_KEY = "prefs.dateFormat"
const val PROFILE_NAME_SETTINGS_KEY = "profile.name"
const val HOME_BANNER_DISMISSED_KEY = "home.bannerDismissedForPeriod"
const val HOME_SECTION_ORDER_KEY = "home.sectionOrder"
const val HOME_HIDDEN_SECTIONS_KEY = "home.hiddenSections"

/** A decrypted backup waiting for the user to confirm the replace. */
data class PendingRestore(
    val parsed: Map<String, Any?>,
    val summary: BackupPreviewSummary,
)

private data class PendingPlainExport(
    val format: PlainExportFormat,
    val content: String,
    val rowCount: Int,
)

private val PLAIN_EXPORT_FORMATS = listOf(PlainExportFormat.CSV, PlainExportFormat.JSON)
private val PLAIN_EXPORT_RANGES =
    listOf(ExportRange.THIS_MONTH, ExportRange.LAST_3_MONTHS, ExportRange.ALL)

/**
 * Everything [BackupScreen] renders, owned by [BackupRoute]. The passphrase
 * fields stay composition state only (see the file header). [plainAnchorMs] is
 * read once when the screen opens, like the JS dialog re-anchoring on its
 * rising `visible` edge, so the range count does not drift while the user
 * picks a range.
 */
data class BackupUiState(
    val mode: BackupMode = BackupMode.EXPORT,
    val passphrase: String = "",
    val confirmPassphrase: String = "",
    val envelopeText: String = "",
    val pickedFileName: String = "",
    val pendingRestore: PendingRestore? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val status: String? = null,
    val currentTransactionCount: Int? = null,
    val plainRows: List<ExportTxLike> = emptyList(),
    val plainRowsError: String? = null,
    val stealth: Boolean = false,
    val plainFormat: PlainExportFormat = PlainExportFormat.CSV,
    val plainRange: ExportRange = ExportRange.THIS_MONTH,
    val plainAnchorMs: Long = 0L,
    val confirmPlainExport: Boolean = false,
    val plainBusy: Boolean = false,
    val autoBackupFileName: String? = null,
) {
    /** Rows the current range would export; pure, so goldens pin [plainAnchorMs]. */
    val plainExportCount: Int
        get() = ExportData.filterExportRange(plainRows, plainRange, plainAnchorMs).size
}

/**
 * Only the mode survives recreation, matching the old `rememberSaveable` on it:
 * passphrases must never be persisted and every other field is transient. The
 * restore re-reads the clock, exactly like the old `remember` anchor did when
 * the composition was recreated.
 */
private val BackupUiStateSaver = listSaver<BackupUiState, String>(
    save = { listOf(it.mode.name) },
    restore = { saved ->
        BackupUiState(
            mode = saved.firstOrNull()?.let { name -> BackupMode.entries.firstOrNull { m -> m.name == name } } ?: BackupMode.EXPORT,
            plainAnchorMs = System.currentTimeMillis(),
        )
    },
)

@Composable
fun BackupRoute(
    repository: KharchaRepository,
    settingsStore: SettingsStore?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val categoriesStore = remember(settingsStore) { CategoriesStore(settingsStore) }
    val planStore = remember(settingsStore) { PlanStore(settingsStore) }
    val accountStore = remember(settingsStore) { AccountStore(settingsStore) }
    val rulesStore = remember(settingsStore, context) { RulesStore(settingsStore, context) }
    val privacyStore = remember(settingsStore) { PrivacyStore(settingsStore) }
    val appLockStore = remember(settingsStore) { AppLockStore(settingsStore) }

    // Single source of truth for everything the screen renders; only [mode]
    // survives recreation (see [BackupUiStateSaver]).
    var uiState by rememberSaveable(stateSaver = BackupUiStateSaver) {
        mutableStateOf(BackupUiState(plainAnchorMs = System.currentTimeMillis()))
    }
    // Route-local: a queued plain export is not rendered, only its confirm flag is.
    var pendingPlainExport by remember { mutableStateOf<PendingPlainExport?>(null) }

    // Plain CSV/JSON export (JS `ExportDialog`), separate from the encrypted
    // backup. Stealth is ambient privacy state read from its store, as before.
    val stealth by privacyStore.stealthFlow().collectAsState(initial = false)

    LaunchedEffect(repository) {
        val count = withContext(Dispatchers.IO) {
            try {
                repository.transactionCount()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Null = the count could not be loaded; never render that as zero.
                null
            }
        }
        uiState = uiState.copy(currentTransactionCount = count)
        val loaded = loadPlainExportRows(repository)
        val savedAutoUri = withContext(Dispatchers.IO) {
            BackupSchedule.getSafUri(context)?.let { raw ->
                displayNameOf(context, Uri.parse(raw)) ?: Uri.parse(raw).lastPathSegment ?: "Auto-backup file"
            }
        }
        // Null error = the export rows loaded; a message means the load failed.
        uiState = uiState.copy(
            plainRows = loaded.rows,
            plainRowsError = loaded.error,
            autoBackupFileName = savedAutoUri,
        )
    }

    fun clearSecrets() {
        uiState = uiState.copy(
            passphrase = "",
            confirmPassphrase = "",
            envelopeText = "",
            pickedFileName = "",
            pendingRestore = null,
        )
    }

    fun switchMode(next: BackupMode) {
        if (uiState.busy || uiState.mode == next) return
        uiState = uiState.copy(mode = next, error = null, status = null)
        clearSecrets()
    }

    suspend fun snapshotInput(): BackupSettingsInput = currentBackupInput(
        settingsStore = settingsStore,
        categoriesStore = categoriesStore,
        planStore = planStore,
        accountStore = accountStore,
        rulesStore = rulesStore,
        privacyStore = privacyStore,
        appLockStore = appLockStore,
    )

    val autoBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, flags)
        }
        BackupSchedule.setSafUri(context, uri.toString())
        val name = displayNameOf(context, uri) ?: uri.lastPathSegment ?: "kharcha-auto.kba"
        uiState = uiState.copy(
            autoBackupFileName = name,
            status = "Scheduled auto-backup destination set to $name.",
            error = null,
        )
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val secret = uiState.passphrase
        scope.launch {
            uiState = uiState.copy(busy = true, error = null, status = null)
            try {
                val envelope = buildEncryptedBackup(
                    repository = repository,
                    snapshot = snapshotInput(),
                    passphrase = secret,
                )
                val bytes = envelope.toByteArray(Charsets.UTF_8)
                val written = withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Could not open the chosen file for writing.")
                    stream.use { it.write(bytes) }
                    bytes.size
                }
                val name = displayNameOf(context, uri) ?: backupFileName(System.currentTimeMillis())
                uiState = uiState.copy(
                    status = "Saved $name (${formatFileSize(written.toLong())}). " +
                        BACKUP_EXPORT_SUCCESS,
                    passphrase = "",
                    confirmPassphrase = "",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(
                    error = e.message ?: "Could not create the encrypted backup.",
                )
            } finally {
                uiState = uiState.copy(busy = false)
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            uiState = uiState.copy(busy = true, error = null, status = null)
            try {
                val text = withContext(Dispatchers.IO) {
                    // Refuse an oversized pick before buffering it; an unreported
                    // size is still capped by the bounded read below.
                    val size = sizeOf(context, uri)
                    if (importFileTooLarge(size)) {
                        throw BackupImportTooLargeException(actualBytes = size)
                    }
                    context.contentResolver.openInputStream(uri)?.use { readBoundedText(it) }
                        ?: throw IllegalStateException(
                            "Could not read that file — choose the encrypted backup file again.",
                        )
                }
                uiState = uiState.copy(
                    envelopeText = text,
                    pickedFileName = displayNameOf(context, uri)
                        ?: uri.lastPathSegment
                        ?: "encrypted backup",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(
                    error = e.message
                        ?: "Could not read that file — choose the encrypted backup file again.",
                )
            } finally {
                uiState = uiState.copy(busy = false)
            }
        }
    }

    fun finishPlainExport(uri: Uri?) {
        val pending = pendingPlainExport
        pendingPlainExport = null
        if (uri == null || pending == null) {
            uiState = uiState.copy(plainBusy = false)
            return
        }
        scope.launch {
            uiState = uiState.copy(error = null, status = null)
            try {
                val bytes = pending.content.toByteArray(Charsets.UTF_8)
                val written = withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Could not open the chosen file for writing.")
                    stream.use { it.write(bytes) }
                    bytes.size
                }
                val name = displayNameOf(context, uri) ?: pending.format.fileName
                uiState = uiState.copy(
                    status = plainExportSuccess(name, written.toLong(), pending.rowCount),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(error = e.message ?: "Could not export transactions.")
            } finally {
                uiState = uiState.copy(plainBusy = false)
            }
        }
    }

    val csvExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(PlainExportFormat.CSV.mimeType),
    ) { uri -> finishPlainExport(uri) }

    val jsonExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(PlainExportFormat.JSON.mimeType),
    ) { uri -> finishPlainExport(uri) }

    fun launchPlainExport() {
        val pending = pendingPlainExport ?: return
        uiState = uiState.copy(plainBusy = true)
        when (pending.format) {
            PlainExportFormat.CSV -> csvExportLauncher.launch(pending.format.fileName)
            PlainExportFormat.JSON -> jsonExportLauncher.launch(pending.format.fileName)
        }
    }

    fun requestPlainExport(format: PlainExportFormat) {
        if (uiState.busy || uiState.plainBusy || uiState.plainExportCount == 0) return
        val nowMs = System.currentTimeMillis()
        pendingPlainExport = when (format) {
            PlainExportFormat.CSV ->
                ExportData.buildExportCsv(uiState.plainRows, uiState.plainRange, nowMs)
                    .let { PendingPlainExport(format, it.csv, it.rowCount) }
            PlainExportFormat.JSON ->
                ExportData.buildExportJson(uiState.plainRows, uiState.plainRange, nowMs)
                    .let { PendingPlainExport(format, it.json, it.rowCount) }
        }
        if (stealth) {
            uiState = uiState.copy(confirmPlainExport = true)
        } else {
            launchPlainExport()
        }
    }

    fun decryptPickedFile() {
        if (uiState.busy || uiState.envelopeText.isEmpty() || uiState.passphrase.isEmpty()) return
        val secret = uiState.passphrase
        val envelope = uiState.envelopeText
        scope.launch {
            uiState = uiState.copy(busy = true, error = null, status = null)
            try {
                when (val result = withContext(Dispatchers.Default) {
                    BackupCrypto.decryptBackup(envelope, secret)
                }) {
                    is BackupCrypto.DecryptResult.Ok -> {
                        when (val preview = BackupPreview.summarizeBackupJson(result.plaintext)) {
                            is BackupPreviewResult.Error -> {
                                clearSecrets()
                                uiState = uiState.copy(
                                    error = "Decrypted contents are not a valid backup: " +
                                        preview.error,
                                )
                            }
                            is BackupPreviewResult.Count -> {
                                val parsed = parseBackupObject(result.plaintext)
                                if (parsed == null) {
                                    clearSecrets()
                                    uiState = uiState.copy(
                                        error = "Decrypted contents are not a valid backup: " +
                                            "expected a JSON object.",
                                    )
                                } else {
                                    uiState = uiState.copy(
                                        pendingRestore = PendingRestore(
                                            parsed,
                                            summarizeBackup(parsed),
                                        ),
                                    )
                                }
                            }
                        }
                    }
                    is BackupCrypto.DecryptResult.Err -> {
                        if (result.kind == BackupCrypto.DecryptResult.ErrorKind.WRONG_PASSPHRASE) {
                            uiState = uiState.copy(error = BACKUP_WRONG_PASSPHRASE)
                        } else {
                            val newerVersion = parseBackupObject(envelope)
                                ?.let { unsupportedEnvelopeVersion(it) }
                            clearSecrets()
                            uiState = uiState.copy(
                                error = if (newerVersion != null) {
                                    BACKUP_UNSUPPORTED_VERSION
                                } else {
                                    BACKUP_CORRUPT_FILE
                                },
                            )
                        }
                    }
                }
            } finally {
                uiState = uiState.copy(busy = false)
            }
        }
    }

    BackupScreen(
        uiState = uiState.copy(stealth = stealth),
        onBack = onBack,
        modifier = modifier,
        onModeChange = { switchMode(it) },
        onPassphraseChange = { uiState = uiState.copy(passphrase = it, error = null) },
        onConfirmPassphraseChange = {
            uiState = uiState.copy(confirmPassphrase = it, error = null)
        },
        onExport = {
            val check = validateExportPassphrase(uiState.passphrase, uiState.confirmPassphrase)
            when (check) {
                is PassphraseCheck.Invalid -> uiState = uiState.copy(error = check.message)
                PassphraseCheck.Ok -> {
                    uiState = uiState.copy(error = null)
                    exportLauncher.launch(backupFileName(System.currentTimeMillis()))
                }
            }
        },
        onPlainFormatChange = { uiState = uiState.copy(plainFormat = it) },
        onPlainRangeChange = { uiState = uiState.copy(plainRange = it) },
        onRequestPlainExport = { requestPlainExport(it) },
        onPickAutoBackupFile = { autoBackupLauncher.launch("kharcha-auto.kba") },
        onClearAutoBackupFile = {
            BackupSchedule.setSafUri(context, null)
            uiState = uiState.copy(
                autoBackupFileName = null,
                status = "Scheduled auto-backup destination cleared.",
                error = null,
            )
        },
        onPickImportFile = { importLauncher.launch(arrayOf("application/json", "text/plain")) },
        onDecrypt = { decryptPickedFile() },
    )

    uiState.pendingRestore?.let { restore ->
        val ledgerPresent = restore.parsed.containsKey("transactions")
        AlertDialog(
            onDismissRequest = {
                if (!uiState.busy) {
                    clearSecrets()
                }
            },
            title = {
                Text(
                    if (ledgerPresent) "Replace ledger & settings?" else "Replace settings?",
                )
            },
            text = {
                BackupRestorePreview(
                    summary = restore.summary,
                    currentTransactionCount = uiState.currentTransactionCount,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !uiState.busy,
                    onClick = {
                        val parsed = restore.parsed
                        scope.launch {
                            uiState = uiState.copy(busy = true, error = null, status = null)
                            var ledgerReplaced = false
                            var restoredRows = 0
                            var droppedRows = 0
                            var settings = SettingsApplyResult()
                            try {
                                // Ledger first: it is one SQLite transaction, so a
                                // failure here leaves every setting untouched.
                                for (step in restoreSteps(ledgerPresent)) {
                                    when (step) {
                                        RestoreStep.LEDGER -> {
                                            val (restored, dropped) =
                                                restoreBackupTransactions(repository, parsed)
                                            ledgerReplaced = true
                                            restoredRows = restored
                                            droppedRows = dropped
                                        }
                                        RestoreStep.SETTINGS -> settings = applyBackupSettings(
                                            parsed = parsed,
                                            settingsStore = settingsStore,
                                            categoriesStore = categoriesStore,
                                            planStore = planStore,
                                            rulesStore = rulesStore,
                                            privacyStore = privacyStore,
                                            appLockStore = appLockStore,
                                            snapshot = snapshotInput(),
                                        )
                                    }
                                }
                                val loaded = loadPlainExportRows(repository)
                                uiState = uiState.copy(
                                    plainRows = loaded.rows,
                                    plainRowsError = loaded.error,
                                )
                                clearSecrets()
                                uiState = uiState.copy(
                                    status = restoreReport(
                                        ledgerPresent = ledgerPresent,
                                        restoredRows = restoredRows,
                                        droppedRows = droppedRows,
                                        settings = settings,
                                    ),
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                clearSecrets()
                                uiState = uiState.copy(
                                    error = if (ledgerPresent && !ledgerReplaced) {
                                        ledgerRestoreError(e.message ?: "unknown error")
                                    } else {
                                        settingsRestoreError(
                                            applied = settings.applied,
                                            cause = e.message ?: "unknown error",
                                        )
                                    },
                                )
                            } finally {
                                uiState = uiState.copy(busy = false)
                            }
                        }
                    },
                ) {
                    Text(
                        if (uiState.busy) {
                            "Restoring…"
                        } else if (ledgerPresent) {
                            "Replace ledger & settings"
                        } else {
                            "Replace settings"
                        },
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !uiState.busy,
                    onClick = { clearSecrets() },
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    if (uiState.confirmPlainExport) {
        AlertDialog(
            onDismissRequest = {
                uiState = uiState.copy(confirmPlainExport = false)
                pendingPlainExport = null
            },
            title = { Text("Export real amounts?") },
            text = { Text(PLAIN_EXPORT_STEALTH_WARNING) },
            confirmButton = {
                TextButton(
                    onClick = {
                        uiState = uiState.copy(confirmPlainExport = false)
                        launchPlainExport()
                    },
                ) {
                    Text("Export anyway")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        uiState = uiState.copy(confirmPlainExport = false)
                        pendingPlainExport = null
                    },
                ) {
                    Text("Cancel")
                }
            },
        )
    }
}

/**
 * The backup body without the SAF launchers, dialogs or stores: JVM goldens
 * render it directly. Every value comes from [uiState] and every mutation is a
 * callback, so this composable holds no business state and reads no clock.
 */
@Composable
fun BackupScreen(
    uiState: BackupUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onModeChange: (BackupMode) -> Unit = {},
    onPassphraseChange: (String) -> Unit = {},
    onConfirmPassphraseChange: (String) -> Unit = {},
    onExport: () -> Unit = {},
    onPlainFormatChange: (PlainExportFormat) -> Unit = {},
    onPlainRangeChange: (ExportRange) -> Unit = {},
    onRequestPlainExport: (PlainExportFormat) -> Unit = {},
    onPickAutoBackupFile: () -> Unit = {},
    onClearAutoBackupFile: () -> Unit = {},
    onPickImportFile: () -> Unit = {},
    onDecrypt: () -> Unit = {},
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        KharchaBackHeader(
            title = "Backup",
            onBack = onBack,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KharchaPill(
                text = "Export",
                selected = uiState.mode == BackupMode.EXPORT,
                selectable = true,
                enabled = !uiState.busy,
                onClick = { onModeChange(BackupMode.EXPORT) },
            )
            KharchaPill(
                text = "Restore",
                selected = uiState.mode == BackupMode.RESTORE,
                selectable = true,
                enabled = !uiState.busy,
                onClick = { onModeChange(BackupMode.RESTORE) },
            )
        }

        if (uiState.mode == BackupMode.EXPORT) {
            KharchaCard {
                KharchaSectionHeader(title = "Export encrypted backup")
                Text(
                    text = "The backup is encrypted with your passphrase before it leaves the " +
                        "device. If you forget the passphrase, this file cannot be recovered.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = uiState.passphrase,
                    onValueChange = onPassphraseChange,
                    label = { Text("New passphrase") },
                    placeholder = { Text("Create a long passphrase") },
                    singleLine = true,
                    enabled = !uiState.busy,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                val passphraseMismatch = uiState.confirmPassphrase.isNotEmpty() &&
                    uiState.passphrase != uiState.confirmPassphrase
                val showInlineMismatch = passphraseMismatch ||
                    uiState.error == BACKUP_PASSPHRASE_MISMATCH
                OutlinedTextField(
                    value = uiState.confirmPassphrase,
                    onValueChange = onConfirmPassphraseChange,
                    label = { Text("Confirm passphrase") },
                    singleLine = true,
                    enabled = !uiState.busy,
                    isError = showInlineMismatch,
                    supportingText = if (showInlineMismatch) {
                        { Text(BACKUP_PASSPHRASE_MISMATCH) }
                    } else {
                        null
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onBack,
                        enabled = !uiState.busy,
                        modifier = Modifier.sizeIn(minHeight = 48.dp),
                    ) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = onExport,
                        enabled = !uiState.busy && uiState.passphrase.isNotEmpty() && !passphraseMismatch,
                        modifier = Modifier.weight(1f).sizeIn(minHeight = 48.dp),
                    ) {
                        Text(if (uiState.busy) "Encrypting…" else "Encrypt & save")
                    }
                }
            }

            KharchaCard {
                KharchaSectionHeader(title = "Export transactions (CSV / JSON)")
                Text(
                    text = "The file contains full details — dates, merchants, categories, " +
                        "amounts, notes and accounts — just like your ledger. Deleted " +
                        "transactions are not included.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "FORMAT",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PLAIN_EXPORT_FORMATS.forEach { format ->
                        KharchaPill(
                            text = "${format.label} · ${format.hint}",
                            selected = uiState.plainFormat == format,
                            selectable = true,
                            enabled = !uiState.plainBusy && !uiState.busy,
                            onClick = { onPlainFormatChange(format) },
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "RANGE",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PLAIN_EXPORT_RANGES.forEach { range ->
                        KharchaPill(
                            text = exportRangeLabel(range),
                            selected = uiState.plainRange == range,
                            selectable = true,
                            enabled = !uiState.plainBusy && !uiState.busy,
                            onClick = { onPlainRangeChange(range) },
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = exportCountLabel(
                        uiState.plainExportCount,
                        loadFailed = uiState.plainRowsError != null,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (uiState.plainRowsError != null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                uiState.plainRowsError?.let { message ->
                    Text(
                        text = "Could not load transactions for export: $message",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (uiState.stealth) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = PLAIN_EXPORT_STEALTH_WARNING,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { onRequestPlainExport(uiState.plainFormat) },
                    enabled = !uiState.busy && !uiState.plainBusy && uiState.plainExportCount > 0,
                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                ) {
                    Text(
                        if (uiState.plainBusy) {
                            "Exporting…"
                        } else {
                            "Export ${uiState.plainFormat.label}"
                        },
                    )
                }
            }

            KharchaCard {
                KharchaSectionHeader(title = "Scheduled auto-backup (this device)")
                Text(
                    text = "Saves live and deleted transactions encrypted with a device-bound " +
                        "Android Keystore key. Readable only on this device; use passphrase " +
                        "export above for portable backups including settings.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = uiState.autoBackupFileName?.let { "Destination: $it" }
                        ?: "No destination file chosen yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (uiState.autoBackupFileName != null) {
                        OutlinedButton(
                            onClick = onClearAutoBackupFile,
                            enabled = !uiState.busy,
                            modifier = Modifier.sizeIn(minHeight = 48.dp),
                        ) {
                            Text("Clear")
                        }
                    }
                    Button(
                        onClick = onPickAutoBackupFile,
                        enabled = !uiState.busy,
                        modifier = Modifier.weight(1f).sizeIn(minHeight = 48.dp),
                    ) {
                        Text(
                            if (uiState.autoBackupFileName == null) {
                                "Choose file"
                            } else {
                                "Change file"
                            },
                        )
                    }
                }
            }
        } else {
            KharchaCard {
                KharchaSectionHeader(title = "Restore encrypted backup")
                Text(
                    text = "Choose a kharcha-backup.enc.json file and enter its passphrase. " +
                        "You will see what the backup contains before anything is applied.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onPickImportFile,
                    enabled = !uiState.busy,
                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                ) {
                    Text(
                        if (uiState.pickedFileName.isEmpty()) {
                            "Choose encrypted backup file"
                        } else {
                            "Choose a different file"
                        },
                    )
                }
                if (uiState.pickedFileName.isNotEmpty()) {
                    Text(
                        text = uiState.pickedFileName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = uiState.passphrase,
                    onValueChange = onPassphraseChange,
                    label = { Text("Passphrase") },
                    placeholder = { Text("Enter the backup passphrase") },
                    singleLine = true,
                    enabled = !uiState.busy,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onBack,
                        enabled = !uiState.busy,
                        modifier = Modifier.sizeIn(minHeight = 48.dp),
                    ) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = onDecrypt,
                        enabled = !uiState.busy && canDecryptBackup(
                            fileLoaded = uiState.envelopeText.isNotEmpty(),
                            passphrase = uiState.passphrase,
                        ),
                        modifier = Modifier.weight(1f).sizeIn(minHeight = 48.dp),
                    ) {
                        Text(if (uiState.busy) "Decrypting…" else "Decrypt")
                    }
                }
            }
        }

        uiState.error?.takeUnless {
            uiState.mode == BackupMode.EXPORT && it == BACKUP_PASSPHRASE_MISMATCH
        }?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        uiState.status?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/**
 * Body of the restore confirm dialog. Kept out of the [AlertDialog] host so a
 * JVM golden can render it without a dialog window.
 */
@Composable
fun BackupRestorePreview(
    summary: BackupPreviewSummary,
    currentTransactionCount: Int?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = restoreConfirmMessage(
                backupTransactionCount = summary.transactionCount,
                currentTransactionCount = currentTransactionCount,
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (currentTransactionCount == null) {
            Text(
                text = "Could not read this device's current transaction count.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (summary.sections.isEmpty()) {
            Text(
                text = "This backup carries no settings this build can apply.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                text = "SECTIONS IN THIS BACKUP",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            summary.sections.forEach { section ->
                Text(
                    text = "• ${section.label}" +
                        (section.count?.let { " ($it)" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/* ---------------- export ---------------- */

private suspend fun currentBackupInput(
    settingsStore: SettingsStore?,
    categoriesStore: CategoriesStore,
    planStore: PlanStore,
    accountStore: AccountStore,
    rulesStore: RulesStore,
    privacyStore: PrivacyStore,
    appLockStore: AppLockStore,
): BackupSettingsInput {
    val registry = categoriesStore.registryFlow().first()
    val plans = planStore.dataFlow().first()
    val accounts = accountStore.accountsFlow().first()
    val rules = rulesStore.rulesFlow().first() ?: emptyList()
    val usage = rulesStore.usage()
    return BackupSettingsInput(
        monthlyLimitPaise = settingsStore?.longFlow(MONTHLY_LIMIT_KEY)?.first() ?: 0L,
        categoryLimitsPaise = registry.limitsPaise,
        themeMode = sanitizeThemeMode(settingsStore?.stringFlow(THEME_MODE_KEY)?.first())
            ?: ThemeMode.SYSTEM,
        stealth = privacyStore.stealthFlow().first(),
        hapticsEnabled = settingsStore?.booleanFlow(HAPTICS_SETTINGS_KEY, true)?.first() ?: true,
        numberFormat = settingsStore?.stringFlow(NUMBER_FORMAT_SETTINGS_KEY)?.first(),
        dateFormat = settingsStore?.stringFlow(DATE_FORMAT_SETTINGS_KEY)?.first(),
        merchantCategories = categoriesStore.merchantCategoriesFlow().first(),
        customCategories = registry.custom,
        hiddenCategoryIds = registry.hiddenIds.toList(),
        profileName = settingsStore?.stringFlow(PROFILE_NAME_SETTINGS_KEY)?.first(),
        lockTimeoutMs = appLockStore.timeoutFlow().first(),
        homeBannerDismissedForPeriod =
            settingsStore?.stringFlow(HOME_BANNER_DISMISSED_KEY)?.first(),
        trackedBills = plans.trackedBills,
        goals = plans.goals,
        challenges = plans.challenges,
        budgets = plans.budgets,
        accounts = accounts,
        consciencePrefs = settingsStore?.consciencePrefs?.first(),
        insightDismissals = decodeInsightDismissals(
            settingsStore?.stringFlow(INSIGHT_DISMISSALS_SETTINGS_KEY)?.first(),
        ),
        rules = rules.map { StoredRule(it, usage[it.id] ?: 0L) },
        homeSectionOrder = decodeStringList(
            settingsStore?.stringFlow(HOME_SECTION_ORDER_KEY)?.first(),
        ),
        homeHiddenSections = decodeStringList(
            settingsStore?.stringFlow(HOME_HIDDEN_SECTIONS_KEY)?.first(),
        ),
    )
}

private suspend fun buildEncryptedBackup(
    repository: KharchaRepository,
    snapshot: BackupSettingsInput,
    passphrase: String,
): String {
    val txRows = withContext(Dispatchers.IO) {
        repository.liveTransactions().map { it.toMap() }
    }
    val payload = buildBackupPayload(snapshot, txRows, System.currentTimeMillis())
    val plaintext = BackupExportJson.encode(payload)
    return BackupCrypto.encryptBackup(plaintext, passphrase)
}

/* ---------------- restore ---------------- */

/**
 * Replaces the ledger with the backup rows. Invalid rows are dropped by
 * [storedTransactionFromBackup] and reported; the engine replace is one
 * SQLite transaction, so a constraint failure rolls everything back.
 * Returns restored rows to dropped rows.
 */
private suspend fun restoreBackupTransactions(
    repository: KharchaRepository,
    parsed: Map<String, Any?>,
): Pair<Int, Int> = withContext(Dispatchers.IO) {
    val rawAny = parsed["transactions"] ?: return@withContext 0 to 0
    val raw = rawAny as? List<*> ?: emptyList<Any?>()
    val rows = raw.mapNotNull { storedTransactionFromBackup(it) }
    repository.replaceTransactions(rows)
    rows.size to (raw.size - rows.size)
}

/* ---------------- plain CSV / JSON export ---------------- */

/** Export rows plus the load error, so a failure never renders as an empty ledger. */
private data class PlainRowsLoad(
    val rows: List<ExportTxLike>,
    val error: String? = null,
)

/**
 * Live rows for the plain export, mapped to the ported `ExportData` shape.
 * `liveTransactions` already excludes deleted rows; the mapping keeps the
 * flag so the export filter's contract stays the same as the JS oracle.
 */
private suspend fun loadPlainExportRows(repository: KharchaRepository): PlainRowsLoad =
    withContext(Dispatchers.IO) {
        try {
            PlainRowsLoad(repository.liveTransactions().map { it.toExportTxLike() })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PlainRowsLoad(emptyList(), e.message ?: "Could not load transactions.")
        }
    }

private fun StoredTransaction.toExportTxLike(): ExportTxLike = ExportTxLike(
    id = id,
    amountPaise = amountPaise,
    merchant = merchant,
    category = category,
    isIncome = isIncome,
    timestampMs = timestampMs,
    bankName = bankName,
    accountMask = accountMask,
    note = note,
    paymentMethod = paymentMethod,
    upiRef = upiRef,
    isDeleted = isDeleted,
    needsReview = needsReview,
    balancePaise = balancePaise,
    sender = sender,
    currency = currency,
)

/** One named settings write, executed in order after the ledger replace. */
private class SettingsAction(val label: String, val run: suspend () -> Unit)

/**
 * Applies the backup's settings patch one named step at a time. A failing step
 * stops the run and reports exactly what landed, what failed and what was not
 * attempted, instead of losing the partial state to an exception.
 */
private suspend fun applyBackupSettings(
    parsed: Map<String, Any?>,
    settingsStore: SettingsStore?,
    categoriesStore: CategoriesStore,
    planStore: PlanStore,
    rulesStore: RulesStore,
    privacyStore: PrivacyStore,
    appLockStore: AppLockStore,
    snapshot: BackupSettingsInput,
): SettingsApplyResult {
    val patch = extractBackupSettingsPatch(parsed, snapshot)
    fun present(key: String): Boolean = parsed.containsKey(key)

    // Categories: limits, custom entries and hidden ids share one registry row.
    val registry = categoriesStore.registryFlow().first()
    var nextRegistry = registry
    if (present("categoryLimitsPaise")) {
        nextRegistry = nextRegistry.copy(limitsPaise = patch.categoryLimitsPaise)
    }
    patch.customCategories?.let { nextRegistry = nextRegistry.copy(custom = it) }
    patch.hiddenCategoryIds?.let { nextRegistry = nextRegistry.copy(hiddenIds = it.toSet()) }

    val actions = mutableListOf<SettingsAction>()
    if (nextRegistry != registry) {
        actions += SettingsAction("Categories") { categoriesStore.persistRegistry(nextRegistry) }
    }
    patch.merchantCategories?.let { rows ->
        actions += SettingsAction("Learned categories") {
            categoriesStore.persistMerchantCategories(rows)
        }
    }

    // Plan rows: reconcile against the store so removed rows really go away.
    patch.trackedBills?.let { trackedBills ->
        actions += SettingsAction("Tracked bills") {
            val current = planStore.dataFlow().first().trackedBills
            val keep = trackedBills.map { it.id }.toSet()
            current.filter { it.id !in keep }.forEach { planStore.deleteBill(it.id) }
            trackedBills.forEach { planStore.saveBill(it) }
        }
    }
    patch.goals?.let { goals ->
        actions += SettingsAction("Goals") {
            val current = planStore.dataFlow().first().goals
            val keep = goals.map { it.id }.toSet()
            current.filter { it.id !in keep }.forEach { planStore.deleteGoal(it.id) }
            goals.forEach { planStore.saveGoal(it) }
        }
    }
    patch.challenges?.let { challenges ->
        actions += SettingsAction("Challenges") {
            val current = planStore.dataFlow().first().challenges
            val keep = challenges.map { it.id }.toSet()
            current.filter { it.id !in keep }.forEach { planStore.deleteChallenge(it.id) }
            challenges.forEach { planStore.saveChallenge(it) }
        }
    }
    patch.budgets?.let { budgets ->
        actions += SettingsAction("Budgets") {
            val current = planStore.dataFlow().first().budgets
            val keep = budgets.map { it.id }.toSet()
            current.filter { it.id !in keep }.forEach { planStore.deleteBudget(it.id) }
            budgets.forEach { planStore.saveBudget(it) }
        }
    }

    val store = settingsStore
    patch.accounts?.let { accounts ->
        if (store != null) {
            actions += SettingsAction("Accounts") {
                store.setString(ACCOUNTS_SETTINGS_KEY, encodeAccountRows(accounts))
            }
        }
    }
    patch.rules?.let { rules ->
        actions += SettingsAction("Smart rules") { rulesStore.persist(rules.map { it.rule }) }
    }
    patch.consciencePrefs?.let { prefs ->
        actions += SettingsAction("Conscience alerts") { settingsStore?.setConsciencePrefs(prefs) }
    }
    patch.insightDismissals?.let { dismissals ->
        actions += SettingsAction("Dismissed insights") {
            settingsStore?.setString(
                INSIGHT_DISMISSALS_SETTINGS_KEY,
                encodeInsightDismissals(dismissals),
            )
        }
    }
    val homeSectionOrder = patch.homeSectionOrder
    val homeHiddenSections = patch.homeHiddenSections
    if (homeSectionOrder != null && homeHiddenSections != null) {
        actions += SettingsAction("Home layout") {
            settingsStore?.setString(HOME_SECTION_ORDER_KEY, JSONArray(homeSectionOrder).toString())
            settingsStore?.setString(
                HOME_HIDDEN_SECTIONS_KEY,
                JSONArray(homeHiddenSections).toString(),
            )
        }
    }
    if (present("themeMode")) {
        actions += SettingsAction("Theme") {
            settingsStore?.setString(THEME_MODE_KEY, patch.themeMode.wire)
        }
    }
    if (present("stealth")) {
        actions += SettingsAction("Privacy mode") { privacyStore.setStealth(patch.stealth) }
    }
    if (present("hapticsEnabled")) {
        actions += SettingsAction("Haptics") {
            settingsStore?.setBoolean(HAPTICS_SETTINGS_KEY, patch.hapticsEnabled)
        }
    }
    if (present("monthlyLimitPaise")) {
        actions += SettingsAction("Monthly limit") {
            settingsStore?.setLong(MONTHLY_LIMIT_KEY, patch.monthlyLimitPaise)
        }
    }
    val numberFormat = patch.numberFormat
    if (numberFormat != null) {
        actions += SettingsAction("Number format") {
            settingsStore?.setString(
                NUMBER_FORMAT_SETTINGS_KEY,
                if (numberFormat == NumberGrouping.INTL) "intl" else "in",
            )
        }
    }
    val dateFormat = patch.dateFormat
    if (dateFormat != null) {
        actions += SettingsAction("Date format") {
            settingsStore?.setString(DATE_FORMAT_SETTINGS_KEY, dateFormat.wire)
        }
    }
    val profileName = patch.profileName
    if (profileName != null) {
        actions += SettingsAction("Profile name") {
            settingsStore?.setString(PROFILE_NAME_SETTINGS_KEY, profileName)
        }
    }
    val lockTimeoutMs = patch.lockTimeoutMs
    if (lockTimeoutMs != null) {
        actions += SettingsAction("App lock timeout") {
            appLockStore.setTimeout(kotlin.math.round(lockTimeoutMs).toLong())
        }
    }
    val homeBanner = patch.homeBannerDismissedForPeriod
    if (homeBanner != null) {
        actions += SettingsAction("Home banner") {
            settingsStore?.setString(HOME_BANNER_DISMISSED_KEY, homeBanner)
        }
    }

    val applied = mutableListOf<String>()
    actions.forEachIndexed { index, action ->
        try {
            action.run()
            applied += action.label
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return SettingsApplyResult(
                applied = applied,
                failed = action.label,
                skipped = actions.drop(index + 1).map { it.label },
                failureMessage = e.message ?: "unknown error",
            )
        }
    }
    return SettingsApplyResult(applied = applied)
}

/* ---------------- small Android-side codecs ---------------- */

private fun displayNameOf(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }
}.getOrNull()

/** SAF `OpenableColumns.SIZE`, or null when the provider does not report one. */
private fun sizeOf(context: Context, uri: Uri): Long? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
        ?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) {
                cursor.getLong(index)
            } else {
                null
            }
        }
}.getOrNull()

private fun jsonValueToAny(value: Any?): Any? = when (value) {
    null, JSONObject.NULL -> null
    is JSONObject -> LinkedHashMap<String, Any?>().apply {
        for (key in value.keys()) put(key, jsonValueToAny(value.opt(key)))
    }
    is JSONArray -> (0 until value.length()).map { jsonValueToAny(value.opt(it)) }
    else -> value
}

@Suppress("UNCHECKED_CAST")
private fun parseBackupObject(text: String): Map<String, Any?>? = runCatching {
    val value = JSONTokener(text).nextValue()
    if (value is JSONObject) jsonValueToAny(value) as Map<String, Any?> else null
}.getOrNull()

private fun decodeStringList(raw: String?): List<String>? {
    if (raw.isNullOrBlank()) return null
    return runCatching {
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { index ->
            array.optString(index, "").takeIf { it.isNotEmpty() }
        }
    }.getOrNull()
}

private fun encodeAccountRows(rows: List<io.kharcha.data.AccountRow>): String = JSONArray().apply {
    rows.forEach { row ->
        val obj = JSONObject()
        for ((key, value) in accountToWire(row)) obj.put(key, value ?: JSONObject.NULL)
        put(obj)
    }
}.toString()

package io.kharcha.nativeapp.ui

import io.kharcha.logic.BackupCrypto
import io.kharcha.logic.ExportRange
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.Instant
import java.time.ZoneOffset

/**
 * Pure helpers for the encrypted backup screen (JS `EncryptedBackupSheet` +
 * `backupCrypto`/`backupPreview` copy). No Android or Compose imports, so the
 * passphrase rules, file naming, size copy and preview summary are all
 * JVM-unit-testable.
 */

enum class BackupMode { EXPORT, RESTORE }

/** Export passphrase rules, exactly the JS checks (empty, short, mismatch). */
sealed interface PassphraseCheck {
    data object Ok : PassphraseCheck
    data class Invalid(val message: String) : PassphraseCheck
}

const val BACKUP_PASSPHRASE_EMPTY = "Enter a passphrase first."
const val BACKUP_PASSPHRASE_SHORT = "Use a passphrase of at least 12 characters."
const val BACKUP_PASSPHRASE_MISMATCH = "Passphrases do not match."

const val BACKUP_EXPORT_SUCCESS =
    "Encrypted backup saved — keep your passphrase safe, it cannot be recovered."
// GCM cannot separate a wrong key from tampered bytes, so this copy covers a
// damaged file too; a file that is not even a well-formed envelope gets its
// own distinct copy.
const val BACKUP_WRONG_PASSPHRASE =
    "Wrong passphrase or damaged file — check the passphrase and try again."
const val BACKUP_CORRUPT_FILE =
    "This file is not a valid encrypted backup. Choose a kharcha-backup.enc.json file."
const val BACKUP_UNSUPPORTED_VERSION =
    "This backup was made by a newer version of Kharcha and cannot be restored here. " +
        "Update the app, then try again."

fun validateExportPassphrase(passphrase: String, confirmPassphrase: String): PassphraseCheck = when {
    passphrase.isEmpty() -> PassphraseCheck.Invalid(BACKUP_PASSPHRASE_EMPTY)
    passphrase.length < BackupCrypto.MIN_PASSPHRASE_LENGTH ->
        PassphraseCheck.Invalid(BACKUP_PASSPHRASE_SHORT)
    passphrase != confirmPassphrase -> PassphraseCheck.Invalid(BACKUP_PASSPHRASE_MISMATCH)
    else -> PassphraseCheck.Ok
}

/** Restore only needs a picked envelope and a non-empty passphrase (no length floor: legacy files). */
fun canDecryptBackup(fileLoaded: Boolean, passphrase: String): Boolean =
    fileLoaded && passphrase.isNotEmpty()

/** Suggested SAF file name, UTC date like the JS `new Date().toISOString().slice(0, 10)`. */
fun backupFileName(nowMs: Long): String {
    val date = Instant.ofEpochMilli(nowMs).atZone(ZoneOffset.UTC).toLocalDate().toString()
    return "kharcha-backup-$date.json"
}

/** Human file size for the success line ("512 B", "1.5 KB", "2 MB"). */
fun formatFileSize(bytes: Long): String {
    val size = bytes.coerceAtLeast(0L)
    return when {
        size < 1024L -> "$size B"
        size < 1024L * 1024L -> "${oneDecimal(size / 1024.0)} KB"
        size < 1024L * 1024L * 1024L -> "${oneDecimal(size / (1024.0 * 1024.0))} MB"
        else -> "${oneDecimal(size / (1024.0 * 1024.0 * 1024.0))} GB"
    }
}

private fun oneDecimal(value: Double): String {
    val tenths = kotlin.math.round(value * 10.0).toLong()
    val whole = tenths / 10
    val fraction = tenths % 10
    return if (fraction == 0L) "$whole" else "$whole.$fraction"
}

/* ---------------- restore input size guard ---------------- */

/** Upper bound for a user-picked backup file, checked before it is read. */
const val BACKUP_MAX_IMPORT_BYTES: Long = 16L * 1024L * 1024L

/**
 * SAF size guard: [sizeBytes] is the `OpenableColumns.SIZE` value, or null when
 * the provider does not report one. An unknown size is allowed here because
 * [readBoundedText] still enforces the cap while reading.
 */
fun importFileTooLarge(sizeBytes: Long?, maxBytes: Long = BACKUP_MAX_IMPORT_BYTES): Boolean =
    sizeBytes != null && sizeBytes > maxBytes

/** Honest refusal copy for a known oversized pick; null when the file may be read. */
fun importSizeError(sizeBytes: Long?, maxBytes: Long = BACKUP_MAX_IMPORT_BYTES): String? {
    val size = sizeBytes ?: return null
    if (size <= maxBytes) return null
    return "That file is ${formatFileSize(size)}. Encrypted backups must be " +
        "${formatFileSize(maxBytes)} or smaller."
}

/** A picked backup exceeded [maxBytes]; the message never claims an exact size. */
class BackupImportTooLargeException(
    val maxBytes: Long = BACKUP_MAX_IMPORT_BYTES,
    val actualBytes: Long? = null,
) : Exception(
    actualBytes?.let { importSizeError(it, maxBytes) }
        ?: "That file is larger than ${formatFileSize(maxBytes)}. " +
        "Choose a smaller encrypted backup.",
)

/**
 * Reads [stream] as UTF-8 but stops just past [maxBytes], so a provider that
 * lies about (or omits) its size cannot make the screen buffer an unbounded file.
 */
fun readBoundedText(stream: InputStream, maxBytes: Long = BACKUP_MAX_IMPORT_BYTES): String {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    var total = 0L
    while (true) {
        val read = stream.read(buffer)
        if (read < 0) break
        total += read
        if (total > maxBytes) throw BackupImportTooLargeException(maxBytes)
        out.write(buffer, 0, read)
    }
    return out.toByteArray().toString(Charsets.UTF_8)
}

/** One settings section present in a decrypted backup, with an optional row count. */
data class BackupSectionSummary(
    val key: String,
    val label: String,
    val count: Int? = null,
)

data class BackupPreviewSummary(
    val transactionCount: Int,
    val sections: List<BackupSectionSummary>,
)

/**
 * Enumerates what a decrypted backup carries for the confirm card: the
 * transaction count plus every settings section this build can apply. Empty
 * arrays/objects are omitted exactly like `buildBackupPayload` omits them, so
 * the list never promises a section the restore would skip.
 */
fun summarizeBackup(parsed: Map<String, Any?>): BackupPreviewSummary {
    val sections = mutableListOf<BackupSectionSummary>()

    fun list(key: String): List<*>? = parsed[key] as? List<*>
    fun map(key: String): Map<*, *>? = parsed[key] as? Map<*, *>
    fun add(key: String, label: String, count: Int? = null) {
        sections += BackupSectionSummary(key, label, count)
    }

    parsed["themeMode"]?.let { add("themeMode", "Theme") }
    parsed["stealth"]?.let { add("stealth", "Privacy mode") }
    parsed["hapticsEnabled"]?.let { add("hapticsEnabled", "Haptics") }
    (parsed["monthlyLimitPaise"] as? Number)?.let { add("monthlyLimitPaise", "Monthly limit") }
    map("categoryLimitsPaise")?.takeIf { it.isNotEmpty() }
        ?.let { add("categoryLimitsPaise", "Category limits", it.size) }
    list("customCategories")?.takeIf { it.isNotEmpty() }
        ?.let { add("customCategories", "Custom categories", it.size) }
    list("hiddenCategoryIds")?.takeIf { it.isNotEmpty() }
        ?.let { add("hiddenCategoryIds", "Hidden categories", it.size) }
    map("merchantCategories")?.takeIf { it.isNotEmpty() }
        ?.let { add("merchantCategories", "Learned categories", it.size) }
    parsed["profileName"]?.let { add("profileName", "Profile name") }
    (parsed["lockTimeoutMs"] as? Number)?.takeIf { it.toDouble() > 0.0 }
        ?.let { add("lockTimeoutMs", "App lock timeout") }
    list("accounts")?.takeIf { it.isNotEmpty() }?.let { add("accounts", "Accounts", it.size) }
    list("budgets")?.takeIf { it.isNotEmpty() }?.let { add("budgets", "Budgets", it.size) }
    list("trackedBills")?.takeIf { it.isNotEmpty() }
        ?.let { add("trackedBills", "Tracked bills", it.size) }
    list("goals")?.takeIf { it.isNotEmpty() }?.let { add("goals", "Goals", it.size) }
    list("challenges")?.takeIf { it.isNotEmpty() }
        ?.let { add("challenges", "Challenges", it.size) }
    list("rules")?.takeIf { it.isNotEmpty() }?.let { add("rules", "Smart rules", it.size) }
    map("consciencePrefs")?.let { add("consciencePrefs", "Conscience alerts") }
    map("insightDismissals")?.takeIf { it.isNotEmpty() }
        ?.let { add("insightDismissals", "Dismissed insights", it.size) }
    if (list("homeSectionOrder") != null || list("homeHiddenSections") != null) {
        add("homeSectionOrder", "Home layout")
    }
    parsed["numberFormat"]?.let { add("numberFormat", "Number format") }
    parsed["dateFormat"]?.let { add("dateFormat", "Date format") }
    parsed["homeBannerDismissedForPeriod"]?.let { add("homeBannerDismissedForPeriod", "Home banner") }

    return BackupPreviewSummary(
        transactionCount = list("transactions")?.size ?: 0,
        sections = sections,
    )
}

/**
 * Confirm-card copy. Restore replaces matching settings AND the ledger
 * (the seam has a wholesale replace), so the copy says so plainly before
 * the destructive confirm. A null [currentTransactionCount] means the count
 * could not be loaded, so the copy omits it instead of claiming zero.
 */
fun restoreConfirmMessage(backupTransactionCount: Int, currentTransactionCount: Int?): String {
    val entries = if (backupTransactionCount == 1) {
        "1 transaction entry"
    } else {
        "$backupTransactionCount transaction entries"
    }
    val current = when (currentTransactionCount) {
        null -> null
        1 -> "1 transaction"
        else -> "$currentTransactionCount transactions"
    }
    val ledger = if (current == null) "its ledger" else "its ledger ($current)"
    return "This backup contains $entries. Restoring replaces this device's matching " +
        "settings and $ledger with the backup's rows."
}

/* ---------------- restore ordering & reporting ---------------- */

/** Restore steps, always run in [restoreSteps] order. */
enum class RestoreStep { LEDGER, SETTINGS }

/**
 * The ledger replace is one SQLite transaction and runs first: when it fails
 * nothing else has changed yet, and a later settings failure can be reported
 * against an already-restored ledger.
 */
fun restoreSteps(hasTransactions: Boolean): List<RestoreStep> = buildList {
    if (hasTransactions) add(RestoreStep.LEDGER)
    add(RestoreStep.SETTINGS)
}

/** What [restoreSteps]' SETTINGS step managed to write. */
data class SettingsApplyResult(
    val applied: List<String> = emptyList(),
    val failed: String? = null,
    val skipped: List<String> = emptyList(),
    val failureMessage: String? = null,
)

private fun invalidRowCopy(count: Int): String =
    if (count == 1) "1 invalid row dropped" else "$count invalid rows dropped"

/** One status line for a restore, whether it fully, partly or barely succeeded. */
fun restoreReport(
    ledgerPresent: Boolean,
    restoredRows: Int,
    droppedRows: Int,
    settings: SettingsApplyResult,
): String = buildString {
    if (!ledgerPresent) {
        append("Ledger: no transaction rows in this backup.")
    } else {
        append("Ledger: $restoredRows restored")
        if (droppedRows > 0) append(", ${invalidRowCopy(droppedRows)}")
        append(".")
    }
    when {
        settings.failed != null -> {
            if (settings.applied.isNotEmpty()) {
                append(" Settings restored: ${settings.applied.joinToString(", ")}.")
            }
            append(
                " Could not restore ${settings.failed}: " +
                    "${settings.failureMessage ?: "unknown error"}.",
            )
            if (settings.skipped.isNotEmpty()) {
                append(" Not restored: ${settings.skipped.joinToString(", ")}.")
            }
        }
        settings.applied.isEmpty() -> append(" No matching settings in this backup.")
        else -> append(" Settings restored: ${settings.applied.joinToString(", ")}.")
    }
}

/** The ledger replace failed, so no settings were touched (it runs first). */
fun ledgerRestoreError(cause: String): String =
    "Could not replace the ledger, so no settings were changed: $cause"

/** Settings failed outside a reported step; say what already landed. */
fun settingsRestoreError(applied: List<String>, cause: String): String = buildString {
    append("Ledger restored, but settings failed: ")
    append(if (cause.endsWith(".")) cause else "$cause.")
    if (applied.isNotEmpty()) append(" Applied before the failure: ${applied.joinToString(", ")}.")
}

fun decryptErrorCopy(kind: BackupCrypto.DecryptResult.ErrorKind): String = when (kind) {
    BackupCrypto.DecryptResult.ErrorKind.WRONG_PASSPHRASE -> BACKUP_WRONG_PASSPHRASE
    BackupCrypto.DecryptResult.ErrorKind.CORRUPT -> BACKUP_CORRUPT_FILE
}

/**
 * A well-formed Kharcha envelope whose version is newer than this build:
 * the decrypt path reports CORRUPT (the version is not accepted), but the
 * UI can say something more useful than "not a valid encrypted backup".
 */
fun unsupportedEnvelopeVersion(envelope: Map<String, Any?>): Int? {
    if (envelope["app"] != BackupCrypto.ENVELOPE_APP) return null
    val version = (envelope["version"] as? Number)?.toInt() ?: return null
    return version.takeIf { it > BackupCrypto.ENVELOPE_VERSION }
}

/* ---------------- plain CSV / JSON export (JS `ExportDialog`) ---------------- */

/**
 * Plain, unencrypted transaction export (JS `ExportDialog`): the two formats
 * with the exact JS file names and MIME types used for the SAF document.
 */
enum class PlainExportFormat(
    val label: String,
    val hint: String,
    val mimeType: String,
    val fileName: String,
) {
    CSV("CSV", "Spreadsheet", "text/csv", "kharcha-export.csv"),
    JSON("JSON", "For apps & tools", "application/json", "kharcha-export.json"),
}

/** JS `RANGE_OPTIONS` labels, in the dialog's order. */
fun exportRangeLabel(range: ExportRange): String = when (range) {
    ExportRange.THIS_MONTH -> "This month"
    ExportRange.LAST_3_MONTHS -> "Last 3 months"
    ExportRange.ALL -> "All"
}

/**
 * JS `countLabel`: "No transactions in this range" or "N transaction(s)".
 * [loadFailed] wins over the count so a load exception never renders as an
 * empty ledger.
 */
fun exportCountLabel(count: Int, loadFailed: Boolean = false): String = when {
    loadFailed -> "Could not load transactions."
    count <= 0 -> "No transactions in this range"
    count == 1 -> "1 transaction"
    else -> "$count transactions"
}

/**
 * Stealth only hides amounts on screen; an export always carries the real
 * values, so the native dialog says so before the SAF picker opens.
 */
const val PLAIN_EXPORT_STEALTH_WARNING =
    "Stealth mode only hides amounts on screen. This file contains your real " +
        "amounts, merchants, notes and account details in plain text."

/** Success line with the SAF file name, written size and exported rows. */
fun plainExportSuccess(fileName: String, bytes: Long, rowCount: Int): String {
    val rows = if (rowCount == 1) "1 transaction" else "$rowCount transactions"
    return "Saved $fileName (${formatFileSize(bytes)}) with $rows."
}

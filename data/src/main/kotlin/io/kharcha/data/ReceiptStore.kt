package io.kharcha.data

import android.content.ContentResolver
import android.net.Uri
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale

/** Hard cap for one copied receipt image (8 MiB). */
const val RECEIPT_MAX_BYTES: Long = 8L * 1024 * 1024

/** Directory under the app's private files dir that holds receipts + the index. */
const val RECEIPT_DIR_NAME: String = "receipts"

private const val RECEIPT_INDEX_NAME: String = "index.tsv"

/** Supported receipt image types, keyed by canonical mime. */
val RECEIPT_IMAGE_MIME_TO_EXT: Map<String, String> = linkedMapOf(
    "image/jpeg" to "jpg",
    "image/png" to "png",
    "image/webp" to "webp",
    "image/heic" to "heic",
    "image/heif" to "heif",
    "image/gif" to "gif",
)

private val RECEIPT_EXTENSIONS: Set<String> = RECEIPT_IMAGE_MIME_TO_EXT.values.toSet()

// Only a positive decimal transaction id plus a known image extension. This is
// the whole path allowlist: no separators, no dots beyond the extension, no
// control characters, so a tampered index can never escape the receipts dir.
private val RECEIPT_PATH_RE = Regex("^[1-9][0-9]{0,18}\\.(?:${RECEIPT_EXTENSIONS.joinToString("|")})$")

/** One transaction's receipt: a path relative to the receipts dir plus its mime. */
data class ReceiptRef(val relativePath: String, val mime: String)

/** Honest outcome of attaching a picked image. */
sealed interface ReceiptSaveResult {
    data class Saved(val ref: ReceiptRef) : ReceiptSaveResult
    data class TooLarge(val maxBytes: Long) : ReceiptSaveResult
    data class Rejected(val message: String) : ReceiptSaveResult
    data class Failed(val message: String) : ReceiptSaveResult
}

/**
 * A receipt edit in progress: where the sheet started and where it is now.
 * [dirty] is explicit because a replace can keep the same relative path while
 * changing the bytes, so ref equality alone cannot detect it.
 */
data class ReceiptChange(
    val original: ReceiptRef?,
    val current: ReceiptRef?,
    val dirty: Boolean = original != current,
)

/** File operations needed to settle a [ReceiptChange]. */
data class ReceiptChangePlan(
    val delete: List<String> = emptyList(),
    val restore: List<String> = emptyList(),
)

/** On save the current file stays; only a superseded original is deleted. */
fun receiptCommitPlan(change: ReceiptChange): ReceiptChangePlan {
    if (!change.dirty) return ReceiptChangePlan()
    val original = change.original ?: return ReceiptChangePlan()
    val current = change.current
    val delete = when {
        current == null -> listOf(original.relativePath)
        current.relativePath == original.relativePath -> emptyList()
        else -> listOf(original.relativePath)
    }
    return ReceiptChangePlan(delete = delete)
}

/** On cancel discard the current file and put the original back. */
fun receiptRevertPlan(change: ReceiptChange): ReceiptChangePlan {
    if (!change.dirty) return ReceiptChangePlan()
    val original = change.original
    val current = change.current
    if (original == null) {
        return ReceiptChangePlan(delete = listOfNotNull(current?.relativePath))
    }
    val delete =
        if (current != null && current.relativePath != original.relativePath) {
            listOf(current.relativePath)
        } else {
            emptyList()
        }
    return ReceiptChangePlan(delete = delete, restore = listOf(original.relativePath))
}

// ---- Pure helpers (JVM-testable; no Android types) ----

/** Transaction ids are numbers, so the safe file stem is their decimal text. */
fun receiptSafeId(txId: Long): String = txId.toString()

/** Canonical supported image mime, or null for anything else (incl. non-images). */
fun normalizeReceiptMime(raw: String?): String? {
    val mime = raw?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT) ?: return null
    val canonical = if (mime == "image/jpg") "image/jpeg" else mime
    return canonical.takeIf { it in RECEIPT_IMAGE_MIME_TO_EXT }
}

fun receiptExtensionForMime(mime: String?): String? =
    normalizeReceiptMime(mime)?.let { RECEIPT_IMAGE_MIME_TO_EXT[it] }

/** Reverse lookup used when restoring a backed-up receipt from its extension. */
fun receiptMimeForExtension(extension: String?): String? {
    val ext = extension?.trim()?.lowercase(Locale.ROOT) ?: return null
    return RECEIPT_IMAGE_MIME_TO_EXT.entries.firstOrNull { it.value == ext }?.key
}

/** Relative path for a transaction's receipt, or null for an unsupported mime. */
fun receiptRelativePath(txId: Long, mime: String?): String? {
    val ext = receiptExtensionForMime(mime) ?: return null
    return "${receiptSafeId(txId)}.$ext"
}

/** Accepts only a bare, allowlisted `<positive-id>.<image-ext>` path. */
fun sanitizeReceiptRelativePath(raw: String?): String? {
    val path = raw?.trim() ?: return null
    if (path.length > 120) return null
    return path.takeIf { RECEIPT_PATH_RE.matches(it) }
}

/** A ref is valid only when its path is exactly the one its id + mime produce. */
fun sanitizeReceiptRef(txId: Long, relativePath: String?, mime: String?): ReceiptRef? {
    if (txId <= 0L) return null
    val path = sanitizeReceiptRelativePath(relativePath) ?: return null
    val cleanMime = normalizeReceiptMime(mime) ?: return null
    if (path != receiptRelativePath(txId, cleanMime)) return null
    return ReceiptRef(path, cleanMime)
}

/**
 * Parses the tab-separated index (`id<TAB>path<TAB>mime`). Junk lines and refs
 * that fail [sanitizeReceiptRef] are dropped; later lines win on duplicates.
 */
fun parseReceiptIndex(text: String?): Map<Long, ReceiptRef> {
    val out = LinkedHashMap<Long, ReceiptRef>()
    for (line in text.orEmpty().lineSequence()) {
        val parts = line.trim().split('\t')
        if (parts.size != 3) continue
        val txId = parts[0].toLongOrNull() ?: continue
        val ref = sanitizeReceiptRef(txId, parts[1], parts[2]) ?: continue
        out[txId] = ref
    }
    return out
}

/** Deterministic index text (sorted by id) so rewrites are diff-stable. */
fun serializeReceiptIndex(entries: Map<Long, ReceiptRef>): String =
    entries.entries
        .sortedBy { it.key }
        .joinToString(separator = "") { (txId, ref) ->
            "$txId\t${ref.relativePath}\t${ref.mime}\n"
        }

/**
 * Copies [input] to [output], refusing to write more than [maxBytes].
 * Returns the byte count, or null as soon as the stream would exceed the cap
 * (the caller is expected to discard its temp file).
 */
fun copyReceiptStream(
    input: InputStream,
    output: OutputStream,
    maxBytes: Long = RECEIPT_MAX_BYTES,
): Long? {
    if (maxBytes <= 0L) return null
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0L
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        if (read == 0) continue
        total += read
        if (total > maxBytes) return null
        output.write(buffer, 0, read)
    }
    output.flush()
    return total
}

// ---- Android-backed store ----

/**
 * Receipt images in app-private storage, one per transaction id.
 *
 * The index maps id -> relative path + mime; images live next to it under
 * `filesDir/receipts`. [save] copies the picked stream with a hard size cap and
 * deletes the previous image when it is replaced, [delete] removes both.
 * The manager takes a [ContentResolver] so all filesystem/path rules stay in
 * the pure helpers above and can be unit-tested on the JVM.
 */
class ReceiptStore(
    filesDir: File,
    private val resolver: ContentResolver,
) {
    private val root = File(filesDir, RECEIPT_DIR_NAME)
    private val indexFile = File(root, RECEIPT_INDEX_NAME)
    private val pendingDir = File(root, ".pending")

    /** Stored receipt for [txId], or null when absent (or the file vanished). */
    @Synchronized
    fun load(txId: Long): ReceiptRef? {
        val ref = readIndex()[txId] ?: return null
        val file = fileFor(txId, ref) ?: return null
        return ref.takeIf { file.isFile }
    }

    /**
     * Starts an edit session for [txId]: drops backups left by a dead session
     * (the index is the source of truth) and returns the receipt as it is now.
     */
    @Synchronized
    fun beginEdit(txId: Long): ReceiptRef? {
        clearPending(txId)
        return load(txId)
    }

    /**
     * Attaches/replaces during an edit. The original bytes are copied to a
     * pending backup first, so a later [revertEdit] can restore them even when
     * the new image reuses the same path.
     */
    @Synchronized
    fun saveForEdit(txId: Long, uri: Uri, original: ReceiptRef?): ReceiptSaveResult {
        if (!ensureBackup(txId, original)) {
            return ReceiptSaveResult.Failed("Couldn't prepare the receipt change.")
        }
        return save(txId, uri)
    }

    /** Removes during an edit, keeping the original backed up until settled. */
    @Synchronized
    fun deleteForEdit(txId: Long, original: ReceiptRef?): Boolean {
        if (!ensureBackup(txId, original)) return false
        delete(txId)
        return readIndex()[txId] == null
    }

    /** Save path: the current file wins and the pending original is dropped. */
    @Synchronized
    fun commitEdit(txId: Long) {
        clearPending(txId)
    }

    /**
     * Cancel path: discard the current file and restore the original bytes.
     * Returns false when the original backup could not be restored.
     */
    @Synchronized
    fun revertEdit(txId: Long, original: ReceiptRef?): Boolean {
        val current = readIndex()[txId]
        val backup = original?.let { File(pendingDir, it.relativePath) }
        val dirty = backup?.isFile == true || current != original
        val plan = receiptRevertPlan(ReceiptChange(original, current, dirty))
        return try {
            plan.delete.forEach { path ->
                sanitizeReceiptRelativePath(path)?.let { File(root, it).delete() }
            }
            if (plan.restore.isNotEmpty()) {
                if (backup == null || !backup.isFile) return false
                val target = sanitizeReceiptRelativePath(plan.restore.first()) ?: return false
                val mime = receiptMimeForExtension(target.substringAfterLast('.')) ?: return false
                backup.copyTo(File(root, target), overwrite = true)
                writeIndex(readIndex().toMutableMap().apply { put(txId, ReceiptRef(target, mime)) })
            } else if (original == null && current != null) {
                writeIndex(readIndex().toMutableMap().apply { remove(txId) })
            }
            backup?.delete()
            true
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun clearPending(txId: Long) {
        pendingDir.listFiles()
            ?.filter { it.name.startsWith("$txId.") }
            ?.forEach { it.delete() }
    }

    private fun ensureBackup(txId: Long, original: ReceiptRef?): Boolean {
        if (original == null) return true
        val backup = File(pendingDir, original.relativePath)
        if (backup.isFile) return true
        val source = fileFor(txId, original) ?: return false
        if (!source.isFile) return true
        return try {
            pendingDir.mkdirs()
            val temp = File.createTempFile("backup-", ".tmp", pendingDir)
            try {
                source.copyTo(temp, overwrite = true)
                if (!temp.renameTo(backup)) {
                    temp.copyTo(backup, overwrite = true)
                    temp.delete()
                }
                backup.isFile
            } finally {
                temp.delete()
            }
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    /** Resolves a ref to a file inside the receipts dir, or null if it escapes it. */
    fun fileFor(txId: Long, ref: ReceiptRef): File? {
        val clean = sanitizeReceiptRef(txId, ref.relativePath, ref.mime) ?: return null
        return try {
            val rootDir = root.canonicalFile
            val file = File(rootDir, clean.relativePath).canonicalFile
            file.takeIf { it.parentFile == rootDir }
        } catch (_: IOException) {
            null
        }
    }

    @Synchronized
    fun save(txId: Long, uri: Uri): ReceiptSaveResult {
        if (txId <= 0L) return ReceiptSaveResult.Rejected("Unknown transaction.")
        val rawMime = try {
            resolver.getType(uri)
        } catch (_: SecurityException) {
            null
        }
        val mime = normalizeReceiptMime(rawMime)
            ?: return ReceiptSaveResult.Rejected(
                "Pick a JPEG, PNG, WebP, HEIC or GIF image."
            )
        val relativePath = receiptRelativePath(txId, mime)
            ?: return ReceiptSaveResult.Rejected("Pick a supported image.")
        val target = File(root, relativePath)
        val previous = readIndex()[txId]

        return try {
            root.mkdirs()
            val temp = File.createTempFile("receipt-", ".tmp", root)
            try {
                val copied = resolver.openInputStream(uri)?.use { input ->
                    temp.outputStream().use { output ->
                        copyReceiptStream(input, output)
                    }
                } ?: return ReceiptSaveResult.Rejected("Couldn't open the selected image.")
                if (copied == null) return ReceiptSaveResult.TooLarge(RECEIPT_MAX_BYTES)
                if (copied <= 0L) return ReceiptSaveResult.Rejected("The selected image is empty.")

                if (target.exists() && !target.delete()) {
                    return ReceiptSaveResult.Failed("Couldn't replace the existing receipt.")
                }
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }

                val ref = ReceiptRef(relativePath, mime)
                writeIndex(readIndex().toMutableMap().apply { put(txId, ref) })
                // Orphan cleanup: only after the new image + index are committed.
                sanitizeReceiptRelativePath(previous?.relativePath)
                    ?.takeIf { it != relativePath }
                    ?.let { File(root, it).delete() }
                ReceiptSaveResult.Saved(ref)
            } finally {
                temp.delete()
            }
        } catch (e: IOException) {
            ReceiptSaveResult.Failed(e.message ?: "Couldn't save the receipt.")
        } catch (e: SecurityException) {
            ReceiptSaveResult.Failed(e.message ?: "Couldn't read the selected image.")
        }
    }

    /** Removes the index entry and the image. Returns true when an entry existed. */
    @Synchronized
    fun delete(txId: Long): Boolean {
        val entries = readIndex().toMutableMap()
        val removed = entries.remove(txId) ?: return false
        return try {
            writeIndex(entries)
            sanitizeReceiptRelativePath(removed.relativePath)
                ?.let { File(root, it).delete() }
            true
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun readIndex(): Map<Long, ReceiptRef> =
        try {
            if (indexFile.isFile) parseReceiptIndex(indexFile.readText()) else emptyMap()
        } catch (_: IOException) {
            emptyMap()
        }

    private fun writeIndex(entries: Map<Long, ReceiptRef>) {
        root.mkdirs()
        val temp = File(root, "$RECEIPT_INDEX_NAME.tmp")
        temp.writeText(serializeReceiptIndex(entries))
        if (!temp.renameTo(indexFile)) {
            indexFile.writeText(serializeReceiptIndex(entries))
            temp.delete()
        }
    }
}

package io.kharcha.logic

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Port of `kharcha/src/utils/backupCrypto.ts` — passphrase-encrypted backup
 * envelope (AES-256-GCM + PBKDF2-HMAC-SHA256), pure JCA (no Android types,
 * so JVM tests cover it; same primitives-seam shape as the JS original).
 *
 * Envelope JSON field order matches JS `JSON.stringify` insertion order.
 * Decrypt mirrors JS result semantics exactly:
 *  - shape/base64/length problems -> CORRUPT
 *  - GCM tag failure (wrong passphrase OR tampered) -> WRONG_PASSPHRASE
 */
object BackupCrypto {

    const val ENVELOPE_APP = "kharcha-backup"
    const val ENVELOPE_VERSION = 1
    const val PBKDF2_ITERATIONS = 600_000
    const val MIN_PASSPHRASE_LENGTH = 12

    private const val CIPHER_ALGORITHM = "aes-256-gcm"
    private const val KDF_NAME = "pbkdf2-sha256"
    private const val KEY_LENGTH = 32
    private const val SALT_LENGTH = 16
    private const val IV_LENGTH = 12
    private const val TAG_LENGTH = 16
    private const val MAX_ITERATIONS = 2_000_000
    private const val AAD_TEXT = "kharcha-backup:v1"

    // Primitives seam mirror: tests inject deterministic randomness like the JS tests.
    internal var randomBytes: (Int) -> ByteArray = { n -> ByteArray(n).also { SecureRandom().nextBytes(it) } }

    sealed interface DecryptResult {
        data class Ok(val plaintext: String) : DecryptResult
        enum class ErrorKind { WRONG_PASSPHRASE, CORRUPT }
        data class Err(val kind: ErrorKind) : DecryptResult
    }

    private data class Envelope(
        val iterations: Int,
        val salt: ByteArray,
        val iv: ByteArray,
        val tag: ByteArray,
        val data: ByteArray,
    )

    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, KEY_LENGTH * 8)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun cipherInit(mode: Int, key: ByteArray, iv: ByteArray): Cipher {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_LENGTH * 8, iv))
        cipher.updateAAD(AAD_TEXT.toByteArray(Charsets.UTF_8))
        return cipher
    }

    /** Mirrors JS encryptBackup throws: TypeError('empty-passphrase'|'short-passphrase'). */
    fun encryptBackup(plaintextJson: String, passphrase: String): String {
        if (passphrase.isEmpty()) throw IllegalArgumentException("empty-passphrase")
        if (passphrase.length < MIN_PASSPHRASE_LENGTH) throw IllegalArgumentException("short-passphrase")
        val salt = randomBytes(SALT_LENGTH)
        val iv = randomBytes(IV_LENGTH)
        val key = deriveKey(passphrase, salt, PBKDF2_ITERATIONS)
        val cipher = cipherInit(Cipher.ENCRYPT_MODE, key, iv)
        // JCA GCM encrypt appends the tag to the ciphertext; JS carries it
        // separately, so split the trailing TAG_LENGTH bytes back out.
        val sealed = cipher.doFinal(plaintextJson.toByteArray(Charsets.UTF_8))
        val tag = sealed.sliceArray(sealed.size - TAG_LENGTH until sealed.size)
        val body = sealed.sliceArray(0 until sealed.size - TAG_LENGTH)
        val b64 = Base64.getEncoder()
        fun enc(b: ByteArray) = b64.encodeToString(b)
        // Field order = JS insertion order (byte-identical envelope shape).
        return buildString {
            append("{\"app\":"); appendJsonString(ENVELOPE_APP)
            append(",\"version\":"); append(ENVELOPE_VERSION)
            append(",\"cipher\":"); appendJsonString(CIPHER_ALGORITHM)
            append(",\"kdf\":"); appendJsonString(KDF_NAME)
            append(",\"iterations\":"); append(PBKDF2_ITERATIONS)
            append(",\"salt\":"); appendJsonString(enc(salt))
            append(",\"iv\":"); appendJsonString(enc(iv))
            append(",\"tag\":"); appendJsonString(enc(tag))
            append(",\"data\":"); appendJsonString(enc(body))
            append("}")
        }
    }

    fun decryptBackup(envelopeJson: String, passphrase: String): DecryptResult {
        val env = parseEnvelope(envelopeJson) ?: return DecryptResult.Err(DecryptResult.ErrorKind.CORRUPT)
        if (passphrase.isEmpty()) return DecryptResult.Err(DecryptResult.ErrorKind.WRONG_PASSPHRASE)
        val key = deriveKey(passphrase, env.salt, env.iterations)
        val cipher = cipherInit(Cipher.DECRYPT_MODE, key, env.iv)
        val plainBytes = try {
            cipher.doFinal(env.data)
        } catch (_: Exception) {
            // GCM tag failure: cannot separate wrong key from tampering (JS parity).
            return DecryptResult.Err(DecryptResult.ErrorKind.WRONG_PASSPHRASE)
        }
        val plaintext = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(plainBytes)).toString()
        } catch (_: Exception) {
            return DecryptResult.Err(DecryptResult.ErrorKind.CORRUPT)
        }
        return DecryptResult.Ok(plaintext)
    }

    private fun StringBuilder.appendJsonString(s: String) {
        append('"').append(s).append('"')
    }

    private fun fieldString(json: String, name: String): String? =
        Regex("\"" + Regex.escape(name) + "\"\\s*:\\s*\"([^\"]*)\"").find(json)?.groupValues?.get(1)

    private fun fieldInt(json: String, name: String): Int? {
        val raw = Regex("\"" + Regex.escape(name) + "\"\\s*:\\s*(-?\\d+)").find(json)?.groupValues?.get(1)
            ?: return null
        // Reject non-integer number forms (1.5, 1e3) the way JS Number.isInteger does not see an int token.
        val token = Regex("\"" + Regex.escape(name) + "\"\\s*:\\s*([^,}\\s]+)").find(json)?.groupValues?.get(1)
        if (token != raw) return null
        return raw.toIntOrNull()
    }

    /** JS base64Decode tolerance: missing padding accepted, length%4==1 and >2 padding rejected. */
    private fun base64DecodeJs(text: String): ByteArray? {
        var padding = 0
        while (padding < text.length && text[text.length - 1 - padding] == '=') padding++
        if (padding > 2) return null
        val body = if (padding > 0) text.dropLast(padding) else text
        if (body.length % 4 == 1) return null
        val padded = body.padEnd((body.length + 3) / 4 * 4, '=')
        return try {
            Base64.getDecoder().decode(padded)
        } catch (_: Exception) {
            null
        }
    }

    private fun parseEnvelope(json: String): Envelope? {
        // JS: JSON.parse must yield a plain object with exact shape.
        val trimmed = json.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        if (fieldString(json, "app") != ENVELOPE_APP) return null
        if (fieldInt(json, "version") != ENVELOPE_VERSION) return null
        if (fieldString(json, "cipher") != CIPHER_ALGORITHM) return null
        if (fieldString(json, "kdf") != KDF_NAME) return null
        val iterations = fieldInt(json, "iterations") ?: return null
        if (iterations < 1 || iterations > MAX_ITERATIONS) return null
        val saltB64 = fieldString(json, "salt") ?: return null
        val ivB64 = fieldString(json, "iv") ?: return null
        val tagB64 = fieldString(json, "tag") ?: return null
        val dataB64 = fieldString(json, "data") ?: return null
        val salt = base64DecodeJs(saltB64) ?: return null
        val iv = base64DecodeJs(ivB64) ?: return null
        val tag = base64DecodeJs(tagB64) ?: return null
        val data = base64DecodeJs(dataB64) ?: return null
        if (salt.size != SALT_LENGTH || iv.size != IV_LENGTH || tag.size != TAG_LENGTH) return null
        // JCA doFinal decrypt expects tag appended to ciphertext.
        return Envelope(iterations, salt, iv, tag, data + tag)
    }
}

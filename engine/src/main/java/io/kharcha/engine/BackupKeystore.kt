package io.kharcha.engine

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore wrapper for unattended scheduled backups
 * (device-bound AES-256-GCM). Portable cross-device backups continue to use
 * passphrase-derived `io.kharcha.logic.BackupCrypto` untouched.
 *
 * Envelope format: `[4-byte magic "KBA1"][1-byte ivLen][iv][ciphertext + 16-byte GCM tag]`
 */
object BackupKeystore {
    const val KEY_ALIAS = "kharcha_auto_backup_v1"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val GCM_TAG_BYTES = 16
    private const val GCM_IV_BYTES = 12
    private val MAGIC = byteArrayOf('K'.code.toByte(), 'B'.code.toByte(), 'A'.code.toByte(), '1'.code.toByte())
    private val AAD = "kharcha-auto-backup:v1".toByteArray(Charsets.UTF_8)

    data class Envelope(val iv: ByteArray, val ciphertext: ByteArray)

    fun encodeEnvelope(iv: ByteArray, ciphertextWithTag: ByteArray): ByteArray {
        require(iv.size == GCM_IV_BYTES) { "invalid-iv-length" }
        require(ciphertextWithTag.size >= GCM_TAG_BYTES) { "ciphertext-too-short" }
        val out = ByteArray(MAGIC.size + 1 + iv.size + ciphertextWithTag.size)
        System.arraycopy(MAGIC, 0, out, 0, MAGIC.size)
        out[MAGIC.size] = iv.size.toByte()
        System.arraycopy(iv, 0, out, MAGIC.size + 1, iv.size)
        System.arraycopy(ciphertextWithTag, 0, out, MAGIC.size + 1 + iv.size, ciphertextWithTag.size)
        return out
    }

    fun decodeEnvelope(raw: ByteArray): Envelope? {
        val headerLen = MAGIC.size + 1
        if (raw.size < headerLen + GCM_IV_BYTES + GCM_TAG_BYTES) return null
        for (i in MAGIC.indices) {
            if (raw[i] != MAGIC[i]) return null
        }
        val ivLen = raw[MAGIC.size].toInt() and 0xFF
        if (ivLen != GCM_IV_BYTES) return null
        val ctOffset = headerLen + ivLen
        if (raw.size - ctOffset < GCM_TAG_BYTES) return null
        val iv = raw.copyOfRange(headerLen, ctOffset)
        val ciphertext = raw.copyOfRange(ctOffset, raw.size)
        return Envelope(iv = iv, ciphertext = ciphertext)
    }

    fun encrypt(plaintext: ByteArray): ByteArray {
        val key = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(AAD)
        val ct = cipher.doFinal(plaintext)
        return encodeEnvelope(cipher.iv, ct)
    }

    fun decrypt(envelopeBytes: ByteArray): ByteArray? {
        val envelope = decodeEnvelope(envelopeBytes) ?: return null
        return runCatching {
            val key = getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, envelope.iv))
            cipher.updateAAD(AAD)
            cipher.doFinal(envelope.ciphertext)
        }.getOrNull()
    }

    private fun getOrCreateKey(): SecretKey = synchronized(this) {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }
}

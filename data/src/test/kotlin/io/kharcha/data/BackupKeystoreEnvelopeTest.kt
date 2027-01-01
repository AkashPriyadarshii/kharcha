package io.kharcha.data

import io.kharcha.engine.BackupKeystore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BackupKeystoreEnvelopeTest {

    @Test
    fun roundTripsValidEnvelope() {
        val iv = ByteArray(12) { (it + 1).toByte() }
        val ct = ByteArray(24) { (it + 10).toByte() }
        val encoded = BackupKeystore.encodeEnvelope(iv, ct)
        val decoded = BackupKeystore.decodeEnvelope(encoded)
        assertNotNull(decoded)
        assertArrayEquals(iv, decoded!!.iv)
        assertArrayEquals(ct, decoded.ciphertext)
    }

    @Test
    fun rejectsBadMagicOrTruncatedData() {
        assertNull(BackupKeystore.decodeEnvelope(ByteArray(0)))
        assertNull(BackupKeystore.decodeEnvelope(ByteArray(10)))
        val iv = ByteArray(12) { 1 }
        val ct = ByteArray(16) { 2 }
        val encoded = BackupKeystore.encodeEnvelope(iv, ct)
        assertNull(BackupKeystore.decodeEnvelope(encoded.copyOf(encoded.size - 1)))
        val badMagic = encoded.copyOf().also { it[0] = 'X'.code.toByte() }
        assertNull(BackupKeystore.decodeEnvelope(badMagic))
        val badIvLen = encoded.copyOf().also { it[4] = 8.toByte() }
        assertNull(BackupKeystore.decodeEnvelope(badIvLen))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsShortIvOnEncode() {
        BackupKeystore.encodeEnvelope(ByteArray(8), ByteArray(16))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsShortCiphertextOnEncode() {
        BackupKeystore.encodeEnvelope(ByteArray(12), ByteArray(15))
    }
}

package io.kharcha.data

import io.kharcha.engine.api.MAX_SAFE_AMOUNT_PAISE
import io.kharcha.engine.api.isValidAmountPaise
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the pure rules behind the three new seam methods. Android's
 * SQLiteOpenHelper cannot run here, so the SQL itself is covered by the
 * gate's build plus these canonicalization/validation rules.
 */
class AccountRekeyRulesTest {

    @Test
    fun `amount gate matches the js safe-integer rules`() {
        assertTrue(isValidAmountPaise(1L))
        assertTrue(isValidAmountPaise(MAX_SAFE_AMOUNT_PAISE))
        assertFalse(isValidAmountPaise(0L))
        assertFalse(isValidAmountPaise(-1L))
        assertFalse(isValidAmountPaise(MAX_SAFE_AMOUNT_PAISE + 1L))
        assertFalse(isValidAmountPaise(Long.MIN_VALUE))
        assertFalse(isValidAmountPaise(Long.MAX_VALUE))
    }

    @Test
    fun `rekey identity canonicalizes spelling variants`() {
        assertEquals("hdfc|1234", rekeyIdentity(" HDFC |1234")?.canonicalKey)
        assertEquals("hdfc|1234", rekeyIdentity("hdfc|1234")?.canonicalKey)
        assertEquals("hdfc bank|", rekeyIdentity("HDFC  Bank|")?.canonicalKey)
    }

    @Test
    fun `rekey identity rejects unusable keys`() {
        assertNull(rekeyIdentity(null))
        assertNull(rekeyIdentity(""))
        assertNull(rekeyIdentity("|"))
        assertNull(rekeyIdentity("no-separator"))
        assertNull(rekeyIdentity("a|b|c"))
        assertNull(rekeyIdentity("hdfc|12345"))
        // parseAccountKey only accepts already-canonical digit masks.
        assertNull(rekeyIdentity("hdfc|1-234"))
    }

    @Test
    fun `transaction matching is canonical and rejects near misses`() {
        val source = rekeyIdentity("hdfc|1234")!!.canonicalKey
        assertTrue(transactionBelongsToAccount(" HDFC ", "1-234", source))
        assertTrue(transactionBelongsToAccount("hdfc", "001234", source))
        assertFalse(transactionBelongsToAccount("hdfc", null, source))
        assertFalse(transactionBelongsToAccount(null, "1234", source))
        assertFalse(transactionBelongsToAccount("icici", "1234", source))
        assertFalse(transactionBelongsToAccount(null, null, source))
    }

    @Test
    fun `rekey target carries normalized bank and mask`() {
        val target = rekeyIdentity(" HDFC BANK |9876")!!
        assertEquals("hdfc bank|9876", target.canonicalKey)
        assertEquals("hdfc bank", target.bank)
        assertEquals("9876", target.mask)
    }
}

package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountKeyTest {
    @Test fun normalizeBankNameBasic() {
        assertEquals("hdfc bank", AccountKey.normalizeBankName("  HDFC   Bank "))
        assertEquals("a b c", AccountKey.normalizeBankName("A\tB\nC"))
        assertEquals("abc", AccountKey.normalizeBankName("A" + 1.toChar() + "B" + 127.toChar() + "C"))
        assertEquals("state bank of india", AccountKey.normalizeBankName("State Bank of India"))
        assertEquals("a|b%c", AccountKey.normalizeBankName("A|B%C"))
    }

    @Test fun normalizeBankNameEmpty() {
        assertEquals("", AccountKey.normalizeBankName(null))
        assertEquals("", AccountKey.normalizeBankName(""))
        assertEquals("", AccountKey.normalizeBankName("   "))
    }

    @Test fun normalizeMaskBasic() {
        assertEquals("1234", AccountKey.normalizeMask("1234"))
        assertEquals("1234", AccountKey.normalizeMask("001234"))
        assertEquals("2345", AccountKey.normalizeMask("12345"))
        assertEquals("1234", AccountKey.normalizeMask("12-34"))
        assertEquals("1234", AccountKey.normalizeMask("xx 1234"))
        assertEquals("12", AccountKey.normalizeMask(" 1 2 "))
        assertEquals("001", AccountKey.normalizeMask("001"))
    }

    @Test fun normalizeMaskEmpty() {
        assertEquals("", AccountKey.normalizeMask(null))
        assertEquals("", AccountKey.normalizeMask(""))
        assertEquals("", AccountKey.normalizeMask("--"))
        assertEquals("", AccountKey.normalizeMask("abcd"))
    }

    @Test fun accountKeyForCanonical() {
        assertEquals("hdfc|1234", AccountKey.accountKeyFor(AccountIdentityInput(bank = " HDFC ", mask = "1234")))
        assertEquals("hdfc|1234", AccountKey.accountKeyFor(AccountIdentityInput(bank = "hdfc", mask = "1-234")))
        assertEquals("hdfc bank|1234", AccountKey.accountKeyFor(AccountIdentityInput(bank = "HDFC  BANK", mask = "001234")))
    }

    @Test fun accountKeyForDistinct() {
        assertEquals("icici|1234", AccountKey.accountKeyFor(AccountIdentityInput(bank = "ICICI", mask = "1234")))
        assertNotEquals(
            AccountKey.accountKeyFor(AccountIdentityInput(bank = "HDFC", mask = "1234")),
            AccountKey.accountKeyFor(AccountIdentityInput(bank = "ICICI", mask = "1234")),
        )
        assertEquals("hdfc|", AccountKey.accountKeyFor(AccountIdentityInput(bank = "HDFC")))
        assertNotEquals(
            AccountKey.accountKeyFor(AccountIdentityInput(bank = "HDFC")),
            AccountKey.accountKeyFor(AccountIdentityInput(bank = "HDFC", mask = "1234")),
        )
    }

    @Test fun accountKeyForMaskOnly() {
        assertEquals("|1234", AccountKey.accountKeyFor(AccountIdentityInput(mask = "1234")))
        assertNotEquals(
            AccountKey.accountKeyFor(AccountIdentityInput(mask = "1234")),
            AccountKey.accountKeyFor(AccountIdentityInput(bank = "HDFC")),
        )
    }

    @Test fun accountKeyForEscapes() {
        assertEquals("a%7Cb|1234", AccountKey.accountKeyFor(AccountIdentityInput(bank = "A|B", mask = "1234")))
        assertEquals("a%25b|1", AccountKey.accountKeyFor(AccountIdentityInput(bank = "A%B", mask = "1")))
        assertEquals("a%257cb|12", AccountKey.accountKeyFor(AccountIdentityInput(bank = "a%7Cb", mask = "12")))
        assertNotEquals(
            AccountKey.accountKeyFor(AccountIdentityInput(bank = "a|b", mask = "12")),
            AccountKey.accountKeyFor(AccountIdentityInput(bank = "a%7Cb", mask = "12")),
        )
        assertNotEquals(
            AccountKey.accountKeyFor(AccountIdentityInput(bank = "a", mask = "b|1234")),
            AccountKey.accountKeyFor(AccountIdentityInput(bank = "a|b", mask = "1234")),
        )
    }

    @Test fun accountKeyForEmptyNull() {
        assertNull(AccountKey.accountKeyFor(AccountIdentityInput()))
        assertNull(AccountKey.accountKeyFor(AccountIdentityInput(bank = null, mask = null)))
        assertNull(AccountKey.accountKeyFor(AccountIdentityInput(bank = "   ", mask = "--")))
        assertNull(AccountKey.accountKeyFor(AccountIdentityInput(bank = "", mask = "")))
        assertNull(AccountKey.accountKeyFor(null))
    }

    @Test fun parseAccountKeyInverse() {
        assertEquals(ParsedAccountKey("hdfc", "1234"), AccountKey.parseAccountKey("hdfc|1234"))
        assertEquals(
            ParsedAccountKey("hdfc", "1234"),
            AccountKey.parseAccountKey(AccountKey.accountKeyFor(AccountIdentityInput(bank = " HDFC ", mask = "1-234"))),
        )
        assertEquals(
            ParsedAccountKey("hdfc", ""),
            AccountKey.parseAccountKey(AccountKey.accountKeyFor(AccountIdentityInput(bank = "HDFC"))),
        )
        assertEquals(
            ParsedAccountKey("", "1234"),
            AccountKey.parseAccountKey(AccountKey.accountKeyFor(AccountIdentityInput(mask = "1234"))),
        )
        assertEquals(
            ParsedAccountKey("a|b%c", "12"),
            AccountKey.parseAccountKey(AccountKey.accountKeyFor(AccountIdentityInput(bank = "A|B%C", mask = "12"))),
        )
        assertEquals(
            ParsedAccountKey("a%7cb", "12"),
            AccountKey.parseAccountKey(AccountKey.accountKeyFor(AccountIdentityInput(bank = "a%7Cb", mask = "12"))),
        )
    }

    @Test fun parseAccountKeyLegacyNormalize() {
        assertEquals(ParsedAccountKey("hdfc", "1234"), AccountKey.parseAccountKey("HDFC|1234"))
        assertEquals(ParsedAccountKey("bank a", ""), AccountKey.parseAccountKey("Bank A|"))
    }

    @Test fun parseAccountKeyMalformed() {
        for (bad in listOf("", "hdfc", "|", "a|b|c", "hdfc|12345", "hdfc|12a4", "hdfc%|1", "hdfc%2|1", "hdfc%zz|1", "hdfc%7d|1")) {
            assertNull("expected null for $bad", AccountKey.parseAccountKey(bad))
        }
        assertNull(AccountKey.parseAccountKey(null))
    }

    @Test fun hintsGroupAndSkip() {
        val hints = AccountKey.accountHintsFromTxs(listOf(
            AccountHintTx(bank = " HDFC ", mask = "1234", timestampMs = 1000L),
            AccountHintTx(bank = "hdfc", mask = "1-234", timestampMs = 3000L),
            AccountHintTx(bank = "ICICI", mask = "1234", timestampMs = 2000L),
            AccountHintTx(bank = "HDFC", mask = "1234", timestampMs = 9999L, isDeleted = true),
            AccountHintTx(bank = null, mask = null, timestampMs = 5000L),
            AccountHintTx(bank = "", mask = "--", timestampMs = 6000L),
            AccountHintTx(mask = "9912", timestampMs = 500L),
        ))
        assertEquals(listOf(
            AccountHint("hdfc|1234", "hdfc", "1234", 2, 3000L),
            AccountHint("icici|1234", "icici", "1234", 1, 2000L),
            AccountHint("|9912", "", "9912", 1, 500L),
        ), hints)
    }

    @Test fun hintsInvalidTimestampsCountAsZero() {
        // JS sub-cases with NaN/Infinity timestamps dropped: Long cannot hold them.
        val hints = AccountKey.accountHintsFromTxs(listOf(
            AccountHintTx(bank = "HDFC", mask = "1"),
            AccountHintTx(bank = "HDFC", mask = "1", timestampMs = -5L),
            AccountHintTx(bank = "Axis", mask = "2", timestampMs = 42L),
            AccountHintTx(bank = "Axis", mask = "2"),
        ))
        assertEquals(listOf(
            AccountHint("axis|2", "axis", "2", 2, 42L),
            AccountHint("hdfc|1", "hdfc", "1", 2, 0L),
        ), hints)
    }

    @Test fun hintsSort() {
        val hints = AccountKey.accountHintsFromTxs(listOf(
            AccountHintTx(bank = "B", mask = "1", timestampMs = 100L),
            AccountHintTx(bank = "A", mask = "1", timestampMs = 100L),
            AccountHintTx(bank = "C", mask = "1", timestampMs = 300L),
        ))
        assertEquals(listOf("c|1", "a|1", "b|1"), hints.map { it.key })
    }

    @Test fun hintsNoMutateAndEmpty() {
        val rows = listOf(
            AccountHintTx(bank = " HDFC ", mask = "1234", timestampMs = 7L),
            AccountHintTx(bank = "hdfc", mask = "1234", timestampMs = 9L),
        )
        assertEquals(
            listOf(AccountHint("hdfc|1234", "hdfc", "1234", 2, 9L)),
            AccountKey.accountHintsFromTxs(rows),
        )
        assertTrue(AccountKey.accountHintsFromTxs(emptyList()).isEmpty())
        assertEquals(" HDFC ", rows[0].bank)
    }
}

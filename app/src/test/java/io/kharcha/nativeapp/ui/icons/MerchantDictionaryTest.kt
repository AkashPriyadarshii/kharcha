package io.kharcha.nativeapp.ui.icons

import io.kharcha.logic.CornerBadgeKind
import io.kharcha.logic.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** JUnit 4 checks for the curated merchant dictionary and payment glyph mapping. */
class MerchantDictionaryTest {

    @Test
    fun normalization() {
        assertEquals("swiggy", MerchantDictionary.normalize("  Swiggy  "))
        assertEquals("dominos pizza", MerchantDictionary.normalize("Domino's Pizza"))
        assertEquals("h m", MerchantDictionary.normalize("H&M"))
        assertEquals("booking com", MerchantDictionary.normalize("Booking.com"))
        assertEquals("hdfc bank india", MerchantDictionary.normalize("HDFC Bank India Ltd"))
        assertEquals("paytm", MerchantDictionary.normalize("Paytm Payments"))
        assertEquals("air india", MerchantDictionary.normalize("Air India"))
        assertEquals("", MerchantDictionary.normalize("   "))
    }

    @Test
    fun entriesAreNormalizedUniqueAndCategorized() {
        assertTrue(
            "expected 100-150 entries, got ${MerchantDictionary.entries.size}",
            MerchantDictionary.entries.size in 100..150,
        )
        val duplicates = MerchantDictionary.entries.groupBy { it.key }.filter { it.value.size > 1 }.keys
        assertTrue("duplicate keys: $duplicates", duplicates.isEmpty())
        for (entry in MerchantDictionary.entries) {
            assertEquals("key '${entry.key}' must be normalized", entry.key, MerchantDictionary.normalize(entry.key))
            assertTrue(
                "category '${entry.category}' of '${entry.key}' must come from Money.CATEGORIES",
                entry.category in Money.CATEGORIES,
            )
        }
    }

    @Test
    fun exactMatchWins() {
        assertEquals("swiggy", MerchantDictionary.lookup("Swiggy")?.key)
        assertEquals("swiggy", MerchantDictionary.lookup("  sWIGGY ")?.key)
        assertEquals("jiomart", MerchantDictionary.lookup("JioMart")?.key)
        assertEquals("Food", MerchantDictionary.categoryFor("Swiggy"))
    }

    @Test
    fun wholeWordContainsMatch() {
        assertEquals("zomato", MerchantDictionary.lookup("UPI/Zomato/Order 42")?.key)
        assertEquals("air india", MerchantDictionary.lookup("Refund from Air India")?.key)
        assertEquals("Travel", MerchantDictionary.lookup("Refund from Air India")?.category)
    }

    @Test
    fun longestWholeWordMatchWins() {
        assertEquals("jio mart", MerchantDictionary.lookup("Jio Mart Store")?.key)
        assertEquals("Groceries", MerchantDictionary.lookup("Jio Mart Store")?.category)
        assertEquals("jio cinema", MerchantDictionary.lookup("Jio Cinema subscription")?.key)
        assertEquals("Subscriptions", MerchantDictionary.lookup("Jio Cinema subscription")?.category)
        assertEquals("amazon fresh", MerchantDictionary.lookup("Amazon Fresh order")?.key)
        assertEquals("amazon prime", MerchantDictionary.lookup("Amazon Prime Video")?.key)
        assertEquals("instamart", MerchantDictionary.lookup("Swiggy Instamart order")?.key)
    }

    @Test
    fun noMatchInsideWord() {
        assertNull("zepto inside zepton", MerchantDictionary.lookup("Zepton"))
        assertNull("metro inside metropolis", MerchantDictionary.lookup("Metropolis Hospital"))
        assertNull("ola inside olay", MerchantDictionary.lookup("Olay skincare"))
        assertNull(MerchantDictionary.lookup("Acme Widgets"))
        assertNull(MerchantDictionary.lookup(""))
        assertNull(MerchantDictionary.categoryFor("Acme Widgets"))
    }

    @Test
    fun merchantMonogramKeepsUnknownOutput() {
        val name = "Acme Widgets"
        val monogram = merchantMonogram(name)
        assertNull(monogram.category)
        assertEquals(IconMath.initials(name), monogram.initials)
        assertEquals(IconMath.avatarTone(name), monogram.tone)
    }

    @Test
    fun merchantMonogramUsesDictionaryCategory() {
        val swiggy = merchantMonogram("Swiggy")
        assertEquals("Food", swiggy.category)
        assertEquals("SW", swiggy.initials)
        assertEquals(categoryArgb("Food"), swiggy.tone.background)
        assertTrue(
            "avatar ink clears 4.5:1",
            IconMath.contrastRatio(swiggy.tone.ink, swiggy.tone.background) >= 4.5,
        )
        val hdfc = merchantMonogram("HDFC Bank")
        assertEquals("Other", hdfc.category)
        assertEquals("HD", hdfc.initials)
    }

    @Test
    fun paymentGlyphMapping() {
        val upi = PaymentMethodGlyphs.resolve("UPI")!!
        assertEquals("UPI", upi.label)
        assertEquals(PaymentGlyph.UPI, upi.glyph)
        assertEquals(CornerBadgeKind.UPI, upi.cornerBadge)
        assertEquals(PaymentGlyph.UPI, PaymentMethodGlyphs.resolve("upi_lite")!!.glyph)
        assertEquals("UPI_LITE", PaymentMethodGlyphs.resolve("UPI Lite")!!.method)
        val rupay = PaymentMethodGlyphs.resolve("rupay_cc")!!
        assertEquals("RuPay CC", rupay.label)
        assertEquals(PaymentGlyph.CARD, rupay.glyph)
        assertEquals(CornerBadgeKind.CARD, rupay.cornerBadge)
        assertEquals(PaymentGlyph.CASH, PaymentMethodGlyphs.resolve("CASH")!!.glyph)
        assertNull(PaymentMethodGlyphs.resolve("CASH")!!.cornerBadge)
        assertEquals(PaymentGlyph.TRANSFER, PaymentMethodGlyphs.resolve("NEFT")!!.glyph)
        assertEquals("Bank", PaymentMethodGlyphs.resolve("bank-transfer")!!.label)
        assertEquals("BANK_TRANSFER", PaymentMethodGlyphs.normalize("  bank-transfer "))
    }

    @Test
    fun paymentGlyphFallbacks() {
        assertNull(PaymentMethodGlyphs.resolve(null))
        assertNull(PaymentMethodGlyphs.resolve("   "))
        val unknown = PaymentMethodGlyphs.resolve("SOME_NEW_METHOD")!!
        assertEquals("SOME_NEW_METHOD", unknown.label)
        assertEquals(PaymentGlyph.OTHER, unknown.glyph)
        assertNull(unknown.cornerBadge)
        assertEquals("Wallet", PaymentMethodGlyphs.resolve("wallet")!!.label)
        assertEquals(PaymentGlyph.BANK, PaymentMethodGlyphs.resolve("netbanking")!!.glyph)
    }
}

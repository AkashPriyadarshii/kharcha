package io.kharcha.nativeapp.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QuickAddSpokenEntryTest {
    @Test
    fun numberWords() {
        assertEquals(50_000L, parseSpokenEntry("five hundred rupees").amountPaise)
        assertEquals(12_500L, parseSpokenEntry("one hundred and twenty five").amountPaise)
        assertEquals(25_000_000L, parseSpokenEntry("two lakh fifty thousand").amountPaise)
        assertEquals(250_000L, parseSpokenEntry("twenty five hundred").amountPaise)
        assertEquals(2_000L, parseSpokenEntry("twenty").amountPaise)
        assertNull(parseSpokenEntry("zero").amountPaise)
    }

    @Test
    fun digitsWithCommasAndDecimals() {
        assertEquals(120_000L, parseSpokenEntry("1,200").amountPaise)
        assertEquals(50_050L, parseSpokenEntry("500.50").amountPaise)
        assertEquals(50_000L, parseSpokenEntry("₹500").amountPaise)
        assertEquals(50_000L, parseSpokenEntry("500").amountPaise)
    }

    @Test
    fun merchantExtraction() {
        assertEquals("Swiggy", parseSpokenEntry("Swiggy 250").merchant)
        assertEquals("big bazaar", parseSpokenEntry("paid 500 to big bazaar").merchant)
        assertEquals("chai", parseSpokenEntry("chai 50 rupaye").merchant)
        assertNull(parseSpokenEntry("five hundred rupees").merchant)
    }

    @Test
    fun categoryMatch() {
        assertEquals("Food", parseSpokenEntry("500 food").category)
        assertEquals("Groceries", parseSpokenEntry("groceries 1,200").category)
        assertEquals("Transport", parseSpokenEntry("Paid 80 for transport").category)
        assertNull(parseSpokenEntry("500 coffee").category)
    }

    @Test
    fun emptyAndJunk() {
        assertEquals(SpokenEntry(), parseSpokenEntry(""))
        assertEquals(SpokenEntry(), parseSpokenEntry("   "))
        assertEquals(SpokenEntry(), parseSpokenEntry("!!!"))
        assertEquals(SpokenEntry(), parseSpokenEntry("hello world"))
        assertEquals(SpokenEntry(), parseSpokenEntry("1.2.3"))
        // Never throws on junk: every field simply stays null.
        for (junk in listOf("₹", "-", ".", ",,,", "five five five", "lakh lakh")) {
            parseSpokenEntry(junk)
        }
    }

    @Test
    fun mixedLanguageTokensFallThrough() {
        val entry = parseSpokenEntry("zomato 1,200 khana")
        assertEquals(120_000L, entry.amountPaise)
        assertEquals("zomato khana", entry.merchant)
        assertNull(entry.category)

        assertEquals("auto", parseSpokenEntry("auto 40 rupaye").merchant)
        // An unrecognised number word is ignored, not treated as an amount.
        assertEquals(SpokenEntry(), parseSpokenEntry("chalees rupaye"))
    }

    @Test
    fun amountHeuristicPrefersCurrencyThenLargest() {
        assertEquals(50_000L, parseSpokenEntry("2 coffees 500").amountPaise)
        assertEquals(50_000L, parseSpokenEntry("500 at 6 pm").amountPaise)
        assertEquals(60_000L, parseSpokenEntry("500 at 6 pm tip 600 rupees").amountPaise)
    }
}

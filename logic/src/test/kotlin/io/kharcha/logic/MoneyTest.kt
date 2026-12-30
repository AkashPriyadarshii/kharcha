package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MoneyTest {
    @Test fun parseExact() {
        assertEquals(30L, Money.parseRupeesToPaise("0.1")!! + Money.parseRupeesToPaise("0.2")!!)
        assertEquals(234L, Money.parseRupeesToPaise("2.34"))
        assertEquals(12500050L, Money.parseRupeesToPaise("1,25,000.50"))
        assertNull(Money.parseRupeesToPaise("-5"))
    }

    @Test fun parseRejectsMalformed() {
        assertNull(Money.parseRupeesToPaise("2.345")); assertNull(Money.parseRupeesToPaise("1.999"))
        assertNull(Money.parseRupeesToPaise("-+1")); assertNull(Money.parseRupeesToPaise("1.+5"))
        assertNull(Money.parseRupeesToPaise("1.2.3")); assertNull(Money.parseSignedRupeesToPaise("-+1"))
        assertNull(Money.parseSignedRupeesToPaise("1.+5")); assertNull(Money.parseSignedRupeesToPaise("1.2.3"))
        assertNull(Money.parseSignedRupeesToPaise("-2.345"))
    }

    @Test fun parseOverflow() {
        assertNull(Money.parseRupeesToPaise("9007199254740991"))
        assertEquals(9007199254740991L, Money.parseRupeesToPaise("90071992547409.91"))
        assertNull(Money.parseRupeesToPaise("90071992547410.00"))
    }

    @Test fun absOverflowIsOutOfDomain() {
        // PORTING_RULES §4 abs rule: abs(Long.MIN_VALUE) overflows and stays negative
        // (JS Math.abs has no such cliff), so a Long must be bounded before abs.
        val maxSafe = 9007199254740991L
        assertTrue(kotlin.math.abs(Long.MIN_VALUE) < 0)
        assertEquals(maxSafe, kotlin.math.abs(-maxSafe))
        // The ported boundary never yields a value outside the abs-safe range.
        for (input in listOf("90071992547409.91", "-90071992547409.91", "0", "-0.00")) {
            val paise = Money.parseSignedRupeesToPaise(input)
            assertTrue("$input -> $paise", paise != null && paise in -maxSafe..maxSafe)
        }
        assertNull(Money.parseSignedRupeesToPaise("90071992547410.00"))
    }

    @Test fun safeAbsPaiseAndFormattersHandleLongMinValue() {
        assertEquals(Long.MAX_VALUE, Money.safeAbsPaise(Long.MIN_VALUE))
        assertEquals(Long.MAX_VALUE, Money.safeAbsPaise(Long.MAX_VALUE))
        assertEquals(42L, Money.safeAbsPaise(-42L))
        assertEquals(42L, Money.safeAbsPaise(42L))
        assertEquals(0L, Money.safeAbsPaise(0L))
        assertEquals(
            "-₹92,23,37,20,36,85,47,758.07",
            Money.formatPaiseWithGrouping(Long.MIN_VALUE, NumberGrouping.IN),
        )
        assertEquals(
            "-₹92,233,720,368,547,758.07",
            Money.formatPaiseWithGrouping(Long.MIN_VALUE, NumberGrouping.INTL),
        )
        assertEquals(
            RupeeParts("-₹92,23,37,20,36,85,47,758", ".07"),
            Money.splitRupeeParts(Long.MIN_VALUE, NumberGrouping.IN),
        )
        assertEquals(
            RupeeParts("-₹92,233,720,368,547,758", ".07"),
            Money.splitRupeeParts(Long.MIN_VALUE, NumberGrouping.INTL),
        )
    }

    @Test fun parseSigned() {
        assertEquals(150000L, Money.parseSignedRupeesToPaise("1500"))
        assertEquals(150000L, Money.parseSignedRupeesToPaise("+1500"))
        assertEquals(25050L, Money.parseSignedRupeesToPaise("+250.50"))
        assertEquals(-90025L, Money.parseSignedRupeesToPaise("-900.25"))
        assertEquals(-125050L, Money.parseSignedRupeesToPaise("-1,250.50"))
        assertEquals(0L, Money.parseSignedRupeesToPaise("-0.00"))
        assertEquals(0L, Money.parseSignedRupeesToPaise("-0"))
        assertNull(Money.parseSignedRupeesToPaise("")); assertNull(Money.parseSignedRupeesToPaise("--5"))
        assertNull(Money.parseSignedRupeesToPaise("+-5"))
    }

    @Test fun categories() {
        assertTrue(Money.CATEGORIES.contains("Transport"))
        assertTrue(Money.CATEGORIES.contains("Bills")); assertTrue(Money.CATEGORIES.contains("Health"))
    }

    @Test fun formatPaise() {
        assertEquals("₹0", Money.formatPaise(0L))
        assertEquals("₹0", Money.formatPaise(0L, true))
        assertEquals("₹0", Money.formatPaise(Double.NaN))
        assertEquals("₹0", Money.formatPaise(Double.POSITIVE_INFINITY))
        assertEquals("+₹1,25,000.50", Money.formatPaise(12500050L, true))
        assertEquals("-₹500", Money.formatPaise(-50000L))
        assertEquals(RupeeParts("₹1,250", ".50"), Money.splitRupeeParts(125050L))
        assertEquals(RupeeParts("₹0", ".00"), Money.splitRupeeParts(Double.NaN))
    }

    @Test fun formatWhole() {
        assertEquals("₹2,187", Money.formatPaiseWhole(218650L))
        assertEquals("₹2,186", Money.formatPaiseWhole(218649L))
        assertEquals("₹1,25,001", Money.formatPaiseWhole(12500050L))
        assertEquals("-₹501", Money.formatPaiseWhole(-50051L))
        assertEquals("+₹500", Money.formatPaiseWhole(50000L, true))
        assertEquals("₹0", Money.formatPaiseWhole(0L, true))
        assertEquals("₹0", Money.formatPaiseWhole(Double.NaN))
        assertEquals("₹100,000", Money.formatPaiseWhole(10000000L, false, NumberGrouping.INTL))
    }

    @Test fun groupingFormats() {
        assertEquals("₹1,00,000", Money.formatPaiseWithGrouping(10000000L, NumberGrouping.IN))
        assertEquals("₹100,000", Money.formatPaiseWithGrouping(10000000L, NumberGrouping.INTL))
        assertEquals("₹1,25,000.50", Money.formatPaiseWithGrouping(12500050L, NumberGrouping.IN))
        assertEquals("₹125,000.50", Money.formatPaiseWithGrouping(12500050L, NumberGrouping.INTL))
        assertEquals("₹1,00,00,000", Money.formatPaiseWithGrouping(1000000000L, NumberGrouping.IN))
        assertEquals("₹10,000,000", Money.formatPaiseWithGrouping(1000000000L, NumberGrouping.INTL))
        assertEquals("₹500", Money.formatPaiseWithGrouping(50000L, NumberGrouping.IN))
        assertEquals("-₹500", Money.formatPaiseWithGrouping(-50000L, NumberGrouping.INTL))
        assertEquals("+₹125,000.50", Money.formatPaiseWithGrouping(12500050L, NumberGrouping.INTL, true))
        assertEquals("₹0", Money.formatPaiseWithGrouping(0L, NumberGrouping.IN, true))
        assertEquals("₹0", Money.formatPaiseWithGrouping(Double.NaN, NumberGrouping.INTL))
        assertEquals("₹0", Money.formatPaiseWithGrouping(Double.POSITIVE_INFINITY, NumberGrouping.IN))
    }

    @Test fun groupingGoldenFixture() {
        // PORTING_RULES §4: en-IN grouping is mandated - pin exact strings per
        // boundary, not just "contains a comma". Values are rupees; *100 -> paise.
        fun inr(rupees: Long): Long = rupees * 100L
        val cases = listOf(
            Triple(0L, "₹0", "₹0"),
            Triple(999L, "₹999", "₹999"),
            Triple(1_000L, "₹1,000", "₹1,000"),
            Triple(99_999L, "₹99,999", "₹99,999"),
            Triple(1_00_000L, "₹1,00,000", "₹100,000"),
            Triple(1_23_45_678L, "₹1,23,45,678", "₹12,345,678"),
        )
        for ((rupees, expectedIn, expectedIntl) in cases) {
            assertEquals("IN $rupees", expectedIn, Money.formatPaiseWithGrouping(inr(rupees), NumberGrouping.IN))
            assertEquals("INTL $rupees", expectedIntl, Money.formatPaiseWithGrouping(inr(rupees), NumberGrouping.INTL))
        }
        assertEquals("-₹1,00,000", Money.formatPaiseWithGrouping(inr(-1_00_000), NumberGrouping.IN))
        assertEquals("-₹100,000", Money.formatPaiseWithGrouping(inr(-1_00_000), NumberGrouping.INTL))
        assertEquals("-₹1,23,45,678", Money.formatPaiseWithGrouping(inr(-1_23_45_678), NumberGrouping.IN))
        assertEquals("-₹12,345,678", Money.formatPaiseWithGrouping(inr(-1_23_45_678), NumberGrouping.INTL))
        // Grouping and paise decimals together.
        assertEquals("₹1,23,45,678.95", Money.formatPaiseWithGrouping(inr(1_23_45_678) + 95, NumberGrouping.IN))
        assertEquals("₹12,345,678.95", Money.formatPaiseWithGrouping(inr(1_23_45_678) + 95, NumberGrouping.INTL))
    }

    @Test fun groupingConfig() {
        try {
            assertEquals(NumberGrouping.IN, Money.getNumberGroupingConfig())
            assertEquals("₹1,00,000", Money.formatPaise(10000000L))
            Money.setNumberGroupingConfig("intl")
            assertEquals(NumberGrouping.INTL, Money.getNumberGroupingConfig())
            assertEquals("₹100,000", Money.formatPaise(10000000L))
            assertEquals("+₹125,000.50", Money.formatPaise(12500050L, true))
            assertEquals(RupeeParts("₹100,000", ".00"), Money.splitRupeeParts(10000000L))
            assertEquals("₹1,00,000", Money.formatPaise(10000000L, false, NumberGrouping.IN))
            Money.setNumberGroupingConfig("bogus")
            assertEquals(NumberGrouping.IN, Money.getNumberGroupingConfig())
            assertEquals("₹1,00,000", Money.formatPaise(10000000L))
        } finally { Money.setNumberGroupingConfig("in") }
        assertEquals("₹1,00,000", Money.formatPaise(10000000L))
    }

    @Test fun groupingSubscribe() {
        val seen = mutableListOf<NumberGrouping>()
        try {
            val unsub = Money.subscribeNumberGroupingConfig { seen.add(it) }
            Money.setNumberGroupingConfig("in"); assertEquals(emptyList<NumberGrouping>(), seen)
            Money.setNumberGroupingConfig("intl"); assertEquals(listOf(NumberGrouping.INTL), seen)
            Money.setNumberGroupingConfig("intl"); assertEquals(listOf(NumberGrouping.INTL), seen)
            unsub(); Money.setNumberGroupingConfig("in"); assertEquals(listOf(NumberGrouping.INTL), seen)
            assertEquals("₹100,000", Money.formatPaise(10000000L, false, NumberGrouping.INTL))
        } finally { Money.setNumberGroupingConfig("in") }
    }

    @Test fun splitBillLocal() {
        // JS test defines splitBill locally in money.test.mjs; ported verbatim logic here as oracle sanity
        fun splitBill(total: Long, count: Int): List<Long> {
            if (count <= 0 || count > 10000) return emptyList()
            val base = Math.floorDiv(total, count.toLong()); val rem = (total % count).toInt()
            return List(count) { i -> base + if (i < rem) 1 else 0 }
        }
        val parts = splitBill(10000, 3)
        assertEquals(listOf(3334L, 3333L, 3333L), parts); assertEquals(10000L, parts.sum())
        assertSame(Money.CATEGORIES, Money.CATEGORIES)
    }
}

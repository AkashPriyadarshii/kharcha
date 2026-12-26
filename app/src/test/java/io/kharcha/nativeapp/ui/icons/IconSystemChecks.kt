package io.kharcha.nativeapp.ui.icons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * JUnit 4 checks for the icon/monogram/contrast math.
 *
 * Converted from the earlier plain-Kotlin `main` suite once `:app` gained a
 * JUnit dependency; every assertion is preserved 1:1, grouped into one @Test
 * per section.
 */
class IconSystemChecks {
    private val names = listOf("Swiggy", "Uber", "Salary", "Amazon", "Airtel", "Zero-value reversal")

    private fun unsigned(value: Int): Long = value.toLong() and 0xFFFF_FFFFL

    @Test
    fun stableHashAndHue() {
        assertEquals("FNV-1a of empty string", 2166136261L, unsigned(IconMath.stableHash("")))
        assertEquals("FNV-1a of foobar", 0xBF9CF968L, unsigned(IconMath.stableHash("foobar")))
        assertEquals("hue is case/whitespace stable", IconMath.hueFor("swiggy"), IconMath.hueFor("  SWIGGY  "))
        for (name in names) {
            val hue = IconMath.hueFor(name)
            assertTrue("hue of $name in range", hue >= 0f && hue < 360f)
        }
        assertTrue("different names spread across hues", names.map { IconMath.hueFor(it) }.toSet().size > 1)
    }

    @Test
    fun initials() {
        assertEquals("single word takes two chars", "SW", IconMath.initials("Swiggy"))
        assertEquals("two words take word initials", "SA", IconMath.initials("Salary — Acme"))
        assertEquals("long unbroken name takes two chars", "AM", IconMath.initials("AMAZONMARKETPLACEPRIVATELIMITEDPURCHASE"))
        assertEquals("one-letter name", "A", IconMath.initials("A"))
        assertEquals("blank name falls back", "?", IconMath.initials(""))
        assertEquals("whitespace name falls back", "?", IconMath.initials("   "))
        assertEquals("leading digit is kept", "1M", IconMath.initials("1mg"))
        assertEquals("extra whitespace collapses", "SK", IconMath.initials("  swiggy   kitchen "))
    }

    @Test
    fun wcagContrast() {
        assertTrue(
            "black on white is 21:1",
            abs(IconMath.contrastRatio(0xFF000000.toInt(), 0xFFFFFFFF.toInt()) - 21.0) < 0.01,
        )
        val lightWash = IconMath.wash(0xFFFBBF24.toInt(), 0xFFFFFFFF.toInt())
        val lightInk = IconMath.ensureGraphicContrast(0xFFFBBF24.toInt(), lightWash)
        assertTrue("graphic ink clears 3:1 on light wash", IconMath.contrastRatio(lightInk, lightWash) >= 3.0)
        val darkWash = IconMath.wash(0xFF22C58B.toInt(), 0xFF111115.toInt())
        val darkInk = IconMath.ensureGraphicContrast(0xFF22C58B.toInt(), darkWash)
        assertTrue("graphic ink clears 3:1 on dark wash", IconMath.contrastRatio(darkInk, darkWash) >= 3.0)
        val amber = 0xFFFBBF24.toInt()
        assertTrue("readable ink clears 4.5:1", IconMath.contrastRatio(IconMath.readableInk(amber), amber) >= 4.5)
        assertEquals(
            "14% wash composites over white",
            IconMath.argb(255, 255, 219, 219),
            IconMath.wash(0xFFFF0000.toInt(), 0xFFFFFFFF.toInt()),
        )
    }

    @Test
    fun hexParsing() {
        assertEquals("parses six-digit hex", 0xFF22C58B.toInt(), IconMath.parseHex("#22C58B"))
        assertEquals("parses six-digit hex without hash", 0xFF22C58B.toInt(), IconMath.parseHex("22C58B"))
        assertEquals("parses eight-digit hex", 0x8022C58B.toInt(), IconMath.parseHex("#8022C58B"))
        assertEquals("rejects junk hex", null, IconMath.parseHex("nope"))
    }

    @Test
    fun avatarTone() {
        assertEquals("avatar tone is deterministic", IconMath.avatarTone("Swiggy"), IconMath.avatarTone("Swiggy"))
        assertEquals("blank avatar is neutral", 0xFF3F3F46.toInt(), IconMath.avatarBackground(""))
        for (name in names + "") {
            val tone = IconMath.avatarTone(name)
            assertTrue(
                "avatar ink clears 4.5:1 for '$name'",
                IconMath.contrastRatio(tone.ink, tone.background) >= 4.5,
            )
        }
        assertEquals("pure red from HSL", 0xFFFF0000.toInt(), IconMath.hslToArgb(0f, 1f, 0.5f))
    }

    @Test
    fun accountInitialFallback() {
        assertEquals("account initial from label", "H", accountInitial("HDFC Card"))
        assertEquals("account initial keeps digit", "1", accountInitial(" 1234"))
        assertEquals("blank account initial falls back", "?", accountInitial("   "))
    }
}

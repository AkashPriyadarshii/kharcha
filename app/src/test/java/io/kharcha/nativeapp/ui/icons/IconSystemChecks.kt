package io.kharcha.nativeapp.ui.icons

import kotlin.math.abs

/**
 * Pure-Kotlin check suite for the icon/monogram/contrast math.
 *
 * The app module has no JUnit dependency and this change is scoped away from
 * build files, so these are plain JVM checks with a `main` entry point rather
 * than JUnit 4 annotations. They are written one assertion per function so
 * converting them to @Test methods later is mechanical.
 *
 * Run:
 *   ./gradlew :app:compileDebugUnitTestKotlin
 *   java -cp <app main classes>:<app test classes>:<kotlin-stdlib> \
 *     io.kharcha.nativeapp.ui.icons.IconSystemChecksKt
 */

private var passed = 0

private fun expect(name: String, condition: Boolean) {
    check(condition) { "FAILED: $name" }
    passed++
}

private fun expectEquals(name: String, expected: Any?, actual: Any?) {
    check(expected == actual) { "FAILED: $name (expected $expected, got $actual)" }
    passed++
}

private fun unsigned(value: Int): Long = value.toLong() and 0xFFFF_FFFFL

fun main() {
    // --- stable hash / hue ---------------------------------------------------
    expectEquals("FNV-1a of empty string", 2166136261L, unsigned(IconMath.stableHash("")))
    expectEquals("FNV-1a of foobar", 0xBF9CF968L, unsigned(IconMath.stableHash("foobar")))
    expectEquals(
        "hue is case/whitespace stable",
        IconMath.hueFor("swiggy"),
        IconMath.hueFor("  SWIGGY  "),
    )
    val names = listOf("Swiggy", "Uber", "Salary", "Amazon", "Airtel", "Zero-value reversal")
    for (name in names) {
        val hue = IconMath.hueFor(name)
        expect("hue of $name in range", hue >= 0f && hue < 360f)
    }
    expect("different names spread across hues", names.map { IconMath.hueFor(it) }.toSet().size > 1)

    // --- initials -----------------------------------------------------------
    expectEquals("single word takes two chars", "SW", IconMath.initials("Swiggy"))
    expectEquals("two words take word initials", "SA", IconMath.initials("Salary — Acme"))
    expectEquals("long unbroken name takes two chars", "AM", IconMath.initials("AMAZONMARKETPLACEPRIVATELIMITEDPURCHASE"))
    expectEquals("one-letter name", "A", IconMath.initials("A"))
    expectEquals("blank name falls back", "?", IconMath.initials(""))
    expectEquals("whitespace name falls back", "?", IconMath.initials("   "))
    expectEquals("leading digit is kept", "1M", IconMath.initials("1mg"))
    expectEquals("extra whitespace collapses", "SK", IconMath.initials("  swiggy   kitchen "))

    // --- WCAG contrast ------------------------------------------------------
    expect(
        "black on white is 21:1",
        abs(IconMath.contrastRatio(0xFF000000.toInt(), 0xFFFFFFFF.toInt()) - 21.0) < 0.01,
    )
    val lightWash = IconMath.wash(0xFFFBBF24.toInt(), 0xFFFFFFFF.toInt())
    val lightInk = IconMath.ensureGraphicContrast(0xFFFBBF24.toInt(), lightWash)
    expect("graphic ink clears 3:1 on light wash", IconMath.contrastRatio(lightInk, lightWash) >= 3.0)
    val darkWash = IconMath.wash(0xFF22C58B.toInt(), 0xFF111115.toInt())
    val darkInk = IconMath.ensureGraphicContrast(0xFF22C58B.toInt(), darkWash)
    expect("graphic ink clears 3:1 on dark wash", IconMath.contrastRatio(darkInk, darkWash) >= 3.0)
    val amber = 0xFFFBBF24.toInt()
    expect("readable ink clears 4.5:1", IconMath.contrastRatio(IconMath.readableInk(amber), amber) >= 4.5)
    expectEquals(
        "14% wash composites over white",
        IconMath.argb(255, 255, 219, 219),
        IconMath.wash(0xFFFF0000.toInt(), 0xFFFFFFFF.toInt()),
    )

    // --- hex parsing --------------------------------------------------------
    expectEquals("parses six-digit hex", 0xFF22C58B.toInt(), IconMath.parseHex("#22C58B"))
    expectEquals("parses six-digit hex without hash", 0xFF22C58B.toInt(), IconMath.parseHex("22C58B"))
    expectEquals("parses eight-digit hex", 0x8022C58B.toInt(), IconMath.parseHex("#8022C58B"))
    expectEquals("rejects junk hex", null, IconMath.parseHex("nope"))

    // --- avatar tone --------------------------------------------------------
    expectEquals("avatar tone is deterministic", IconMath.avatarTone("Swiggy"), IconMath.avatarTone("Swiggy"))
    expectEquals("blank avatar is neutral", 0xFF3F3F46.toInt(), IconMath.avatarBackground(""))
    for (name in names + "") {
        val tone = IconMath.avatarTone(name)
        expect(
            "avatar ink clears 4.5:1 for '${name}'",
            IconMath.contrastRatio(tone.ink, tone.background) >= 4.5,
        )
    }
    expectEquals("pure red from HSL", 0xFFFF0000.toInt(), IconMath.hslToArgb(0f, 1f, 0.5f))

    // --- account initial fallback ------------------------------------------
    expectEquals("account initial from label", "H", accountInitial("HDFC Card"))
    expectEquals("account initial keeps digit", "1", accountInitial(" 1234"))
    expectEquals("blank account initial falls back", "?", accountInitial("   "))

    println("IconSystemChecks: $passed checks passed")
}

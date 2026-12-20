package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MerchantAliasTest {
    /** Stands in for JSON.parse(JSON.stringify(map)) using the module's JSON codec. */
    private fun jsonRoundTrip(map: Map<String, String>): Map<String, String> {
        val parsed = RuleJson.parse(RuleJson.stringify(map)) as Map<*, *>
        val out = LinkedHashMap<String, String>()
        for ((key, value) in parsed) out[key as String] = value as String
        return out
    }

    @Test fun learnResolveRoundTrip() {
        val m = MerchantAlias.learnAlias(emptyMap(), "AMZN MKTPL*IN MK", "Amazon Marketplace")
        assertEquals("Amazon Marketplace", MerchantAlias.resolveAlias(m, "AMZN MKTPL*IN MK"))
        assertEquals("Amazon Marketplace", MerchantAlias.resolveAlias(m, "amzn mktpl in mk"))
        assertNull(MerchantAlias.resolveAlias(m, "Zomato"))
    }

    @Test fun normalizationEquivalence() {
        assertEquals("swiggy ltd", MerchantAlias.normalizeMerchantKey("  SwIgGy   Ltd. "))
        assertEquals("swiggy ltd", MerchantAlias.normalizeMerchantKey("swiggy-ltd"))
        assertEquals("swiggy ltd", MerchantAlias.normalizeMerchantKey("SWIGGY/LTD!!"))
        assertEquals("mcdonalds", MerchantAlias.normalizeMerchantKey("McDonald's"))
        assertEquals("mcdonalds", MerchantAlias.normalizeMerchantKey("McDonalds"))
        assertEquals("upi payment", MerchantAlias.normalizeMerchantKey("UPI  Payment"))

        val m = MerchantAlias.learnAlias(emptyMap(), "SWIGGY/LTD!!", "Swiggy")
        assertEquals("Swiggy", MerchantAlias.resolveAlias(m, " swiggy ltd "))
        assertEquals("Swiggy", MerchantAlias.resolveAlias(m, "swiggy-ltd"))
    }

    @Test fun blankAndPunctuationOnlyKeys() {
        assertEquals("", MerchantAlias.normalizeMerchantKey(""))
        assertEquals("", MerchantAlias.normalizeMerchantKey("   "))
        assertEquals("", MerchantAlias.normalizeMerchantKey("!!!"))
        assertNull(MerchantAlias.resolveAlias(mapOf("a" to "A"), ""))
        assertNull(MerchantAlias.resolveAlias(mapOf("a" to "A"), "  "))
        assertNull(MerchantAlias.resolveAlias(mapOf("a" to "A"), "!!!"))
    }

    @Test fun blankRawCleanAndSelfAliasIgnored() {
        assertEquals(emptyMap<String, String>(), MerchantAlias.learnAlias(emptyMap(), "", "Clean"))
        assertEquals(emptyMap<String, String>(), MerchantAlias.learnAlias(emptyMap(), "   ", "Clean"))
        assertEquals(emptyMap<String, String>(), MerchantAlias.learnAlias(emptyMap(), "Raw Merchant", ""))
        assertEquals(emptyMap<String, String>(), MerchantAlias.learnAlias(emptyMap(), "Raw Merchant", "   "))
        assertEquals(emptyMap<String, String>(), MerchantAlias.learnAlias(emptyMap(), "Zomato", " zomato "))
        assertEquals(emptyMap<String, String>(), MerchantAlias.learnAlias(emptyMap(), "Zomato Ltd.", "zomato ltd"))
        assertEquals(emptyMap<String, String>(), MerchantAlias.learnAlias(emptyMap(), "Zomato!", "zomato"))
    }

    @Test fun cleanNameTrimmedAndCollapsed() {
        val m = MerchantAlias.learnAlias(emptyMap(), "raw merchant", "  Clean   Name ")
        assertEquals("Clean Name", MerchantAlias.resolveAlias(m, "RAW  MERCHANT"))
    }

    @Test fun relearningOverwritesWithoutDuplicating() {
        var m = MerchantAlias.learnAlias(emptyMap(), "Raw Merchant", "First")
        m = MerchantAlias.learnAlias(m, "raw-merchant", "Second")
        assertEquals(mapOf("raw merchant" to "Second"), m)
    }

    @Test fun immutabilityFrozenInputNeverMutated() {
        // Object.freeze has no Kotlin equivalent; mapOf is read-only and the
        // original contents are re-asserted after every call.
        val frozen = mapOf("raw a" to "A")
        val learned = MerchantAlias.learnAlias(frozen, "Raw B", "B")
        assertNotSame(frozen, learned)
        assertEquals(mapOf("raw a" to "A"), frozen)
        assertEquals(mapOf("raw a" to "A", "raw b" to "B"), learned)

        val overwritten = MerchantAlias.learnAlias(frozen, "raw a", "A2")
        assertNotSame(frozen, overwritten)
        assertEquals(mapOf("raw a" to "A"), frozen)
        assertEquals("A2", MerchantAlias.resolveAlias(overwritten, "raw a"))

        val pruned = MerchantAlias.pruneAliases(frozen, emptyList())
        assertNotSame(frozen, pruned)
        assertEquals(mapOf("raw a" to "A"), frozen)
        assertEquals(emptyMap<String, String>(), pruned)
    }

    @Test fun capRuleNewKeyEvictsSmallest() {
        val big = LinkedHashMap<String, String>()
        for (i in 0 until 500) big["merchant $i"] = "Clean $i"

        val out = MerchantAlias.learnAlias(big, "merchant 500", "Clean 500")
        assertEquals(500, out.size)
        assertNull(MerchantAlias.resolveAlias(out, "merchant 0"))
        assertEquals("Clean 1", MerchantAlias.resolveAlias(out, "merchant 1"))
        assertEquals("Clean 500", MerchantAlias.resolveAlias(out, "merchant 500"))
        assertEquals(500, big.size)

        val out2 = MerchantAlias.learnAlias(out, "merchant 501", "Clean 501")
        assertEquals(500, out2.size)
        assertNull(MerchantAlias.resolveAlias(out2, "merchant 1"))
        assertEquals("Clean 501", MerchantAlias.resolveAlias(out2, "merchant 501"))
    }

    @Test fun capRuleUpdateExistingEvictsNothing() {
        val big = LinkedHashMap<String, String>()
        for (i in 0 until 500) big["merchant $i"] = "Clean $i"

        val updated = MerchantAlias.learnAlias(big, "merchant 0", "Clean Zero")
        assertEquals(500, updated.size)
        assertEquals("Clean Zero", MerchantAlias.resolveAlias(updated, "merchant 0"))
        assertEquals("Clean 1", MerchantAlias.resolveAlias(updated, "merchant 1"))

        val next = MerchantAlias.learnAlias(updated, "merchant 500", "Clean 500")
        assertNull(MerchantAlias.resolveAlias(next, "merchant 0"))
        assertEquals("Clean 500", MerchantAlias.resolveAlias(next, "merchant 500"))
    }

    @Test fun pruneDropsCleanNamesOutsideValidSetCaseSensitively() {
        val m = mapOf("a" to "Alpha", "b" to "Beta", "c" to "Gamma")
        assertEquals(mapOf("a" to "Alpha", "c" to "Gamma"), MerchantAlias.pruneAliases(m, listOf("Alpha", "Gamma")))
        assertEquals(emptyMap<String, String>(), MerchantAlias.pruneAliases(m, listOf("alpha")))
        assertEquals(emptyMap<String, String>(), MerchantAlias.pruneAliases(m, emptyList()))
        assertEquals(mapOf("a" to "Alpha", "b" to "Beta", "c" to "Gamma"), m)
    }

    @Test fun pruneWithoutValidSetReturnsUnchangedCopy() {
        val m = mapOf("a" to "Alpha", "b" to "Beta")
        val out = MerchantAlias.pruneAliases(m)
        assertEquals(m, out)
        assertNotSame(m, out)
    }

    @Test fun jsonRoundTripPreservesAliases() {
        var m = MerchantAlias.learnAlias(emptyMap(), "AMZN MKTPL*IN", "Amazon")
        m = MerchantAlias.learnAlias(m, "zomato ltd", "Zomato")
        val parsed = jsonRoundTrip(m)
        assertEquals(m, parsed)
        assertEquals("Amazon", MerchantAlias.resolveAlias(parsed, "amzn mktpl in"))
        assertEquals("Zomato", MerchantAlias.resolveAlias(parsed, "ZOMATO LTD."))
    }

    @Test fun sanitizeNonObjectNullAndArrayInputs() {
        assertEquals(emptyMap<String, String>(), MerchantAlias.sanitizeAliasMap(null))
        // JS also passes undefined here; it has no separate Kotlin value, so
        // the null assertion above covers both.
        assertEquals(emptyMap<String, String>(), MerchantAlias.sanitizeAliasMap(123))
        assertEquals(emptyMap<String, String>(), MerchantAlias.sanitizeAliasMap("aliases"))
        assertEquals(emptyMap<String, String>(), MerchantAlias.sanitizeAliasMap(true))
        assertEquals(emptyMap<String, String>(), MerchantAlias.sanitizeAliasMap(emptyList<Any?>()))
        assertEquals(emptyMap<String, String>(), MerchantAlias.sanitizeAliasMap(listOf("a")))
    }

    @Test fun sanitizeDropsGarbageBlankSelfAliasAndNonNormalizedKeys() {
        val crafted = RuleJson.parse(
            """{"__proto__":"Polluted","a":123,"b":null,"c":"   ","d":"Alpha","e":{},"f":[],"constructor":"Ctor Clean","Bad Key":"Nope","UPPER":"Nope","double  space":"Nope","trailing ":"Nope","zomato":"zomato","hello world":"  Hello World "}""",
        )
        val out = MerchantAlias.sanitizeAliasMap(crafted)
        assertFalse(out.containsKey("__proto__"))
        // The JS check {}.polluted === undefined and the Object.prototype
        // check have no Kotlin counterpart: maps have no prototype chain.
        assertFalse(out.containsKey("a"))
        assertFalse(out.containsKey("b"))
        assertFalse(out.containsKey("c"))
        assertFalse(out.containsKey("e"))
        assertFalse(out.containsKey("f"))
        assertFalse(out.containsKey("Bad Key"))
        assertFalse(out.containsKey("UPPER"))
        assertFalse(out.containsKey("double  space"))
        assertFalse(out.containsKey("trailing "))
        assertFalse(out.containsKey("zomato"))
        assertFalse(out.containsKey("hello world"))
        assertEquals("Alpha", out["d"])
        assertTrue(out.containsKey("constructor"))
        assertEquals("Ctor Clean", out["constructor"])
    }

    @Test fun pruneAliasesNeverThrowsOnPersistedGarbageValues() {
        val garbage = linkedMapOf<String, Any?>(
            "a" to 123, "b" to null, "c" to emptyMap<String, Any?>(), "d" to emptyList<Any?>(),
            "e" to "Alpha", "f" to "   ", "g" to "zomato", "zomato" to "zomato",
        )
        assertEquals(mapOf("e" to "Alpha"), MerchantAlias.pruneAliases(garbage, listOf("Alpha")))
        assertEquals(mapOf("e" to "Alpha", "g" to "zomato"), MerchantAlias.pruneAliases(garbage))
        assertEquals(emptyMap<String, String>(), MerchantAlias.pruneAliases(null, listOf("Alpha")))
        assertEquals(emptyMap<String, String>(), MerchantAlias.pruneAliases(null))
    }

    @Test fun capEvictionIsLexicographicNotNumericKeyOrder() {
        val big = linkedMapOf("2" to "Clean 2", "10" to "Clean 10")
        for (i in 0 until 498) big["merchant $i"] = "Clean $i"
        assertEquals(500, big.size)

        // Lexicographically "10" < "2" < "merchant ..."; numeric key order
        // would instead evict "2" first.
        val out = MerchantAlias.learnAlias(big, "new merchant", "Clean New")
        assertEquals(500, out.size)
        assertNull(MerchantAlias.resolveAlias(out, "10"))
        assertEquals("Clean 2", MerchantAlias.resolveAlias(out, "2"))
        assertEquals("Clean New", MerchantAlias.resolveAlias(out, "new merchant"))

        // Same after a JSON round-trip (key order must not matter).
        val parsed = jsonRoundTrip(big)
        val out2 = MerchantAlias.learnAlias(parsed, "new merchant", "Clean New")
        assertNull(MerchantAlias.resolveAlias(out2, "10"))
        assertEquals("Clean 2", MerchantAlias.resolveAlias(out2, "2"))

        // Next eviction takes "2" (now the lexicographically smallest).
        val out3 = MerchantAlias.learnAlias(out, "another merchant", "Clean Another")
        assertNull(MerchantAlias.resolveAlias(out3, "2"))
        assertEquals("Clean Another", MerchantAlias.resolveAlias(out3, "another merchant"))
    }
}

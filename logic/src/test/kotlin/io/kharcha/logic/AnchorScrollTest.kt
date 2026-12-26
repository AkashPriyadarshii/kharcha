package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Port of `src/utils/anchorScroll.test.mjs` (4 tests, 1:1). */
class AnchorScrollTest {

    @Test
    fun knownDirectAnchorResolvesToItsRegisteredOffset() {
        val offsets = mapOf("identity" to 120.0, "data" to 2400.0)
        assertEquals(2400.0, resolveAnchorOffset(offsets, "data"))
        assertEquals(120.0, resolveAnchorOffset(offsets, "identity"))
    }

    @Test
    fun unknownOrUnregisteredAnchorNoOps() {
        assertNull(resolveAnchorOffset(emptyMap(), "data"))
        assertNull(resolveAnchorOffset(mapOf("identity" to 10.0), "nope"))
    }

    @Test
    fun nestedAppearanceResolvesOnlyOnceCardBaseAndRelativeOffsetBothLand() {
        val offsets = mutableMapOf<String, Double>()
        assertNull(resolveAnchorOffset(offsets, "appearance"))
        offsets["appearance-relative"] = 180.0
        assertNull(resolveAnchorOffset(offsets, "appearance")) // pending: base missing
        offsets["preferences-card"] = 900.0
        assertEquals(1080.0, resolveAnchorOffset(offsets, "appearance"))
    }

    @Test
    fun invalidSectionIdDegradesToNull() {
        val offsets = mapOf("data" to 50.0)
        assertNull(resolveAnchorOffset(offsets, ""))
        assertNull(resolveAnchorOffset(offsets, "   "))
        assertNull(resolveAnchorOffset(offsets, null))
        assertNull(resolveAnchorOffset(offsets, listOf("data")))
    }
}

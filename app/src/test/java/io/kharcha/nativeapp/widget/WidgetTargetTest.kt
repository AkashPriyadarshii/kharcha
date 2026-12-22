package io.kharcha.nativeapp.widget

import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetTargetTest {

    @Test
    fun fromExtraResolvesOnlyKnownValues() {
        assertEquals(WidgetTarget.SUMMARY, WidgetTarget.fromExtra("insights"))
        assertEquals(WidgetTarget.RECENT, WidgetTarget.fromExtra("ledger"))
        assertEquals(WidgetTarget.QUICK_ADD, WidgetTarget.fromExtra("quick-add"))
        assertNull(WidgetTarget.fromExtra(null))
        assertNull(WidgetTarget.fromExtra(""))
        assertNull(WidgetTarget.fromExtra("insights "))
        assertNull(WidgetTarget.fromExtra("bogus"))
    }

    @Test
    fun requestCodesAreDistinctAndPositive() {
        val codes = WidgetTarget.values().map { it.requestCode }
        assertEquals(codes.size, codes.toSet().size)
        assertTrue(codes.all { it > 0 })
    }

    @Test
    fun changeDebounceStaysUnderTheWorkManagerFloor() {
        assertTrue(WidgetScheduling.CHANGE_DEBOUNCE_MS > 0)
        assertTrue(WidgetScheduling.CHANGE_DEBOUNCE_MS < TimeUnit.MINUTES.toMillis(15))
    }
}

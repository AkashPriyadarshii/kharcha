package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Test

/** Port of `src/utils/groupedList.test.mjs` (4 tests, 1:1). */
class GroupedListTest {

    @Test
    fun singleItemHasOuterRadiusOnAllFourCorners() {
        assertEquals(
            GroupedItemRadii(
                borderTopLeftRadius = 22,
                borderTopRightRadius = 22,
                borderBottomLeftRadius = 22,
                borderBottomRightRadius = 22,
            ),
            getGroupedItemRadii(0, 1),
        )
    }

    @Test
    fun multiItemGroupGivesOuterTopOnFirstInnerOnMiddleOuterBottomOnLast() {
        assertEquals(
            GroupedItemRadii(
                borderTopLeftRadius = 22,
                borderTopRightRadius = 22,
                borderBottomLeftRadius = 8,
                borderBottomRightRadius = 8,
            ),
            getGroupedItemRadii(0, 3),
        )

        assertEquals(
            GroupedItemRadii(
                borderTopLeftRadius = 8,
                borderTopRightRadius = 8,
                borderBottomLeftRadius = 8,
                borderBottomRightRadius = 8,
            ),
            getGroupedItemRadii(1, 3),
        )

        assertEquals(
            GroupedItemRadii(
                borderTopLeftRadius = 8,
                borderTopRightRadius = 8,
                borderBottomLeftRadius = 22,
                borderBottomRightRadius = 22,
            ),
            getGroupedItemRadii(2, 3),
        )
    }

    @Test
    fun supportsCustomOuterAndInnerRadii() {
        assertEquals(
            GroupedItemRadii(
                borderTopLeftRadius = 16,
                borderTopRightRadius = 16,
                borderBottomLeftRadius = 4,
                borderBottomRightRadius = 4,
            ),
            getGroupedItemRadii(0, 2, 16, 4),
        )
    }

    @Test
    fun handlesInvalidCountAtOrBelowZeroSafelyAsSingleItem() {
        assertEquals(
            GroupedItemRadii(
                borderTopLeftRadius = 22,
                borderTopRightRadius = 22,
                borderBottomLeftRadius = 22,
                borderBottomRightRadius = 22,
            ),
            getGroupedItemRadii(0, 0),
        )
    }
}

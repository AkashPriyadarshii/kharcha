package io.kharcha.logic

data class GroupedItemRadii(
    val borderTopLeftRadius: Int,
    val borderTopRightRadius: Int,
    val borderBottomLeftRadius: Int,
    val borderBottomRightRadius: Int,
)

const val GROUPED_OUTER_RADIUS: Int = 22
const val GROUPED_INNER_RADIUS: Int = 8
const val GROUPED_GUTTER: Int = 2

/**
 * Computes Material 3 Expressive shape-based grouping corner radii for an
 * item at [index] in a group of [count] items.
 *
 * Port of `src/utils/groupedList.ts`. Index, count and radii are [Int]
 * (RN border radii are whole dp values); a fractional JS number collapses
 * to its integer part at the call boundary.
 */
fun getGroupedItemRadii(
    index: Int,
    count: Int,
    outerRadius: Int = GROUPED_OUTER_RADIUS,
    innerRadius: Int = GROUPED_INNER_RADIUS,
): GroupedItemRadii {
    if (count <= 1) {
        return GroupedItemRadii(
            borderTopLeftRadius = outerRadius,
            borderTopRightRadius = outerRadius,
            borderBottomLeftRadius = outerRadius,
            borderBottomRightRadius = outerRadius,
        )
    }

    val isFirst = index <= 0
    val isLast = index >= count - 1
    val top = if (isFirst) outerRadius else innerRadius
    val bottom = if (isLast) outerRadius else innerRadius

    return GroupedItemRadii(
        borderTopLeftRadius = top,
        borderTopRightRadius = top,
        borderBottomLeftRadius = bottom,
        borderBottomRightRadius = bottom,
    )
}

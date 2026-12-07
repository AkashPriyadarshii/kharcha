export interface GroupedItemRadii {
  borderTopLeftRadius: number;
  borderTopRightRadius: number;
  borderBottomLeftRadius: number;
  borderBottomRightRadius: number;
}

export const GROUPED_OUTER_RADIUS = 22;
export const GROUPED_INNER_RADIUS = 8;
export const GROUPED_GUTTER = 2;

/**
 * Computes Material 3 Expressive / PennyWise shape-based grouping corner radii
 * for an item at `index` in a group of `count` items.
 */
export function getGroupedItemRadii(
  index: number,
  count: number,
  outerRadius: number = GROUPED_OUTER_RADIUS,
  innerRadius: number = GROUPED_INNER_RADIUS
): GroupedItemRadii {
  if (count <= 1) {
    return {
      borderTopLeftRadius: outerRadius,
      borderTopRightRadius: outerRadius,
      borderBottomLeftRadius: outerRadius,
      borderBottomRightRadius: outerRadius,
    };
  }

  const isFirst = index <= 0;
  const isLast = index >= count - 1;
  const top = isFirst ? outerRadius : innerRadius;
  const bottom = isLast ? outerRadius : innerRadius;

  return {
    borderTopLeftRadius: top,
    borderTopRightRadius: top,
    borderBottomLeftRadius: bottom,
    borderBottomRightRadius: bottom,
  };
}

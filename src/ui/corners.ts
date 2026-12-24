/** Shared in dp with the native assistant. Pick by surface, not by screen.
 * For concentric layers, inset the outer radius by the actual padding. */
export const corners = {
  icon: 8,
  inset: 8,
  field: 12,
  card: 16,
  dialog: 20,
  sheet: 24,
  // Only fixed-size circles, tracks and short, single-line badges.
  // A multi-line surface would round up to half its entire height.
  pill: 999,
} as const

export function innerCorner(outer: number, inset: number) {
  return Math.max(0, outer - inset)
}

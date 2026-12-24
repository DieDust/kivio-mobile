export type PaneSide = 'drawer' | 'right'
export const direction = (side: PaneSide) => (side === 'drawer' ? 1 : -1)
export const paneWidth = (width: number) => Math.min(Math.round(width * 0.83), 368)

export function shouldPan(dx: number, dy: number) {
  return Math.abs(dx) > 7 && Math.abs(dx) > Math.abs(dy) * 1.65
}

export function fraction(position: number, dx: number, side: PaneSide, width: number) {
  const sign = direction(side)
  return sign * Math.max(0, Math.min(1, (position + dx / Math.max(width, 1)) * sign))
}

// vx is in layout points per millisecond. Short, deliberate flings and slow
// drags have different end conditions, including after a reversal.
export function shouldReveal(value: number, vx: number, side: PaneSide) {
  return Math.abs(vx) >= 0.46 ? vx * direction(side) > 0 : value * direction(side) >= 0.5
}

export function canStartPane(
  x: number,
  y: number,
  dx: number,
  width: number,
  height: number,
  bottom: number,
) {
  // Keep even the outer tab hit areas available for sliding along the original dock.
  if (y >= height - bottom - 86) return false
  return dx > 0 ? x < 54 || y < height - bottom - 192 : x > width - 54
}

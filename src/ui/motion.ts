// RN reports layout and touch positions in logical pixels, velocity in points/ms.
export const tapSlop = 12
export function moved(dx: number, dy: number) {
  return dx * dx + dy * dy > tapSlop * tapSlop
}

export type Axis = 'x' | 'y' | 'undecided' | 'diagonal'
export function direction(dx: number, dy: number): Axis {
  if (!moved(dx, dy)) return 'undecided'
  const x = Math.abs(dx),
    y = Math.abs(dy)
  return x > 1.35 * y ? 'x' : y > 1.35 * x ? 'y' : 'diagonal'
}

// Keep a small amount of travel at either edge without moving off the control.
export function resist(distance: number, limit: number) {
  return (limit * distance) / (limit + Math.abs(distance))
}

export function detent(centers: number[], current: number, x: number, margin = 5) {
  let next = current
  let distance = Math.abs(centers[current] - x)
  for (let i = 0; i < centers.length; i++) {
    const d = Math.abs(centers[i] - x)
    if (d < distance) {
      next = i
      distance = d
    }
  }
  return distance + 2 * margin < Math.abs(centers[current] - x) ? next : current
}

export function releaseTab(
  centers: number[],
  current: number,
  x: number,
  velocity: number,
  start = current,
) {
  // A short flick advances a single stop, never skipping the middle tab.
  if (current === start && Math.abs(velocity) >= 0.45) {
    const toward = velocity * (centers[1] - centers[0]) > 0 ? 1 : -1
    if ((x - centers[current]) * velocity > 0)
      return Math.max(0, Math.min(centers.length - 1, current + toward))
  }
  return detent(centers, current, x)
}

export function shouldDismiss(height: number, dy: number, vy: number) {
  return vy > -0.35 && (dy > Math.min(122, Math.max(60, height * 0.22)) || (dy > 28 && vy > 0.9))
}

/**
 * Scales sheet exit timing to remaining travel and downward fling velocity
 * so fast flicks feel physically connected to the user's thumb.
 */
export function dismissDuration(height: number, currentY = 0, vy = 0) {
  const total = Math.max(height || 0, 360)
  const remaining = Math.max(0, total - Math.max(0, currentY))
  const ratio = remaining / total
  const base = 90 + 75 * ratio
  const speedFactor = vy > 0.3 ? 1 + (vy - 0.3) * 0.4 : 1
  return Math.max(85, Math.min(170, Math.round(base / speedFactor)))
}

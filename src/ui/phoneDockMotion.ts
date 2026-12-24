// The iOS rendering of the Android DockMotion, measured in dp. Keep position and
// velocity when the user reverses direction mid-flight. Only the hit test snaps.
class Spring {
  value = 0
  speed = 0
  private acceleration = 0
  snap(target: number) {
    this.value = target
    this.speed = this.acceleration = 0
  }
  move(target: number, w: number, dt: number, glide = false) {
    const delta = this.value - target
    if (!delta && !this.speed && !this.acceleration) return false
    const v = this.speed + w * delta
    const decay = Math.exp(-w * dt)
    if (glide) {
      const a = this.acceleration + w * (this.speed + v)
      const x = delta + (v + (a * dt) / 2) * dt
      const slope = v + a * dt
      this.value = target + x * decay
      this.speed = (slope - w * x) * decay
      this.acceleration = (a - w * (2 * slope - w * x)) * decay
    } else {
      this.value = target + (delta + v * dt) * decay
      this.speed = (this.speed - w * v * dt) * decay
    }
    if (
      Math.abs(this.value - target) < 0.0007 &&
      Math.abs(this.speed) < 0.016 &&
      Math.abs(this.acceleration) < 0.35
    ) {
      this.snap(target)
      return false
    }
    return true
  }
}
const clamp = (x: number, lo = 0, hi = 1) => Math.max(lo, Math.min(hi, x))
function smooth(x: number) {
  const t = clamp(x)
  return t * t * (3 - 2 * t)
}

export type DockTarget = {
  width: number
  mode: number
  left: boolean
  drag: number
  pressed: boolean
  reduced: boolean
}

export class DockMotion {
  private reveal = new Spring()
  private turn = new Spring()
  private cursor = new Spring()
  private touch = new Spring()
  private button = new Spring()
  private init = false

  frame({ width, mode, left, drag, pressed, reduced }: DockTarget, seconds: number) {
    const tracking = Number.isFinite(drag) && drag >= -0.1
    let moving = false
    const step = (s: Spring, x: number, w: number, glide = false) => {
      if (!this.init || reduced) s.snap(x)
      else if (s.move(x, w, clamp(seconds, 0, glide ? 0.034 : 0.05), glide)) moving = true
    }
    if (this.reveal.value < 0.002 && mode !== 0) this.turn.snap(mode > 0 ? 1 : 0)
    step(this.turn, mode > 0 ? 1 : 0, mode === 0 ? 19 : 18.5, true)
    step(this.reveal, mode === 0 ? 0 : 1, mode === 0 ? 23 : 28, true)
    step(this.cursor, tracking ? clamp(drag, -0.07, 3.07) : Math.max(0, mode), tracking ? 38 : 24)
    step(this.touch, tracking ? 1 : 0, tracking ? 34 : 22)
    step(this.button, pressed ? 1 : 0, 32)
    this.init = true
    const w = Math.max(56, width)
    const compose = w >= 268
    const bar = compose ? Math.min(430, w - 68) : w
    const inset = Math.max(0, (w - bar - 68) / 2)
    const horizontal = clamp(this.turn.value)
    const eccentricity = (1 - 144 / Math.max(144, bar - 56)) * 0.78
    const theta = (horizontal * (1 - eccentricity * (1 - horizontal)) * Math.PI) / 2
    const travel = clamp(this.reveal.value)
    const dx = (bar - 56) * Math.sin(theta),
      dy = -144 * Math.cos(theta)
    const distance = Math.hypot(dx, dy)
    const x = (left ? 1 : -1) * (distance < 0.001 ? 1 : dx / distance),
      y = distance < 0.001 ? 0 : dy / distance
    const length = distance * travel
    const slot = 48 + ((distance + 48) / 4 - 48) * travel
    const item = (i: number) => Math.max(0, (slot - 48) / 2) + slot * i
    const edgeX = clamp(28 + inset * Math.sin(theta) * travel, 28, w - 28 - length * Math.abs(x))
    const start = left ? edgeX : w - edgeX
    const pressure = reduced ? 0 : clamp(this.touch.value)
    const index = clamp(this.cursor.value, -0.07, 3.07)
    const lag = Math.min(0.135, Math.abs(this.cursor.speed) * 0.015) * pressure
    const halfWidth = Math.min((length + 48) / 2, slot * 0.5 * (1 + pressure * 0.034 + lag))
    const halfHeight = 24 * (1 - 0.035 * pressure - lag * 0.21)
    const edge = halfWidth - 24
    const highlight = clamp(item(0) + slot * index, edge, length - edge)
    const alpha = compose ? smooth((horizontal * travel - 0.45) / 0.55) : 0
    const items = [0, 1, 2, 3].map((i) => {
      const along = Math.min(item(i), length)
      const selected = smooth(1 - Math.abs(i - index))
      return {
        x: start + x * along,
        y: y * along,
        opacity: i === 0 ? 1 : smooth((length - item(i) + 24) / 24),
        selected,
        size: 19 + 0.7 * selected * pressure,
      }
    })
    return {
      moving,
      items,
      shell: { x: start + (x * length) / 2, y: (y * length) / 2, length: length + 56, angle: Math.atan2(y, x) },
      focus: { left: 28 + highlight - halfWidth, width: 2 * halfWidth, height: 2 * halfHeight },
      button: {
        x: left ? w - inset - 28 : inset + 28,
        alpha,
        scale: reduced ? 1 : 0.78 + 0.22 * alpha - 0.085 * this.button.value,
      },
    }
  }
}

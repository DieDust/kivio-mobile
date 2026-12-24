// Normalized positions so density, font size and rotation never enter the physics.
const bound = (x: number, lo = 0, hi = 1) => Math.min(hi, Math.max(lo, x))
export const center = 76
export const pad = 18
export type WaterTarget = { ratio: number; held: boolean; reduced: boolean; burst: number }
export class EffortMotion {
  private progress: number
  private speed = 0
  private heat = 0
  private scale = 0
  private elapsed = 0
  private age = 0
  private pulse = 0
  private splash = 1
  private activity = 0
  private last: number
  private room = 0
  private lifted = 0
  private quiet = 1
  private holding = false
  private lastTime?: number
  constructor(t: WaterTarget) {
    this.progress = this.last = bound(t.ratio)
    this.pulse = t.burst
  }
  frame(t: WaterTarget, now: number) {
    const dt = this.lastTime === undefined ? 1 / 60 : bound((now - this.lastTime) / 1000, 0, 0.044)
    this.lastTime = now
    const goal = bound(t.ratio)
    const step = goal - this.last
    const moving = !!step || (t.held && !this.holding) || this.pulse !== t.burst
    if (this.pulse !== t.burst) {
      this.pulse = t.burst
      this.splash = 0
      this.age = 0
    }
    if (step || this.holding !== t.held || t.held) this.age = 0
    this.holding = t.held
    this.last = goal
    if (t.reduced) {
      this.progress = goal
      this.heat = this.speed = this.scale = this.activity = 0
      this.splash = 1
      this.age = 3
      this.quiet = 1
      this.room = this.lifted = 0
    } else {
      if (moving) {
        this.quiet = 0
        this.room += (1 - this.room) * (1 - Math.exp(-19 * dt))
        this.lifted = this.room
      } else {
        this.quiet += dt
        const u = bound((this.quiet - 0.042) / 0.82)
        this.room = this.lifted * (1 - u * u * (3 - 2 * u))
      }
      this.age += dt
      this.elapsed += dt
      // Exact critically damped position on snap, direct manipulation while held.
      const frequency = 34
      const x = this.progress - goal
      const v = this.speed + frequency * x
      const decay = Math.exp(-frequency * dt)
      this.progress = t.held ? goal : bound(goal + (x + v * dt) * decay)
      this.speed = t.held ? 0 : (this.speed - frequency * v * dt) * decay
      const impulse = bound((step / Math.max(dt, 0.006)) * 0.26, -1, 1)
      this.heat = bound(this.heat * Math.exp(-8 * dt) + 0.53 * impulse, -1, 1)
      this.activity = bound(this.activity * Math.exp(-5 * dt) + Math.abs(impulse) * 0.38)
      this.scale += ((t.held ? 1 : 0) - this.scale) * (1 - Math.exp(-21 * dt))
      this.splash = bound(this.splash + dt / 0.68)
      if (Math.abs(this.progress - goal) < 0.00018 && Math.abs(this.speed) < 0.02) {
        this.progress = goal
        this.speed = 0
      }
    }
    const blast = this.splash >= 1 ? 0 : Math.sin(this.splash * Math.PI * 2.6) * Math.exp(-this.splash * 4)
    return {
      ratio: this.progress,
      phase: this.elapsed,
      air: this.room,
      force: this.heat,
      strength: (t.reduced ? 0 : 0.24 * bound(1 - this.age / 2)) + this.activity + 0.34 * this.scale,
      splash: this.splash,
      scale: 1 + this.scale * 0.085 + blast * 0.28,
      moving: !t.reduced && (this.age < 2.25 || t.held || this.splash < 1 || this.progress !== goal),
    }
  }
}
// A bounded one-shot impulse. Re-arm only after leaving the last stop.
export class EndImpact {
  private armed: boolean
  private at = -Infinity
  constructor(atEnd: boolean) {
    this.armed = !atEnd
  }
  sample(position: number, now: number) {
    if (position < 0.84) this.armed = true
    if (!this.armed || position < 0.986 || now - this.at < 420) return false
    this.at = now
    this.armed = false
    return true
  }
}
export type WaterFrame = ReturnType<EffortMotion['frame']>
const round = (x: number) => Math.round(x * 10) / 10
export function liquidPath(width: number, at: number, frame: WaterFrame, layer: number) {
  const { phase, force, strength, splash } = frame
  const front = layer === 0
  const waveHeight = (front ? 1.7 : 2.3) + strength * 2.4
  const speed = phase * (front ? 3.7 : -2.9)
  const impact = Math.pow(1 - splash, 2)
  let d = ''
  const samples = 36
  for (let i = 0; i <= samples; i++) {
    const x = (width * i) / samples
    const u = (at - x) / width
    const bulge = force * 7 * Math.exp(-Math.abs(u) * 7)
    const dFromCrest = (width - 16 - x) / width - splash * 1.45
    const wake = Math.cos(dFromCrest * 25) * impact * 8 * Math.exp(-dFromCrest * dFromCrest * 12)
    const h = waveHeight * (Math.sin(x * 0.047 - speed + layer * 2.4) + 0.35 * Math.sin(x * 0.079 + speed))
    const y = bound(-15 + frame.air * ((front ? 9 : 5.6) - h - bulge - wake), -15, 2)
    d += (i === 0 ? 'M' : 'L') + round(x) + ' ' + round(y)
  }
  return d
}
const star = (x: number, y: number, r: number) => {
  const k = round(r * 0.18)
  return (
    'M' +
    round(x) +
    ' ' +
    round(y - r) +
    'l' +
    k +
    ' ' +
    round(r - k) +
    ' ' +
    round(r - k) +
    ' ' +
    k +
    ' ' +
    round(k - r) +
    ' ' +
    k +
    ' ' +
    -k +
    ' ' +
    round(r - k) +
    ' ' +
    -k +
    ' ' +
    round(k - r) +
    ' ' +
    round(k - r) +
    ' ' +
    -k +
    ' ' +
    round(r - k) +
    ' ' +
    -k +
    'Z'
  )
}
function bead(x: number, y: number, r: number) {
  const radius = round(r)
  return (
    'M' +
    round(x - radius) +
    ' ' +
    round(y) +
    'a' +
    radius +
    ' ' +
    radius +
    ' 0 1 0 ' +
    radius * 2 +
    ' 0a' +
    radius +
    ' ' +
    radius +
    ' 0 1 0 ' +
    -2 * radius +
    ' 0'
  )
}
// Same ballistic arcs as SplashJet on Android. Anchor to the rim so an
// immediate drag back never pulls droplets across the selected value.
const jets = [
  [-207, -128, 0.008],
  [-116, -180, 0.042],
  [-32, -195, 0],
  [33, -145, 0.023],
]
export function crest(width: number, splash: number) {
  const at = width - 16
  if (splash <= 0 || splash >= 1 || width <= 32) return []
  return jets.flatMap(([vx, vy, delay], i) => {
    const t = (splash - delay) * 1.24
    if (t <= 0 || t >= 1) return []
    const x = at + Math.min(1, (width - 32) / 206) * vx * t
    const y = -7 + vy * t + 187 * t * t
    if (y > 9 || x < 4 || x > width + 11) return []
    const life = bound((t - 0.11) / 0.29)
    const neck = 1 - life * life * (3 - 2 * life)
    const control = -7 + vy * t * 0.58
    const r = (1 - t) * (vx < -130 ? 4.7 : 5.15) * bound((9 - y) / 12)
    const foot = neck * 12,
      tip = neck * r * 0.78,
      cx = at + (x - at) * 0.42
    const xy = (a: number, b: number) => round(a) + ' ' + round(b)
    return [
      {
        i,
        x,
        y,
        r,
        neck,
        body:
          neck < 0.006
            ? ''
            : 'M' +
              xy(at - foot, -7) +
              'Q' +
              xy(cx - tip, control) +
              ' ' +
              xy(x - tip, y) +
              'L' +
              xy(x + tip, y) +
              'Q' +
              xy(cx + tip, control) +
              ' ' +
              xy(at + foot, -7) +
              'Z',
        light:
          neck < 0.006
            ? ''
            : 'M' + xy(at - foot * 0.45, -7) + 'Q' + xy(cx - tip * 0.35, control) + ' ' + xy(x - tip * 0.4, y),
      },
    ]
  })
}
export function glints(width: number, f: WaterFrame) {
  const at = width - 16
  let lights = '',
    drops = '',
    bright = '',
    tinted = '',
    sparkles = ''
  for (let i = 0; i < 27; i++) {
    const u = ((i * 13 + 1) / 29 + f.phase * (0.054 + (i % 5) * 0.009)) % 1
    const y = ((i * 7) % 17) - 5 + Math.sin(f.phase * 3 + i) * 2
    const flicker = 0.5 + 0.5 * Math.sin(f.phase * (2 + (i % 5)) + i * 2.1)
    if (i % 5 === 0) lights += star(u * width, y, 1.7 + flicker * 2.2)
    else drops += bead(u * width, y, 0.44 + 0.9 * flicker)
  }
  if (f.splash < 1) {
    // Fast droplets and a softer halo travel on different ballistic arcs.
    for (let i = 0; i < 24; i++) {
      const t = bound((f.splash - (i % 4) * 0.027) * 1.16)
      if (t <= 0 || t >= 1) continue
      const angle = -Math.PI * (0.035 + ((i * 11 + 2) % 25) * 0.038)
      const speed = 86 + ((i * 43) % 105)
      const vx = speed * Math.cos(angle) - 55
      const vy = Math.max(-181, speed * Math.sin(angle) - 9)
      const x = at + vx * t
      const y = vy * t + 155 * t * t
      if (y > 27 || x > width + 12 || x < 0) continue
      const r = (1 - t) * (1.3 + ((i * 7) % 9) * 0.41) * bound((29 - y) / 15)
      if (i % 4 === 0) sparkles += star(x, y, r * 2.25)
      else if (r > 0.25) {
        tinted += bead(x, y, r)
        bright += bead(x - r * 0.28, y - r * 0.28, r * 0.43)
      }
    }
  }
  return { lights, drops, bright, tinted, sparkles }
}

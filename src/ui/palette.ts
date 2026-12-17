// Kivio Paper-Warmth × T3 Visual Discipline.
// Surfaces step quietly from warm paper (#fcfbf9) to crisp card (#ffffff) and
// soft stone (#f4f3ef), keeping 92% of the viewport neutral while reserving
// 14% micro-tints for project monograms and semantic signals.
export const light = {
  bg: '#fcfbf9',
  bgZero: 'rgba(252, 251, 249, 0)',
  surface: '#f4f3ef',
  hover: '#ebe9e4',
  text: '#1c1c1e',
  secondary: '#48484e',
  muted: '#63636b',
  accent: '#2457d6',
  soft: '#edf2ff',
  onAccent: '#ffffff',
  border: '#e6e4df',
  strong: '#7c7c85',
  danger: '#b42e1e',
  success: '#0b6e50',
  // High-craft surfaces & actions
  card: '#ffffff',
  elevated: '#ffffff',
  bubble: '#eeede8',
  prominent: '#1c1c1e',
  onProminent: '#fcfbf9',
  warning: '#b45309',
  warningSoft: 'rgba(180, 83, 9, 0.12)',
  dangerSoft: 'rgba(180, 46, 30, 0.10)',
  successSoft: 'rgba(11, 110, 80, 0.11)',
  sky: '#0369a1',
  skySoft: 'rgba(3, 105, 161, 0.13)',
  indigo: '#4338ca',
  indigoSoft: 'rgba(67, 56, 202, 0.13)',
  softLine: '#d6e1fb',
  softDeep: '#e5ecff',
  accentTop: '#3566e6',
  glass: 'rgba(252, 251, 249, 0.88)',
  glassBorder: 'rgba(28, 28, 30, 0.08)',
  dockActive: '#ffffff',
  shadow: 'rgba(24, 24, 27, 0.06)',
  shadowStrong: 'rgba(24, 24, 27, 0.14)',
  glow: 'rgba(28, 28, 30, 0.12)',
  scrim: 'rgba(12, 12, 15, 0.44)',
  highlight: 'rgba(255, 255, 255, 0.18)',
}

export const night: typeof light = {
  bg: '#0c0c0e',
  bgZero: 'rgba(12, 12, 14, 0)',
  surface: '#1b1b20',
  hover: '#25252c',
  text: '#f2f2f5',
  secondary: '#cbcdd6',
  muted: '#a6a8b3',
  accent: '#85adff',
  soft: '#1c2740',
  onAccent: '#0c0c0e',
  border: '#27272f',
  strong: '#828490',
  danger: '#ff877a',
  success: '#6fdca3',
  card: '#131317',
  elevated: '#141418',
  bubble: '#1c1c24',
  prominent: '#f2f2f5',
  onProminent: '#0c0c0e',
  warning: '#f59e0b',
  warningSoft: 'rgba(245, 158, 11, 0.15)',
  dangerSoft: 'rgba(255, 135, 122, 0.14)',
  successSoft: 'rgba(111, 220, 163, 0.14)',
  sky: '#38bdf8',
  skySoft: 'rgba(56, 189, 248, 0.15)',
  indigo: '#818cf8',
  indigoSoft: 'rgba(129, 140, 248, 0.15)',
  softLine: '#2d3c5e',
  softDeep: '#18223a',
  accentTop: '#9ec0ff',
  glass: 'rgba(19, 19, 23, 0.86)',
  glassBorder: 'rgba(255, 255, 255, 0.09)',
  dockActive: 'rgba(255, 255, 255, 0.11)',
  shadow: 'rgba(0, 0, 0, 0.34)',
  shadowStrong: 'rgba(0, 0, 0, 0.56)',
  glow: 'rgba(0, 0, 0, 0.40)',
  scrim: 'rgba(0, 0, 0, 0.64)',
  highlight: 'rgba(255, 255, 255, 0.14)',
}

// T3 projectIcon.ts rule: 14% translucent pastel wash + matching mid-tone glyph.
const TINTS: readonly { rgb: string; light: string; dark: string }[] = [
  { rgb: '37, 99, 235', light: '#2563eb', dark: '#60a5fa' }, // blue
  { rgb: '109, 88, 201', light: '#6d58c9', dark: '#a78bfa' }, // violet
  { rgb: '13, 138, 114', light: '#0d8a72', dark: '#34d399' }, // teal
  { rgb: '180, 83, 9', light: '#b45309', dark: '#fbbf24' }, // amber
  { rgb: '190, 46, 36', light: '#be2e24', dark: '#f87171' }, // rose
  { rgb: '14, 116, 144', light: '#0e7490', dark: '#38bdf8' }, // cyan
]

function hashSeed(input: string) {
  const clean = input.trim().toLowerCase() || 'kivio'
  let h = 0
  for (let i = 0; i < clean.length; i++) h = (h * 31 + clean.charCodeAt(i)) >>> 0
  return h
}

function firstGrapheme(input: string): string {
  if (typeof Intl !== 'undefined' && typeof Intl.Segmenter === 'function') {
    const seg = new Intl.Segmenter(undefined, { granularity: 'grapheme' }).segment(input)
    const first = seg[Symbol.iterator]().next().value
    if (first?.segment) return first.segment
  }
  return Array.from(input)[0] || 'K'
}

export function projectMonogram(name: string) {
  const trimmed = name.trim()
  if (!trimmed) return 'K'
  const letterOrDigit = trimmed.match(/[\p{L}\p{N}]/u)
  if (letterOrDigit) return letterOrDigit[0]!.toLocaleUpperCase()
  return firstGrapheme(trimmed)
}

export function projectTint(name: string, dark: boolean) {
  const entry = TINTS[hashSeed(name) % TINTS.length]!
  return {
    bg: `rgba(${entry.rgb}, ${dark ? 0.18 : 0.14})`,
    fg: dark ? entry.dark : entry.light,
    letter: projectMonogram(name),
  }
}

// Harmonized mid-tone Momo inks so multiple Bots never clash like neon candy.
const BOT_INKS: readonly { hex: string; darkHex: string; rgb: string }[] = [
  { hex: '#2f63d4', darkHex: '#5c8df7', rgb: '47, 99, 212' }, // cobalt
  { hex: '#1b836a', darkHex: '#35b293', rgb: '27, 131, 106' }, // sage
  { hex: '#6d58c9', darkHex: '#9482e8', rgb: '109, 88, 201' }, // iris
  { hex: '#c46a3b', darkHex: '#e08858', rgb: '196, 106, 59' }, // terracotta
  { hex: '#3f8454', darkHex: '#63b07a', rgb: '63, 132, 84' }, // moss
  { hex: '#187c96', darkHex: '#43aac4', rgb: '24, 124, 150' }, // ocean
  { hex: '#b84b6e', darkHex: '#de7395', rgb: '184, 75, 110' }, // berry
  { hex: '#4f627a', darkHex: '#7d93ae', rgb: '79, 98, 122' }, // slate
]

function hexToRgbTuple(hex?: string) {
  if (!hex || !/^#[0-9a-f]{6}$/i.test(hex)) return null
  const r = parseInt(hex.slice(1, 3), 16)
  const g = parseInt(hex.slice(3, 5), 16)
  const b = parseInt(hex.slice(5, 7), 16)
  return { r, g, b }
}

export function botTint(rawColor: string | undefined, seed: string, dark: boolean) {
  const parsed = hexToRgbTuple(rawColor)
  if (parsed) {
    // Soften overly saturated raw colors slightly toward mid-tone harmony.
    const mix = (channel: number, target: number) => Math.round(channel * 0.86 + target * 0.14)
    const r = mix(parsed.r, dark ? 170 : 96)
    const g = mix(parsed.g, dark ? 170 : 96)
    const b = mix(parsed.b, dark ? 175 : 102)
    const toHex = (n: number) => n.toString(16).padStart(2, '0')
    return {
      ink: `#${toHex(r)}${toHex(g)}${toHex(b)}`,
      halo: `rgba(${r}, ${g}, ${b}, ${dark ? 0.16 : 0.11})`,
      wash: `rgba(${r}, ${g}, ${b}, ${dark ? 0.13 : 0.08})`,
      washEnd: `rgba(${r}, ${g}, ${b}, 0)`,
    }
  }
  const entry = BOT_INKS[hashSeed(seed) % BOT_INKS.length]!
  return {
    ink: dark ? entry.darkHex : entry.hex,
    halo: `rgba(${entry.rgb}, ${dark ? 0.16 : 0.11})`,
    wash: `rgba(${entry.rgb}, ${dark ? 0.13 : 0.08})`,
    washEnd: `rgba(${entry.rgb}, 0)`,
  }
}

// Multi-stop cubic-eased vertical backdrop gradient so floating docks and composers
// melt into the page without a visible 2-stop linear Mach-band seam.
const EASED_STOPS: readonly [pos: number, alpha: number][] = [
  [0, 0],
  [0.18, 0.06],
  [0.36, 0.22],
  [0.54, 0.48],
  [0.72, 0.75],
  [0.88, 0.93],
  [1, 1],
]

export function easedBackdropGradient(hexColor: string, solidAtPercent = 82): string {
  const rgb = hexToRgbTuple(hexColor)
  if (!rgb) return `linear-gradient(180deg, rgba(0, 0, 0, 0) 0%, ${hexColor} ${solidAtPercent}%)`
  const clamped = Math.max(40, Math.min(100, solidAtPercent))
  const stops = EASED_STOPS.map(([t, a]) => {
    const pct = Number((t * clamped).toFixed(1))
    return `rgba(${rgb.r}, ${rgb.g}, ${rgb.b}, ${a}) ${pct}%`
  })
  if (clamped < 100) {
    stops.push(`rgb(${rgb.r}, ${rgb.g}, ${rgb.b}) 100%`)
  }
  return `linear-gradient(180deg, ${stops.join(', ')})`
}

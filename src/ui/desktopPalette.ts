import { compactEffort } from './phoneSelection'
import themes from './desktopThemes.json'
import { light, night } from './palette'

export { themes }

const englishNames: Record<string, string> = {
  neutral: 'Neutral', warm: 'Warm white', cool: 'Cool white', graphite: 'Graphite',
  blossom: 'Blossom', grove: 'Forest', ocean: 'Bay', ember: 'Ember', iris: 'Iris',
  white: 'Pure white', nord: 'Nord', solarized: 'Solarized',
}
export function skinName(skin: string | undefined, t: (cn:string,en:string)=>string) {
  const theme = themes.find(entry => entry.id === skin) ?? themes[0]
  return t(theme.name, englishNames[theme.id] ?? theme.name)
}

export function mix(a: string, b: string, weight: number) {
  const parts = [1, 3, 5].map((i) => {
    const from = parseInt(a.slice(i, i + 2), 16)
    return Math.round(from + (parseInt(b.slice(i, i + 2), 16) - from) * weight)
      .toString(16)
      .padStart(2, '0')
  })
  return '#' + parts.join('')
}
function luminance(v: string) {
  const values = [1, 3, 5]
    .map((i) => parseInt(v.slice(i, i + 2), 16) / 255)
    .map((x) => (x <= 0.04045 ? x / 12.92 : ((x + 0.055) / 1.055) ** 2.4))
  return 0.2126 * values[0] + 0.7152 * values[1] + 0.0722 * values[2]
}
export function contrast(a: string, b: string) {
  const x = luminance(a),
    y = luminance(b)
  return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05)
}
function readable(ink: string, text: string, ...surfaces: string[]) {
  for (let i = 0; i <= 20; i++) {
    const color = mix(ink, text, i / 20)
    if (surfaces.every((bg) => contrast(color, bg) >= 4.5)) return color
  }
  return text
}

// Use the same hue in the compact control and the expanded menu, even on a tinted skin.
const effortColors: Record<string, readonly [string, string]> = {
  A: ['#315f85', '#a6cbea'],
  AD: ['#315f85', '#a6cbea'],
  MIN: ['#45733b', '#aedc91'],
  VL: ['#307157', '#9ae1bb'],
  XL: ['#307157', '#9ae1bb'],
  L: ['#007764', '#5cdec1'],
  M: ['#175dc4', '#8dbaff'],
  H: ['#7040c7', '#c0a2ff'],
  XH: ['#ad248f', '#f999da'],
  VH: ['#ad248f', '#f999da'],
  MAX: ['#995500', '#ffc164'],
  XM: ['#a4490b', '#ffad79'],
  '∞': ['#8146a6','#e9bafd'],
  ULT: ['#c22150', '#ff90ab'],
  UH: ['#c22150', '#ff90ab'],
}

export function effortInk(value: string, c: typeof light, dark: boolean) {
  const code = compactEffort(value)
  const neutral = code === 'D' || code === 'OFF'
  const pair = Object.prototype.hasOwnProperty.call(effortColors, code) ? effortColors[code] : undefined
  const ink = pair?.[dark ? 1 : 0] ?? (neutral ? c.muted : c.accent)
  return readable(ink, c.text, c.bg, c.surface, c.elevated, c.soft, c.hover)
}

export function desktopPalette(dark: boolean, id: string) {
  const choice = themes.find((t) => t.id === id) ?? themes[0]
  const p = dark ? choice.dark : choice.light
  const original = dark ? night : light
  const base = p.surface
  const hue = choice.id === 'warm' ? (dark ? '#efbc88' : '#93562e') : p.accent
  const elevated = mix(base, dark ? p.text : '#ffffff', dark ? 0.053 : 0.55)
  const surface = mix(base, p.text, dark ? 0.06 : 0.036)
  const soft = mix(base, hue, dark ? 0.15 : 0.095)
  const accent = readable(hue, p.text, soft, base, elevated, surface)
  const muted = readable(p.textMuted, p.text, base, elevated, soft, surface)
  const onAccent = contrast(accent, '#ffffff') >= 4.5 ? '#ffffff' : '#000000'
  const active = mix(base, dark ? p.text : '#ffffff', dark ? 0.125 : 0.82)
  return {
    ...original,
    bg: p.surface,
    bgZero: p.surface + '00',
    surface,
    card: p.surface,
    elevated,
    text: p.text,
    secondary: muted,
    muted,
    hover: mix(base, hue, dark ? 0.125 : 0.07),
    border: p.border,
    bubble: p.surfaceMuted,
    softLine: p.borderStrong,
    strong: p.textFaint,
    accent,
    danger: p.danger,
    soft,
    prominent: accent,
    onProminent: onAccent,
    onAccent,
    softDeep: mix(base, hue, dark ? 0.18 : 0.13),
    accentTop: accent,
    glass: mix(base, p.text, dark ? 0.056 : 0.038) + 'f6',
    glassBorder: mix(base, p.text, dark ? 0.16 : 0.105),
    dockActive: active,
  }
}

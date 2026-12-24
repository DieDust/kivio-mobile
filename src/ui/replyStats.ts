import type { ReplyUsage } from '../core/types'
import type { ReplyPerformance } from '../../modules/kivio-agent'

const sane = (n: unknown, limit = 100_000_000): n is number =>
  typeof n === 'number' && Number.isSafeInteger(n) && n > 0 && n <= limit
export function readPerformance(v: unknown): ReplyPerformance | undefined {
  if (!v || typeof v !== 'object') return
  const { inputTokens, outputTokens, modelMs, firstMs, decodeTokens, decodeMs, source } = v as ReplyPerformance
  if (!sane(outputTokens) || !sane(modelMs)) return
  const stream = sane(decodeMs, modelMs) && decodeMs >= 30 && sane(decodeTokens, outputTokens)
  return {
    outputTokens,
    modelMs,
    ...(source === 'actions' || source === 'plan' ? { source } : {}),
    ...(sane(inputTokens, 999_999_999) ? { inputTokens } : {}),
    ...(sane(firstMs, modelMs) ? { firstMs } : {}),
    ...(stream ? { decodeTokens, decodeMs } : {}),
  }
}

function compact(n: number) {
  if (n < 10000) return String(n)
  const [base, unit] = n >= 999950 ? ([1e6, 'M'] as const) : ([1000, 'k'] as const)
  return +(n / base).toFixed(1) + unit
}

export function replyStats(duration?: number, raw?: ReplyPerformance) {
  const s = readPerformance(raw)
  const stream = !!s?.decodeMs && !!s.decodeTokens
  const seconds = (ms: number) => (ms < 100 ? '<0.1s' : (ms / 1000).toFixed(1) + 's')
  const time = sane(duration, 604800000) ? seconds(duration) : s ? seconds(s.modelMs) : ''
  if (!s) return { label: time, time }
  const tps = stream ? (s.decodeTokens! * 1000) / s.decodeMs! : (s.outputTokens * 1000) / s.modelMs
  const speed = (tps < 0.1 ? '<0.1' : tps >= 100 ? Math.round(tps) : tps.toFixed(1)) + ' tok/s'
  return {
    label: [compact(s.outputTokens) + ' tok', speed, time].filter(Boolean).join(' · '),
    time,
    speed,
    stream,
    modelTime: seconds(s.modelMs),
    first: s.firstMs ? seconds(s.firstMs) : undefined,
    input: s.inputTokens,
    output: s.outputTokens,
    source: s.source,
  }
}

/** A desktop turn's clock includes tools and network latency. It is an
 * end-to-end average, never a measured decoding rate or model-only time. */
export function desktopStats(values: ReplyUsage = {}) {
  const input = sane(values.inputTokens, 999_999_999) ? values.inputTokens : undefined
  const output = sane(values.outputTokens, 999_999_999) ? values.outputTokens : undefined
  const total = sane(values.totalTokens, 999_999_999) ? values.totalTokens : undefined
  const duration = sane(values.durationMs, 604_800_000) ? values.durationMs : undefined
  const time = replyStats(duration).time
  const tps = output && duration ? (output * 1000) / duration : undefined
  const speed = tps
    ? (tps < 0.1 ? '<0.1' : tps >= 100 ? Math.round(tps) : tps.toFixed(1)) + ' tok/s'
    : undefined
  const tokens = output ?? total ?? input
  return {
    label: [tokens ? compact(tokens) + ' tok' : '', speed, time].filter(Boolean).join(' · '),
    input,
    output,
    total,
    speed,
    time,
    stream: false,
    modelTime: undefined,
    first: undefined,
    source: undefined,
  }
}

export const replyDefaults = ['copy', 'regenerate', 'branch'] as const
export const replyKeys = [...replyDefaults, 'speak', 'repeat', 'share', 'save', 'handoff', 'deleteTurn'] as const
export const computerDefaults = ['copy', 'quote', 'selectText'] as const
export const computerKeys = [...computerDefaults, 'toPhone', 'share'] as const
export type ReplyKey = (typeof replyKeys)[number] | (typeof computerKeys)[number]
export type ReplyLayout = { main: ReplyKey[]; extra: ReplyKey[] }
export const appleReplyKeys = replyKeys.filter((key) => key !== 'speak' && key !== 'save')

// Earlier versions also persisted the unedited phone defaults when the
// desktop editor was saved. Only migrate an exact legacy preset once.
export const phoneLayoutVersion = 2
export function savedPhoneLayout(input: unknown, version?: unknown): ReplyLayout | undefined {
  if (version == null && input && typeof input === 'object') {
    const { main, extra } = input as ReplyLayout
    const exact = (value: unknown, old: ReplyKey[]) =>
      Array.isArray(value) && value.length === old.length && old.every((key, i) => value[i] === key)
    if (exact(main, ['copy', 'regenerate', 'deleteTurn', 'branch']) &&
        (exact(extra, ['speak', 'repeat', 'share', 'save', 'handoff']) ||
         exact(extra, ['repeat', 'share', 'handoff']))) return
  }
  return readReplyLayout(input)
}

// Reserve space for the time and the overflow button before placing actions.
// Detailed metrics remain available on tap, even at accessibility sizes.
export const replyTarget = 44
export function replyRoom(width: number, scale: number, stats: { time: string; label: string }) {
  const available = Math.max(0, width)
  const extent = (s: string) => s ? Math.max(replyTarget, Math.ceil(s.length * 6.5 * scale) + 12) : 0
  const reserve = extent(stats.time)
  const slots = Math.max(0, Math.floor((available - reserve) / replyTarget) - 1)
  return { slots, wrap: reserve + replyTarget > available && !!stats.label,
    label(count: number) {
      return (count + 1) * replyTarget + extent(stats.label) <= available ? stats.label : stats.time
    } }
}

/** Empty is deliberate. Newly introduced actions go into More, not into an
 * already customised row. Do not let invalid persisted entries hide the editor. */
export function readReplyLayout(input: unknown, desktop = false): ReplyLayout | undefined {
  const choices: readonly ReplyKey[] = desktop ? computerKeys : replyKeys
  if (!input || typeof input !== 'object') return
  const { main, extra } = input as ReplyLayout
  if (!Array.isArray(main) || !Array.isArray(extra)) return
  const seen = new Set<ReplyKey>()
  function list(values: ReplyKey[]) {
    return values.filter((key) => {
      if (!choices.includes(key) || seen.has(key)) return false
      seen.add(key)
      return true
    })
  }
  const first = list(main),
    more = list(extra)
  if ((main.length || extra.length) && !seen.size) return
  return { main: first, extra: more.concat(choices.filter((key) => !seen.has(key))) }
}

export function replyActions(
  allowed?: readonly string[],
  layout?: ReplyLayout,
  slots: number = replyKeys.length,
  desktop = false,
): ReplyLayout {
  const choices: readonly ReplyKey[] = desktop ? computerKeys : replyKeys
  const filter = (key: ReplyKey) => choices.includes(key) && (!allowed || allowed.includes(key))
  const main = desktop ? computerDefaults : replyDefaults
  const actions = layout ?? { main: [...main], extra: choices.slice(main.length) }
  const visible = actions.main.filter(filter)
  const limit = Math.max(0, Math.floor(slots))
  return { main: visible.slice(0, limit), extra: [...visible.slice(limit), ...actions.extra.filter(filter)] }
}

export function relocateReply(
  current: ReplyLayout,
  key: ReplyKey,
  to: 'main' | 'extra',
  position?: number,
): ReplyLayout {
  if (!current.main.includes(key) && !current.extra.includes(key)) return current
  const next = {
    main: current.main.filter((item) => item !== key),
    extra: current.extra.filter((item) => item !== key),
  }
  next[to].splice(Math.max(0, Math.min(next[to].length, position ?? next[to].length)), 0, key)
  return next
}

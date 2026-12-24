import labels from '../../modules/kivio-agent/android/src/main/resources/phone-tools.json'
import type { ToolEvent, Turn, Progress } from '../../modules/kivio-agent'

export type Values = {
  type: 'line' | 'bar'
  title: string
  unit: string
  axis?: string
  metric?: string
  view?: 'chart' | 'table'
  items: { label: string; value: number }[]
}
export type Sequence = {
  type: 'timeline' | 'checklist'
  title: string
  items: { label: string; detail: string }[]
}
export type Recipe = {
  type: 'recipe'
  title: string
  base: number
  count: number
  unit: string
  items: { label: string; value: number; unit: string }[]
}
export const portion = (x: unknown): x is number => Number.isInteger(x) && Number(x) > 0 && Number(x) <= 99

// Work with integer thousandths on both platforms. Re-scale from the original
// ingredients each time, never from the last displayed (possibly rounded) amount.
export function amountFor(value: number, base: number, count: number) {
  const milli = Math.round(value * 1000) * count
  const amount = Math.round(milli / base)
  return amount === 0 ? '＜0.001' : (milli % base ? '≈' : '') + String(amount / 1000)
}

export function recipeLabel(r: Recipe, count?: number) {
  const n = portion(count) ? count : r.count
  return n + ' ' + r.unit + (n === r.base ? '' : '（原配方 ' + r.base + ' ' + r.unit + '）')
}
export type Visual = Values | Sequence | Recipe
export type Presentation = { body: string; suffix?: string; visual?: Visual; plain: string; loading?: boolean }

const clean = (s: unknown, limit: number, empty = false): s is string =>
  typeof s === 'string' &&
  (empty || !!s.trim()) &&
  s.length <= limit &&
  !/[<>\u0000-\u001f\u007f\u202a-\u202e\u2066-\u2069]|:\/\/|www\./i.test(s)
function only(value: unknown, keys: string[]): value is Record<string, unknown> {
  return (
    !!value &&
    typeof value === 'object' &&
    !Array.isArray(value) &&
    Object.keys(value).every((k) => keys.includes(k))
  )
}

// A tiny declarative result format. A bad block remains ordinary Markdown.
// Model output can never create a native receipt, link, script or action.
// Tuple rows are compact on the wire. Older answers can still contain named rows.
function decodeRows(type: unknown, rows: unknown[]): Record<string, unknown>[] | undefined {
  const result: Record<string, unknown>[] = []
  const seen = new Set<string>()
  for (const row of rows) {
    let item: unknown = row
    if (Array.isArray(row)) {
      if (type === 'recipe' && row.length === 3) item = { label: row[0], value: row[1], unit: row[2] }
      else if ((type === 'line' || type === 'bar') && row.length === 2) item = { label: row[0], value: row[1] }
      else if ((type === 'timeline' || type === 'checklist') && (row.length === 1 || row.length === 2))
        item = { label: row[0], detail: row[1] ?? '' }
      else return
    }
    if (
      !only(item, ['label', 'value', 'unit', 'detail']) ||
      !clean(item.label, 40) ||
      seen.has(item.label.trim())
    )
      return
    seen.add(item.label.trim())
    result.push(item)
  }
  return result
}
export function decodeVisual(source: string): Visual | undefined {
  if (source.length > 6100) return
  try {
    const x: unknown = JSON.parse(source)
    if (
      !only(x, ['type', 'items', 'title', 'unit', 'axis', 'metric', 'view', 'base', 'count']) ||
      !clean(x.title, 64) ||
      !Array.isArray(x.items) ||
      x.items.length < 2 ||
      x.items.length > 10
    )
      return
    const items = decodeRows(x.type, x.items)
    if (!items) return
    if (x.type === 'recipe') {
      const unit = x.unit ?? '份'
      if (
        !only(x, ['type', 'title', 'items', 'unit', 'base', 'count']) ||
        !portion(x.base) ||
        ('count' in x && !portion(x.count)) ||
        !clean(unit, 6)
      )
        return
      const ingredients: Recipe['items'] = []
      for (const entry of items) {
        const { label, value, unit: u } = entry
        if (
          !only(entry, ['label', 'value', 'unit']) ||
          !clean(label, 40) ||
          !clean(u, 10) ||
          typeof value !== 'number' ||
          value < 0.001 ||
          value > 1000000 ||
          Math.round(value * 1000) / 1000 !== value
        )
          return
        ingredients.push({ label, value, unit: u })
      }
      return {
        type: 'recipe',
        title: x.title,
        items: ingredients,
        base: x.base,
        count: portion(x.count) ? x.count : x.base,
        unit,
      }
    }
    if ('base' in x || 'count' in x) return
    if (x.type === 'line' || x.type === 'bar') {
      const unit = x.unit ?? ''
      if (
        !clean(unit, 14, true) ||
        !clean(x.axis ?? '', 12, true) ||
        !clean(x.metric ?? '', 14, true) ||
        (x.view !== undefined && x.view !== 'table' && x.view !== 'chart')
      )
        return
      const values: Values['items'] = []
      for (const item of items) {
        const { label, value } = item
        if (
          !only(item, ['label', 'value']) ||
          !clean(label, 40) ||
          typeof value !== 'number' ||
          !Number.isFinite(value) ||
          Math.abs(value) > Number.MAX_SAFE_INTEGER
        )
          return
        values.push({ label, value })
      }
      return {
        type: x.type,
        title: x.title,
        unit,
        items: values,
        ...(typeof x.axis === 'string' ? { axis: x.axis } : {}),
        ...(typeof x.metric === 'string' ? { metric: x.metric } : {}),
        ...(x.view === undefined ? {} : { view: x.view }),
      }
    }
    if (
      (x.type === 'timeline' || x.type === 'checklist') &&
      !x.unit &&
      !('axis' in x) &&
      !('metric' in x) &&
      !('view' in x)
    ) {
      const steps: Sequence['items'] = []
      for (const item of items) {
        const detail = item.detail ?? ''
        if (!only(item, ['label', 'detail']) || !clean(item.label, 40) || !clean(detail, 160, true)) return
        steps.push({ label: item.label, detail })
      }
      return { type: x.type, title: x.title, items: steps }
    }
  } catch {}
}
export function chartValue(value: string | number, unit: string, compact = false) {
  const text = String(value)
  const suffix = unit.trim()
  if (!suffix || text === '—') return text
  if (/^[￥¥$€£]$/.test(suffix)) {
    const sign = /^[+-]/.test(text) ? text[0] : ''
    return sign + suffix + text.slice(sign.length)
  }
  return text + (compact || /^[%‰°℃]/.test(suffix) ? '' : ' ') + suffix
}

export function chartFocus(chart: Values) {
  if (chart.type === 'line') return chart.items.length - 1
  const values = chart.items.map(item => item.value)
  return values.indexOf(Math.max(...values))
}

export function describeVisual(v: Visual, marked: readonly number[] = [], servings?: number) {
  if (v.type === 'recipe') {
    const n = portion(servings) ? servings : v.count
    return [
      v.title + ' · ' + recipeLabel(v, n),
      ...v.items.map((i) => i.label + '  ' + amountFor(i.value, v.base, n) + ' ' + i.unit),
    ].join('\n')
  }
  return [
    v.title,
    ...v.items.map((item, i) =>
      'value' in item
        ? item.label + '  ' + chartValue(item.value, 'unit' in v ? v.unit : '', true)
        : (v.type === 'timeline' ? '' : marked.includes(i) ? '☑ ' : '☐ ') +
          item.label +
          (item.detail ? '  ' + item.detail : ''),
    ),
  ].join('\n')
}
export function present(
  raw: string,
  streaming = false,
  marked?: readonly number[],
  servings?: number,
): Presentation {
  const fallback = { body: raw, plain: raw }
  const start = /(?:^|\n)[ \t]*```kivio[ \t]*(?:\r?\n|$)/.exec(raw)
  if (!start) return fallback
  const before = raw.slice(0, start.index)
  if ((before.match(/^[ \t]*```/gm)?.length ?? 0) % 2 !== 0) return fallback
  const rest = raw.slice(start.index + start[0].length)
  const end = /\r?\n[ \t]*```[ \t]*(?:\r?\n|$)/.exec(rest)
  const intro = before.trimEnd()
  if (!end) return streaming && rest.length <= 6100 ? { body: intro, plain: intro, loading: true } : fallback
  const tail = rest.slice(end.index + end[0].length)
  const after = tail.trim()
  if (after && !after.startsWith('未获取 · ') && !/^[ \t]*\r?\n/.test(tail)) return fallback
  if (/^[ \t]*```kivio[ \t]*(?:\r?\n|$)/m.test(after)) return fallback
  const visual = decodeVisual(rest.slice(0, end.index))
  if (!visual) return fallback
  return {
    body: intro,
    ...(after ? { suffix: after } : {}),
    visual,
    plain: [intro, describeVisual(visual, marked, servings), after].filter(Boolean).join('\n\n'),
  }
}

// Subtract the displayed decimals, like Android BigDecimal. Subtracting
// floats directly can turn a one-cent change into 0.00999999977648.
function difference(value: number, previous: number) {
  const decimal = (n: number) => {
    const [digits, exponent] = String(n).split('e')
    const [whole, fraction = ''] = digits.split('.')
    return { digits: whole + fraction, scale: fraction.length - Number(exponent || 0) }
  }
  const a = decimal(value), b = decimal(previous)
  const scale = Math.max(a.scale, b.scale, 0)
  const scaled = (n: typeof a) => BigInt(n.digits + '0'.repeat(scale - n.scale))
  const delta = scaled(a) - scaled(b)
  if (!delta) return '0'
  const digits = String(delta < 0 ? -delta : delta).padStart(scale + 1, '0')
  const amount = scale ? (digits.slice(0, -scale) + '.' + digits.slice(-scale)).replace(/\.?0+$/, '') : digits
  return (delta > 0 ? '+' : '-') + (amount.length > 40 ? String(Number(amount)) : amount)
}

// Show changes only for an ordered series. Adjacent categories aren't time periods.
export function tableValues(chart: Values) {
  const high = Math.max(...chart.items.map((i) => i.value))
  const distinct = chart.items.some((x) => x.value !== high)
  return chart.items.map((item, i) => {
    return {
      ...item,
      peak: distinct && item.value === high,
      change: chart.type === 'line' && i ? difference(item.value, chart.items[i - 1].value) : '—',
    }
  })
}

export function scaleFor(items: Values['items']) {
  const numbers = items.map((i) => i.value)
  const min = Math.min(0, ...numbers),
    max = Math.max(0, ...numbers)
  const span = max - min || 1
  const zero = (0 - min) / span
  return { zero, points: numbers.map((value) => (value - min) / span) }
}
export function sourceHost(url: string) {
  if (
    !/^https:\/\/[a-z0-9.-]+(?::\d+)?(?:[/?#]|$)/i.test(url) ||
    url.length > 400 ||
    /[\s\\\x00-\x1f]/.test(url)
  )
    return ''
  try {
    const uri = new URL(url)
    return uri.protocol === 'https:' && !uri.username && !uri.password ? uri.host : ''
  } catch {
    return ''
  }
}

/** A tap is not an outgoing message receipt. Older records may have the
 * dispatch event but no separate outcome. Never infer failure from prose. */
export function messageOutcome(turn: Turn): Turn['messageOutcome'] {
  if (!turn.reported || turn.completed !== false) return
  if (turn.messageOutcome === 'unverified' || turn.messageOutcome === 'failed') return turn.messageOutcome
  if (turn.activity?.some(e => e.kind === 'submit_text' && (e.state === 'sent' || e.state === 'done')) &&
      !turn.activity.some(e => e.kind === 'message_verified' && e.state === 'done')) return 'unverified'
}

/** Retry starts the original task again. Even a stale button from a
 * previous setup attempt must not replay a possible message submission. */
export function canRetryTask(turn: Turn): boolean {
  return !!turn.retryTask && !!turn.reported && !turn.completed && !turn.messageOutcome &&
    !turn.activity?.some(e => e.kind === 'compose_text' || e.kind === 'submit_text' || e.kind === 'message_verified')
}

/** A failed attempt stays visible in the timeline after recovery. Only a
 * final native result with all requested steps verified supersedes it. */
export function incompleteTask(turn: Turn, events: ToolEvent[]): boolean {
  if (turn.error || turn.completed === false) return true
  if (turn.reported && turn.checklist?.some(goal => goal.state !== 'done')) return true
  if (turn.reported && turn.completed === true) return false
  return events.some(event =>
    event.state === 'failed' ||
    (event.state === 'empty' && event.kind !== 'personal_search' && event.kind !== 'app_search'),
  )
}

export type ActivityRow = { event: ToolEvent; index: number }

// Use the same detail indices as the native voice overlay while preserving
// every individual action for the phone timeline. Each live frame is a
// snapshot, not a delta to append to the previous render.
export function phoneActivity(turn: Turn, live?: Progress, stage?: ToolEvent[]) {
  if (turn.reported || (live?.record && live.record !== (turn.recordId || turn.task))) live = undefined
  const entries: ToolEvent[] = []
  const ids = new Map<string, number>()
  const append = (event: ToolEvent) => {
    if (!event || typeof event.kind !== 'string' || !event.kind ||
        typeof event.state !== 'string' || !Object.hasOwn(labels.states, event.state)) return
    const id = typeof event.id === 'string' && event.id.length <= 96 ? event.id : ''
    const at = id ? ids.get(id) : undefined
    if (at !== undefined) {
      if (entries[at].state === 'running' || event.state !== 'running') entries[at] = event
      return
    }
    if (id) ids.set(id, entries.length)
    entries.push(event)
  }
  const base = live?.activity?.length ? live.activity : turn.activity
  if (Array.isArray(base)) base.slice(-40).forEach(append)
  if (!turn.reported && turn.task && Array.isArray(stage)) stage.slice(-40).forEach(append)
  const rawCalls = live?.calls ?? turn.calls
  const calls = Array.isArray(rawCalls) ? rawCalls.slice(0, 32) : []
  for (const call of calls) {
    // SDK tool names represent invoked reads and proposals. They must never
    // stand in for a native action or its verification receipt.
    if (!['phone_status', 'read_document', 'read_observations', 'draft_file', 'prepare_action', 'prepare_phone_task'].includes(call)) continue
    if (
      (call === 'phone_status' && entries.some((e) => e.kind === 'status')) ||
      (call === 'read_document' && entries.some((e) => e.kind === 'document'))
    )
      continue
    const draft = call === 'draft_file',
      proposal = call === 'prepare_action' || call === 'prepare_phone_task'
    entries.push({
      kind:
        call === 'read_document' &&
        entries.some((e) => ['status', 'search', 'screen_text', 'screen_image', 'screen_system', 'screen_ocr', 'screen_vision'].includes(e.kind))
          ? 'review'
          : call,
      target: call === 'read_document' ? turn.file : undefined,
      state: live ? 'running' : turn.error ? 'failed' : draft || proposal ? 'ready' : 'done',
    })
  }
  // A task token alone is not proof of an action or a successful result.
  const out: ToolEvent[] = []
  const rows: ActivityRow[] = []
  const aliases: Record<string, string> = labels.aliases
  for (const raw of entries) {
    const alias = Object.prototype.hasOwnProperty.call(aliases, raw.kind)
      ? { ...raw, kind: aliases[raw.kind] }
      : raw
    const entry = turn.privateResult ? { ...alias, target: undefined, queries: undefined, links: undefined } : alias
    const prev = out.at(-1)
    if (
      prev &&
      ['tap', 'scroll', 'type', 'click', 'find_contact', 'open_chat'].includes(entry.kind) &&
      prev.kind === entry.kind &&
      prev.state === entry.state &&
      prev.target === entry.target &&
      (entry.kind !== 'type' || prev.queries?.join('\n') === entry.queries?.join('\n'))
    )
      prev.count = (prev.count || 1) + (entry.count || 1)
    else out.push({ ...entry })
    rows.push({ event: entry, index: out.length - 1 })
  }
  return { rows, receipts: out }
}

export function receipts(turn: Turn, live?: Progress): ToolEvent[] {
  return phoneActivity(turn, live).receipts
}

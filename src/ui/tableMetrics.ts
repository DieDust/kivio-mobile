import type { Values } from './phoneVisual'

// Ordinary Markdown works without a second model pass. A column is plottable
// only if every row has an explicit finite scalar and exactly the same unit.
const scalar =
  /^([￥¥$€£]?)([+-]?(?:(?:[1-9]\d{0,2}(?:,\d{3})+)|(?:0|[1-9]\d*))(?:\.\d{1,8})?)[ \u00a0]*([%\u2030\u00b0\u2103\u4e00-\u9fffA-Za-z²³]{0,8})$/
const beforeCurrency = /^([+-])([￥¥$€£])(?=\d)/
const plain = (s: string) =>
  s
    .trim()
    .replace(/^\*\*([^*\n]+)\*\*$/, '$1')
    .trim()
const short = (s: string) =>
  s.length > 0 && s.length <= 40 && !/[<>\x00-\x1f\x7f\u202a-\u202e\u2066-\u2069\x60*[\]]|:\/\/|www\./i.test(s)

// Match TableMetrics.kt. A trailing annotation can describe a methodology
// ("estimate", "同比") rather than a unit. Keep unknown text in the title.
const suffix = /^([^()（）]+?)[ \t]*(?:\(([^()（）]{1,12})\)|（([^()（）]{1,12})）)$/
const unitPattern = /^(?:[%‰￥¥$€£℃]|°[CF]|USD|CNY|EUR|GBP|JPY|[kMGTP]?i?B|[kcm]?m[²³]?|[km]?g|ms|s|min|h|[mM]?L|[kMG]?Wh|[亿万]?元|[亿万]?人|次|件|个|杯|台|套|份|小时|分钟|天|秒|公里|千克|克|米)(?:\/(?:[smh]|人|杯|次|件|小时|天|月|年))?$/
function headerUnit(title: string) {
  const match = suffix.exec(title)
  const unit = (match?.[2] ?? match?.[3] ?? '').trim()
  return unitPattern.test(unit) ? unit : ''
}

// Only join consecutive, valid calendar buckets. An equally spaced line
// would hide gaps and imply a time order for unrelated categories.
function period(text: string, axis: string) {
  if (/^[1-9]\d{3}年$/.test(text) || (/^[1-9]\d{3}$/.test(text) && /^(年|年份|年度|year)$/i.test(axis)))
    return { kind: 'year', index: Number(text.slice(0, 4)) }
  if (/^(0?[1-9]|1[0-2])月$/.test(text)) return { kind: 'month', index: Number(text.slice(0, -1)) }
  const match = /^([1-9]\d{3})-(\d{2})(?:-(\d{2}))?$/.exec(text)
    ?? /^([1-9]\d{3})年(\d{1,2})月(?:(\d{1,2})日)?$/.exec(text)
  if (!match) return
  const year = Number(match[1]), month = Number(match[2]), day = Number(match[3])
  if (month < 1 || month > 12) return
  if (!match[3]) return { kind: 'year-month', index: year * 12 + month }
  const date = new Date(Date.UTC(year, month - 1, day))
  if (date.getUTCMonth() === month - 1) return { kind: 'date', index: date.getTime() / 86400000 }
}

export function tableMetrics(rows: readonly (readonly string[])[]) {
  const out = new Map<number, Values>()
  const cols = rows[0]?.length ?? 0
  if (rows.length < 3 || rows.length > 11 || cols < 2 || cols > 8 || rows.some((x) => x.length !== cols))
    return out
  const labels = rows.slice(1).map((r) => plain(r[0]))
  if (!labels.every(short) || new Set(labels).size !== labels.length) return out
  const axis = plain(rows[0][0])
  const first = period(labels[0], axis)
  const ordered = first && labels.every((text, i) => {
    const next = period(text, axis)
    return next?.kind === first.kind && next.index === first.index + i
  })
  for (let j = 1; j < cols; j++) {
    const title = plain(rows[0][j])
    if (!short(title)) continue
    const items: Values['items'] = []
    let unit: string | undefined
    for (let i = 1; i < rows.length; i++) {
      const cell = plain(rows[i][j])
      if (cell.length > 38) break
      const m = scalar.exec(cell.replace(beforeCurrency, '$2$1'))
      if (!m || (m[1] && m[3])) break
      const suffix = m[1] || m[3]
      if (unit !== undefined && suffix !== unit) break
      unit = suffix
      const number = m[2].replace(/,/g, '')
      const v = Number(number)
      if (!Number.isFinite(v) || Math.abs(v) > Number.MAX_SAFE_INTEGER || number.replace(/\D/g, '').length > 15)
        break
      items.push({ label: labels[i - 1], value: v })
    }
    if (items.length !== labels.length) continue
    const declared = headerUnit(title)
    if (unit && declared && unit.replace('￥', '¥') !== declared.replace('￥', '¥')) continue
    out.set(j, { type: ordered ? 'line' : 'bar', title, unit: unit || declared, items })
  }
  return out
}

function measureCellDisplayUnits(raw: string): number {
  let text = raw.trim()
  if (!text) return 0
  if (text.includes('](')) {
    text = text.replace(/!?\[([^\]\n]*)\]\([^)\n]*\)/g, '$1')
  }
  let units = 0
  for (let i = 0; i < text.length; i++) {
    const ch = text.charCodeAt(i)
    // Skip common inline markdown markers (`*`, `~`, `` ` ``) from visual width estimate
    if (ch === 42 || ch === 126 || ch === 96) continue
    units += ch > 0x024f ? 1.85 : 1
  }
  return units
}

// Keep all measured columns intact. If a long name alone pushes the chart
// button out of view, wrap that name. Wider results still scroll horizontally.
export function metricWidths(widths: readonly number[], available: number, fontScale: number) {
  if (widths.length < 2 || widths.length > 4 || !Number.isFinite(available)) return
  const room = Math.floor(available)
  const min = Math.ceil(80 * Math.max(1, fontScale))
  const rest = widths.slice(1)
  const first = room - rest.reduce((a, b) => a + b, 0)
  if (first >= widths[0]) return
  if (first >= min) return [first, ...rest]
  // Reclaim 3dp of padding on either side, leaving the actual value intact.
  if (first + rest.length * 6 >= min) return [first + rest.length * 6, ...rest.map(w => w - 6)]
  // If the full table really needs scrolling, show the name and first
  // amount together instead of clipping the middle of that amount.
  const pair = room - rest[0]
  if (pair >= min && pair < widths[0]) return [pair, ...rest]
}

// Short prose tables should wrap inside their real parent (phone, split view
// or assistant). Keep the original widths if wrapping would leave narrow strips.
export function proseWidths(widths:readonly number[], available:number, fontScale:number) {
  const n=widths.length
  const room=Math.floor(available)
  const total=widths.reduce((a,b)=>a+b,0)
  const min=Math.ceil(80*Math.max(1,fontScale))
  if(n<2 || n>4 || room<min*n || total<=room || !Number.isFinite(room))return
  const spare=room-min*n
  const weight=widths.map(w=>Math.max(1,w-min))
  const sum=weight.reduce((a,b)=>a+b,0)
  let used=0
  return weight.map((w,i)=>{
    const size=i===n-1?room-used:min+Math.floor(spare*w/sum)
    used+=size
    return size
  })
}
// Compact metrics pair their original parenthesized suffix with the label.
// Values, column indices and accessible titles stay unchanged.
export function tableLayout(
  rows: readonly (readonly string[])[],
  fontScale: number,
  metrics = tableMetrics(rows),
) {
  const compact = metrics.size > 0 && rows[0].length >= 3
  const scale = Math.max(1, fontScale)
  const columns = (rows[0] ?? []).map((raw, j) => {
    const metric = metrics.get(j)
    const original = metric?.title ?? raw
    const match = compact && metric ? suffix.exec(original) : null
    const label = match?.[1]?.trim() || original
    const detail = label === original ? '' : (match?.[2] ?? match?.[3] ?? '').trim()
    let span = measureCellDisplayUnits(label) * 1.06 * 8.5
    if (compact && metric) span = Math.max(span, measureCellDisplayUnits(detail) * 7) + 18
    for (let i = 1; i < rows.length; i++) span = Math.max(span, measureCellDisplayUnits(rows[i][j] ?? '') * 8.5)
    const rawWidth = compact ? Math.max(61, 18 + span) : Math.max(92, 28 + span)
    const width = Math.ceil(Math.min(220, rawWidth) * scale) + (!compact && metric ? 17 : 0)
    return { label, detail, width }
  })
  return { compact, columns }
}

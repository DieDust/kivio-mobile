import { chartValue, type Values } from './phoneVisual'

// The same amount must fit the full transcript, a split pane and a narrow
// voice card. Switch the entire group at once so tapping doesn't move rows.
const textWidth = (text: string, size: number) =>
  Array.from(text).reduce((n, ch) => n + (ch.charCodeAt(0) > 0x024f ? 1 : 0.62), 0) * size

export function chartFit(
  chart: Values,
  changes: readonly string[],
  width: number,
  fontScale: number,
  toggle: string,
) {
  const available = width / Math.max(1, fontScale)
  const widest = (size: number, values: readonly string[]) => Math.max(0, ...values.map(t => textWidth(t, size)))
  const raw = chart.items.map(item => String(item.value))
  const labels = chart.items.map(item => item.label)
  const amounts = raw.map(value => chartValue(value, chart.unit))
  const ordered = chart.type === 'line'
  const col = (available - (ordered ? 32 : 25)) / (ordered ? 3.35 : 2.35)
  const stack = col < 62 || widest(15, raw) > col * 1.35 ||
    (ordered && widest(14, changes) > col) || widest(14, labels) > col * 2
  return {
    stack,
    wrapBars: widest(14, amounts) + Math.min(100, widest(14, labels)) + 24 > available,
    wrapHeader: widest(23, amounts) + textWidth(toggle, 13) + 56 > available,
  }
}

// Keep the whole series in view. A small change in a large reading is still
// visible because the two labelled ticks are actual extrema. Only draw a zero
// line if zero falls inside this range. A constant series has just one tick.
export function trendRange(items: Values['items']) {
  const values = items.map(item => item.value)
  const low = Math.min(...values), high = Math.max(...values)
  const span = high - low
  return {
    low,
    high,
    zero: span && low <= 0 && high >= 0 ? -low / span : undefined,
    points: values.map(value => span ? (value - low) / span : 0.5),
  }
}

// The edge cells extend to the card edge. Every boundary is halfway
// between adjacent points, including plots with only two readings.
export function trendCells(width: number, count: number) {
  const inset = Math.min(22, width / count / 2)
  const step = (width - 2 * inset) / (count - 1)
  return Array.from({ length: count }, (_, i) => {
    const x = inset + step * i
    const left = i === 0 ? 0 : x - step / 2
    const right = i === count - 1 ? width : x + step / 2
    return { x, left, width: right - left }
  })
}

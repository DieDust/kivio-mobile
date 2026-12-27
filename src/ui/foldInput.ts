import type { fitWindow } from './adaptive'
import { graphemeBoundaries } from './textBoundaries'

type Tray = NonNullable<ReturnType<typeof fitWindow>['tray']>
export type FoldInputPlan = {
  // Both heights exclude the hinge and system chrome.
  dock: number
  bottom: number
  gap: number
  shelf: number
  width: number
  keys: 'inline' | 'row' | 'compact'
}
export type FoldReader = {
  start: () => void
  slide: (distance: number) => void
  page: (older: boolean) => void
  latest: () => void
}

/** Use the actual keyboard edge, not a guessed keyboard or half-window height.
 * A short IME can leave room below the fold. A tall one moves the same editor
 * above the IME, without allowing either pane to straddle the hinge. */
export function foldInputPlan(
  tray: Tray | undefined,
  upper: number,
  width: number,
  imeTop?: number,
  top = 0,
): FoldInputPlan | undefined {
  if (!tray || width < 270) return
  const total = upper + tray.height
  const safeEdge = total - tray.bottom
  const edge = imeTop != null && Number.isFinite(imeTop) && imeTop > top ? Math.min(safeEdge, imeTop) : safeEdge
  const gap = tray.gap + 10
  const free = edge - upper - gap
  const dock = free >= 156 ? free : 0
  // On flip-style screens a keyboard can start one key row below the crease.
  // Move the editing keys into that space, instead of taking up a line of chat.
  const shelf = !dock && width < 572 && free >= 49 ? edge - upper : 0
  const bottom = total - (dock || shelf ? edge : Math.min(upper, edge))
  return {
    dock,
    bottom,
    shelf,
    gap: dock || shelf ? gap : 0,
    width: Math.min(width, 760),
    keys: width >= 572 ? 'inline' : dock || shelf || Math.min(upper, edge) - top >= 288 ? 'row' : 'compact',
  }
}

export type Selection = { start: number; end: number }
export function foldRange(input: string, selection?: Selection) {
  const start = Math.max(0, Math.min(input.length, selection?.start ?? input.length))
  return { start, end: Math.max(start, Math.min(input.length, selection?.end ?? start)) }
}

export function foldStep(input: string, selection: Selection | undefined, delta: number) {
  const { start, end } = foldRange(input, selection)
  if (start !== end) return delta < 0 ? start : end
  const stops = graphemeBoundaries(input)
  const at = stops.findIndex((i) => i >= start)
  return stops[
    Math.min(stops.length - 1, Math.max(0, at + delta + (delta > 0 && stops[at] !== start ? -1 : 0)))
  ]
}

export function foldPaste(input: string, selection: Selection | undefined, addition: string, max: number) {
  const { start, end } = foldRange(input, selection)
  if (!addition) return
  const room = max - input.length + end - start
  if (room <= 0) return
  const insert = addition.length <= room ? addition : addition.slice(0, room).replace(/[\ud800-\udbff]$/, '')
  if (!insert) return
  return { text: input.slice(0, start) + insert + input.slice(end), caret: start + insert.length }
}

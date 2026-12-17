type Editor = {
  text: string
  wrapped: boolean
  tools: boolean
  touch: number
  lineHeight: number
  viewport: number
  occupied: number
}

export const editorPadding = 8
const inset = 12

// Keep the measuring column at the width available beside the buttons, even
// when the real field occupies its own row. Require a little room to shrink
// back, so replacing an IME candidate near the boundary won't flip the layout.
export function composerLayout({ text, wrapped, tools, touch, lineHeight, viewport, occupied }: Editor) {
  const hardBreak = /[\r\n\u2028\u2029]/.test(text)
  const multiline = !!text && (hardBreak || wrapped)
  const inlineStart = tools ? touch : inset
  const inlineEnd = tools ? 2 * touch : touch
  const available = viewport - occupied
  const minHeight = Math.max(touch, Math.ceil(lineHeight) + 2 * editorPadding)
  // Reserve at least one row for conversation context. On very short windows
  // keep a scrolling editor beside the controls, without shrinking either.
  const stacked = tools && multiline && available >= minHeight + 2 * touch
  const toolbar = stacked ? touch : 0
  // At larger type a third of the keyboard-adjusted viewport may fit only
  // one line. Keep the previous line in sight if history still has a row.
  const twoLines = 2 * lineHeight + 2 * editorPadding
  const budget = Math.min(Math.max(viewport / 3, twoLines), available - toolbar - touch)
  const lines = Math.min(6, Math.max(1, Math.floor((budget - 2 * editorPadding) / lineHeight)))
  return {
    measure: !!text && !hardBreak,
    hardBreak,
    probeStart: inlineStart,
    probeEnd: inlineEnd + (wrapped ? 6 : 0),
    stacked,
    toolbar,
    start: stacked ? inset : inlineStart,
    end: stacked ? inset : inlineEnd,
    minHeight,
    maxHeight: multiline ? Math.max(minHeight, Math.ceil(lines * lineHeight) + 2 * editorPadding) : minHeight,
  }
}

export type ComposerExpansionState = {
  height: number
  expanded: boolean
  inlineWidth: number
}

// T3 Code mobile composerTextSize hysteresis: switches from compact single-line pill to
// two-row card (full-width editor above toolbar) when text wraps or contains hard breaks,
// and holds expanded state until the draft clearly fits back inside the inline slot so
// mid-sentence edits and CJK IME candidate replacements never bounce the toolbar up and down.
export function nextComposerExpansion(
  prev: ComposerExpansionState,
  measured: { height: number; viewWidth: number },
  draft: string,
  metrics: { lineHeight: number; minMeasurableWidth: number; forceExpanded?: boolean },
): ComposerExpansionState {
  const hardBreak = /[\r\n\u2028\u2029]/.test(draft)
  if (!draft && !metrics.forceExpanded) {
    if (!prev.expanded && prev.height === metrics.lineHeight) return prev
    return { height: metrics.lineHeight, expanded: false, inlineWidth: prev.inlineWidth }
  }
  const measurable = measured.viewWidth >= metrics.minMeasurableWidth
  const multiline =
    Boolean(metrics.forceExpanded) ||
    hardBreak ||
    (measurable && measured.height > metrics.lineHeight * 1.48)
  const height = measurable ? Math.max(metrics.lineHeight, Math.ceil(measured.height)) : prev.height
  const expanded = prev.expanded
    ? Boolean(metrics.forceExpanded) ||
      (draft.length > 0 && (multiline || draft.length > 10))
    : Boolean(metrics.forceExpanded) || (draft.length > 0 && multiline)
  const inlineWidth = !prev.expanded && measurable ? measured.viewWidth : prev.inlineWidth
  if (prev.height === height && prev.expanded === expanded && prev.inlineWidth === inlineWidth) {
    return prev
  }
  return { height, expanded, inlineWidth }
}

export const COMPOSER_OUTER_INSET = 12
export const COMPOSER_EDITOR_PAD_X = 14
export const COMPOSER_TOOLBAR_HEIGHT = 36
export const COMPOSER_MAX_EDITOR_HEIGHT = 132

/**
 * Pure geometry for the unified 2-row floating composer capsule:
 * - Row 1: full-width `<TextInput>` with constant `paddingHorizontal: 14` (zero 1->2 line horizontal jump)
 * - Row 2: compact 36px action toolbar (`+`, `Model · Effort`, Mic, Send/Stop)
 * Keeps collapsed height sleek (~82–86pt) and writing width generous (~336pt on 390pt iPhone).
 */
export function unifiedComposerMetrics({
  windowWidth,
  extraPad = 0,
  viewport,
  lineHeight,
  tight = false,
}: {
  windowWidth: number
  extraPad?: number
  viewport: number
  lineHeight: number
  tight?: boolean
}) {
  const padTop = tight ? 8 : 10
  const padBottom = 4
  const minHeight = Math.max(36, Math.ceil(lineHeight) + padTop + padBottom)
  const viewportCap = Math.round((viewport || 360) * 0.34)
  const maxHeight = Math.max(minHeight, Math.min(COMPOSER_MAX_EDITOR_HEIGHT, viewportCap))
  const toolbarPadTop = tight ? 0 : 2
  const toolbarPadBottom = tight ? 4 : 6
  const borderWidth = 1
  const writingWidth = Math.max(
    0,
    windowWidth - 2 * (COMPOSER_OUTER_INSET + extraPad) - 2 * borderWidth - 2 * COMPOSER_EDITOR_PAD_X,
  )
  const collapsedCapsuleHeight =
    minHeight + COMPOSER_TOOLBAR_HEIGHT + toolbarPadTop + toolbarPadBottom + 2 * borderWidth
  return {
    padX: COMPOSER_EDITOR_PAD_X,
    padTop,
    padBottom,
    minHeight,
    maxHeight,
    toolbarHeight: COMPOSER_TOOLBAR_HEIGHT,
    toolbarPadTop,
    toolbarPadBottom,
    writingWidth,
    collapsedCapsuleHeight,
  }
}

/** Fast non-regex check for whether a draft could contain a `/`, `$`, or `@` composer token. */
export function hasComposerTokenTrigger(text: string): boolean {
  return text.includes('/') || text.includes('$') || text.includes('@')
}

/**
 * Determines whether focus or caret changes in `Composer` can possibly surface
 * a slash/mention popover or local prefix completion. When false (e.g. tapping
 * an empty input bar to open the keyboard), `onFocus` and `onSelectionChange`
 * skip React state updates completely so the entire Composer avoids re-rendering
 * on frame 0 of the keyboard animation.
 */
export function mayTriggerComposerSuggestion(text: string): boolean {
  if (!text) return false
  if (hasComposerTokenTrigger(text)) return true
  return text.length <= 96 && text.trim().length >= 3 && /^[a-zA-Z\u3400-\u9fff]/.test(text)
}

/**
 * Returns true only when a caret move can change active token detection or
 * end-of-input local completion eligibility.
 */
export function shouldTrackCaretState(
  text: string,
  prevCaret: number | undefined,
  nextCaret: number,
): boolean {
  if (hasComposerTokenTrigger(text)) {
    return nextCaret !== prevCaret
  }
  if (mayTriggerComposerSuggestion(text)) {
    return (nextCaret === text.length) !== (prevCaret === text.length)
  }
  return false
}

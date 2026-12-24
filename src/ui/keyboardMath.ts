export type KeyboardRect = {
  screenY: number
  height: number
}

/**
 * Computes the exact iOS keyboard overlap in `UIWindow` points without any async
 * `measureInWindow` round-trip (`RCTKeyboardObserver.mm` already converts `endCoordinates`
 * into the key `UIWindow`'s coordinate space).
 */
export function computeIosKeyboardOverlap(
  windowHeight: number,
  endCoordinates?: KeyboardRect | null,
): number {
  if (!endCoordinates || !Number.isFinite(windowHeight) || windowHeight <= 0) return 0
  const { screenY, height } = endCoordinates
  if (!Number.isFinite(screenY) || !Number.isFinite(height) || height <= 0) return 0

  // iOS Accessibility "Prefer Cross-Fade Transitions" reports `screenY === 0` while visible.
  if (screenY === 0 && height > 0 && height < windowHeight) {
    return Math.round(height)
  }

  const overlap = Math.round(windowHeight - screenY)
  if (overlap <= 0) return 0
  return Math.min(Math.round(windowHeight), overlap)
}

export function normalizeKeyboardDuration(rawDurationMs?: number | null): number {
  if (rawDurationMs === 0) return 0
  if (typeof rawDurationMs !== 'number' || !Number.isFinite(rawDurationMs) || rawDurationMs < 0) {
    return 250
  }
  return Math.min(420, Math.max(140, Math.round(rawDurationMs)))
}

/**
 * Resolves the target height of a bottom keyboard spacer while respecting
 * `active` screen focus, safe-area `baseInset`, and modal sheet scope isolation
 * (so opening a keyboard inside a Sheet never shifts the underlying screen, while
 * dismissing the keyboard always collapses back to `baseInset`).
 */
export function computeSpacerTargetHeight(params: {
  platform: string
  baseInset: number
  keyboardOverlap: number
  active: boolean
  inModal: boolean
  modalScopeDepth: number
  previousHeight: number
  // A measured value distinguishes an edge-to-edge window from one already
  // resized by the OS. Raw IME height alone is never enough on Android.
  androidBottom?: number
  androidTop?: number
}): number {
  const safeBase = Math.max(0, Math.round(params.baseInset))
  if (!params.active) return safeBase
  let overlap = 0
  if (params.platform === 'ios') {
    if (Number.isFinite(params.keyboardOverlap)) overlap = Math.round(params.keyboardOverlap)
  } else if (params.platform === 'android') {
    const { androidBottom: bottom, androidTop: top } = params
    if (
      typeof bottom === 'number' &&
      typeof top === 'number' &&
      Number.isFinite(bottom) &&
      Number.isFinite(top) &&
      top > 0 &&
      top < bottom
    )
      overlap = Math.round(bottom - top)
  }
  if (!params.inModal && params.modalScopeDepth > 0 && overlap > 0) {
    return Math.max(0, Math.round(params.previousHeight))
  }
  return overlap > 0 ? Math.max(safeBase, overlap) : safeBase
}

/**
 * Prevents `onLayout` on the main chat container from triggering 30 full React re-renders
 * across a 250ms keyboard animation when the composer's `tight` (<176pt) and `maxEditorHeight`
 * (capped at 148pt once viewport >= 412pt) thresholds do not change.
 */
export function shouldUpdateViewportState(
  prevViewport: number,
  nextLayoutHeight: number,
  hasInteractivePrompt: boolean,
): number | null {
  if (!Number.isFinite(nextLayoutHeight) || nextLayoutHeight <= 0) return null
  const rounded = Math.round(nextLayoutHeight)
  if (hasInteractivePrompt) {
    return Math.abs(rounded - prevViewport) >= 12 ? rounded : null
  }
  // Above 420pt, Composer's `tight` is false and `maxEditorHeight` is clamped at 148pt.
  if (prevViewport >= 420 && rounded >= 420) {
    return null
  }
  const quantized = Math.round(rounded / 24) * 24
  return quantized !== prevViewport ? quantized : null
}

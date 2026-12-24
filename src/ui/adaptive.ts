import type { WindowFold } from '../../modules/kivio-agent'

export type Divider = { panel: number; gap: number }
export type Insets = { top: number; bottom: number; left: number; right: number }

/** Never use a stale sensor event from the other rotation. A zero-width fold
 * still needs breathing room for adjacent targets in book mode. */
export function fitWindow(width: number, height: number, insets: Insets, fold: WindowFold) {
  const margin = { left: 0, right: 0, bottom: 0 }
  let divider: Divider | undefined
  let gap = 0
  if (fold.axis !== 'none') {
    const { start, end, extent, axis } = fold
    const size = axis === 'x' ? width : height
    if (Number.isFinite(extent) && Math.abs(size - extent) < 3 && start > 0 && start <= end && end < size) {
      const before = Math.floor(start) - 6
      const after = Math.ceil(end) + 6
      if (axis === 'y') {
        // The upper reading pane ends before the crease. An editable conversation
        // may reuse the lower tray for the composer when the keyboard leaves room.
        if (before - insets.top >= 224) {
          margin.bottom = height - before
          gap = after - before
        }
      } else {
        const left = before - insets.left
        const right = width - after - insets.right
        if (left >= 294 && right >= 312) divider = { panel: left, gap: after - before }
        else if (right >= left) margin.left = after
        else margin.right = width - before
      }
    }
  }
  const tray = margin.bottom ? { height: margin.bottom, gap, bottom: insets.bottom } : undefined
  return { margin, divider, tray, width: width - margin.left - margin.right, height: height - margin.bottom }
}

/** The drawer stays reachable on a cover screen. An unfolded device gets the
 * same history/project surface without moving the active text field to a new tree. */
export function historyPanel(width: number, height: number, fontScale: number, divider?: Divider) {
  if (divider) return divider.panel
  const large = fontScale > 1.25
  const minimum = large ? 816 : 736
  if (width < minimum || height < (large ? 570 : 520)) return 0
  const preferred = Math.round(width * 0.31)
  return Math.max(large ? 306 : 272, Math.min(preferred, width > 1180 ? 376 : 344))
}

/** The phone workspace already owns its navigation. Switching from a portrait
 * phone to a wide phone must never introduce the desktop navigation rail. */
export function linkedLayout(
  width: number,
  height: number,
  fontScale: number,
  paired: boolean,
  divider?: Divider,
) {
  const sidebar = paired ? historyPanel(width, height, fontScale, divider) : 0
  return { rail: 0, sidebar, gap: sidebar ? (divider?.gap ?? 0) : 0, wide: sidebar > 0 }
}

// Android can either resize the app or draw the keyboard over it.
// iOS publishes the amount of overlap. Treat a floating keyboard as
// non-obscuring and never subtract the same inset twice.
export function typingViewport(
  height: number,
  top: number,
  frame: { open: boolean; screenY?: number; height: number },
) {
  if (!frame.open) return undefined
  const edge =
    frame.screenY && frame.screenY > 0 ? Math.min(frame.screenY, height) : height - Math.max(0, frame.height)
  return Math.max(1, edge - top)
}

export function hideTypingHeader(space: number | undefined, scale: number) {
  return space != null && space < 174 + Math.min(44, Math.max(0, scale - 1) * 80)
}

// Measured in the remaining chat pane after the composer, header and banners.
// A floating IME and a tabletop display can both leave a very shallow pane.
export function welcomeLayout(room: number | undefined, fontScale: number, typing: boolean) {
  const extra = Math.max(0, fontScale - 1) * 40
  if (room == null) return typing ? 'hidden' : 'regular'
  if (room < (typing ? 66 : 111) + extra) return 'hidden'
  return room < (typing ? 137 : 228) + extra ? 'inline' : 'regular'
}

// Both the shortcut row and project suggestions stay reachable on a short
// phone. Use the measured pane, never the width behind a pinned history rail.
export function projectWelcome(pane: { width: number; height: number } | undefined, scale: number) {
  const extra = Math.min(1, Math.max(0, scale - 1))
  const compact = !!pane && pane.height < 390 + 118 * extra
  const columns = !!pane && compact && pane.width >= 634 + 114 * extra
  // A narrow card adds wrapped prompt lines and may need a second row of
  // shortcuts. Make that room before laying out the optional greeting.
  const wrapping = pane && pane.width < 350 + 102 * extra ? 60 : 0
  const greeting =
    !pane || !compact
      ? 'regular'
      : columns
        ? pane.height >= 212 + 56 * extra
          ? 'regular'
          : 'inline'
        : pane.height >= 268 + wrapping + 90 * extra
          ? 'inline'
          : 'hidden'
  return { compact, columns, greeting } as const
}

export function roleSplit(width: number, height: number, fontScale: number) {
  const extra = Math.max(0, fontScale - 1)
  return width >= 642 + 120 * extra && height >= 238 && (height < 485 || width >= 850)
}

export function isShortLandscape(width: number, height: number) {
  return width > height && height < 520
}

/** Native modals live outside the padded React view. Limit the overlay to
 * the pane that owns the control. A free-standing sheet uses the detail pane
 * or the lower half of a tabletop, if that half is usable. */
export function modalInsets(
  frame: ReturnType<typeof fitWindow>,
  safe: Insets,
  point?: { x: number; y: number },
): Insets {
  const { divider, tray, margin, width, height } = frame
  const bounds = { ...safe, left: margin.left || safe.left, right: margin.right || safe.right }
  if (divider) {
    const edge = safe.left + divider.panel
    if (point && point.x < edge + divider.gap / 2) bounds.right = width - edge
    else bounds.left = edge + divider.gap
  }
  if (tray) {
    if (point ? point.y > height : tray.height - tray.gap - tray.bottom >= 262) {
      bounds.top = height + tray.gap
      bounds.bottom = tray.bottom
    } else bounds.bottom = margin.bottom
  }
  return bounds
}

export function splitDesktop(divider: Divider, fontScale: number) {
  const rail = Math.min(divider.panel - 226, fontScale > 1.3 ? 96 : 78)
  return { rail, sidebar: divider.panel - rail, wide: true, gap: divider.gap }
}

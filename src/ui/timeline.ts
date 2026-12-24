export type Frame = { y: number; height: number }
export type Bookmark = { id: string; inside: number }

// Offsets are measured from the newest end of the inverted list. Keep a gap
// between the two thresholds so bounce and a wrapping line cannot flip modes.
export const followThreshold = 48
export function readingHistory(offset: number, reading: boolean) {
  return offset > (reading ? followThreshold : 112)
}

// Remember the point at the centre of the screen, measured from the top of
// the message itself. In an inverted list, that top is at y + height. This
// also works when a streaming message is taller than the whole viewport.
export function bookmarkAt(frames: Map<string, Frame>, offset: number, viewport: number, gap = 0) {
  const centre = offset + viewport / 2
  let near: Bookmark | undefined
  for (const [id, { y, height }] of frames) {
    if (y <= centre && y + height > centre) return { id, inside: y + height - centre }
    // On the phone a centre point can fall in the space between two turns.
    // Attach the gap to the newer one, retaining the exact distance.
    if (gap && y + height <= centre && y + height + gap >= centre)
      near = { id, inside: y + height - centre }
  }
  return near
}

export function bookmarkOffset(frame: Frame, inside: number, viewport: number) {
  return Math.max(0, frame.y + frame.height - Math.min(frame.height, inside) - viewport / 2)
}

// Phone turns are stored chronologically. Their stable key is their original
// index, while the list renders newest first. Preload six turns below the
// bookmark so the first measured window covers both sides of the centre.
export function phoneReadingStart(count: number, point?: Bookmark) {
  if (!point || !/^\d+$/.test(point.id)) return
  const row = count - Number(point.id) - 1
  if (row < 0 || row >= count || !Number.isFinite(point.inside)) return
  return { point, skip: Math.max(0, row - 6) }
}

// A bounded, process-local history. No message text, uploads or answers.
export function readingPositions() {
  const saved = new Map<string, Bookmark>()
  return {
    get: (key: string) => saved.get(key),
    save(key: string, value?: Bookmark) {
      saved.delete(key)
      if (value) saved.set(key, value)
      if (saved.size > 32) saved.delete(saved.keys().next().value!)
    },
  }
}

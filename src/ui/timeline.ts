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
export function bookmarkAt(frames: Map<string, Frame>, offset: number, viewport: number) {
  const centre = offset + viewport / 2
  for (const [id, { y, height }] of frames) {
    if (y <= centre && y + height > centre) return { id, inside: y + height - centre }
  }
}

export function bookmarkOffset(frame: Frame, inside: number, viewport: number) {
  return Math.max(0, frame.y + frame.height - Math.min(frame.height, inside) - viewport / 2)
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

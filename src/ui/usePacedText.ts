import { useCallback, useEffect, useRef, useState } from 'react'
import { useMotionActive } from './chatLoading'
import { streamFrame, StreamPacer } from './streamMotion'

/**
 * Smoothly paces live streaming assistant deltas using StreamPacer while
 * keeping historical (non-streaming) messages completely zero-overhead.
 */
export function usePacedText(content: string, streaming: boolean): string {
  const active = useMotionActive(streaming)
  const pacerRef = useRef<StreamPacer | null>(null)
  const targetRef = useRef(content)
  targetRef.current = content
  const [shown, setShown] = useState(content)
  const shownRef = useRef(shown)
  shownRef.current = shown
  const rafIdRef = useRef(0)
  const lastTickRef = useRef(0)
  const lastEmitRef = useRef(0)

  const stopLoop = useCallback(() => {
    if (rafIdRef.current) {
      cancelAnimationFrame(rafIdRef.current)
      rafIdRef.current = 0
    }
  }, [])

  // Stop & flush whenever streaming finishes, motion pauses, or component unmounts.
  useEffect(() => {
    if (!streaming || !active) {
      stopLoop()
      pacerRef.current?.flush(targetRef.current)
      pacerRef.current = null
      if (shownRef.current !== targetRef.current) {
        shownRef.current = targetRef.current
        setShown(targetRef.current)
      }
    }
    return stopLoop
  }, [streaming, active, stopLoop])

  // Drive pacing on incoming deltas without cancelling an already-running rAF loop.
  useEffect(() => {
    if (!streaming || !active) return
    if (!pacerRef.current) {
      // If opening a thread already mid-stream, start from the already-present buffer
      // so we only pace newly arriving chunks instead of replaying old text.
      pacerRef.current = new StreamPacer(content.length, {
        minCharsPerSecond: 80,
        maxLagSeconds: 0.18,
        rateTauSeconds: 0.32,
      })
      if (shownRef.current !== content) {
        shownRef.current = content
        setShown(content)
      }
      return
    }
    if (!content.startsWith(shownRef.current)) {
      stopLoop()
      const snapped = pacerRef.current.flush(content)
      shownRef.current = snapped
      setShown(snapped)
      return
    }
    if (pacerRef.current.caughtUp(content)) {
      if (shownRef.current !== content) {
        shownRef.current = content
        setShown(content)
      }
      return
    }
    if (rafIdRef.current !== 0) return

    lastTickRef.current = Date.now()
    lastEmitRef.current = 0
    const step = () => {
      rafIdRef.current = 0
      const pacer = pacerRef.current
      if (!pacer) return
      const now = Date.now()
      const target = targetRef.current
      if (now - lastEmitRef.current >= 30 || pacer.caughtUp(target)) {
        const dt = Math.max(0.008, (now - lastTickRef.current) / 1000)
        lastTickRef.current = now
        lastEmitRef.current = now
        const next = streamFrame(pacer.advance(target, dt), target)
        if (shownRef.current !== next) {
          shownRef.current = next
          setShown(next)
        }
      }
      if (!pacer.caughtUp(targetRef.current)) {
        rafIdRef.current = requestAnimationFrame(step)
      }
    }
    rafIdRef.current = requestAnimationFrame(step)
  }, [content, streaming, active, stopLoop])

  return streaming && active ? streamFrame(shown, content) : content
}

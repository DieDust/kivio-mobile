import {
  useCallback,
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type ComponentProps,
} from 'react'
import { FlatList, View, type FlatListProps } from 'react-native'
import { useFocusEffect } from '@react-navigation/native'
import type { Message } from '../core/types'
import {
  bookmarkAt,
  bookmarkOffset,
  readingHistory,
  readingPositions,
  type Bookmark,
  type Frame,
} from './timeline'

const positions = readingPositions()
type CellProps = ComponentProps<NonNullable<FlatListProps<Message>['CellRendererComponent']>>

// FlatList already measures these wrappers. Reuse those layout events instead
// of measuring every row from JS whenever the user scrolls.
export function useTimeline(
  messages: Message[],
  scope: string,
  anchor: string | undefined,
  mayResume: boolean,
  loading: boolean,
) {
  const ref = useRef<FlatList<Message>>(null)
  const offset = useRef(0)
  const viewport = useRef(0)
  const frames = useRef(new Map<string, Frame>())
  const latest = useRef(messages)
  const moving = useRef(false)
  const returning = useRef(false)
  const point = useRef<Bookmark | undefined>(undefined)
  const [resume] = useState(() => (mayResume ? positions.get(scope) : undefined))
  const target = anchor || (mayResume ? resume?.id : undefined)
  const located = useRef(false)
  const resumeId = useCallback(() => (!located.current ? resume?.id : undefined), [resume])
  const attempts = useRef(0)
  const timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined)
  const [missed, miss] = useState(false)
  const [highlight, show] = useState(false)
  const [settling, setSettling] = useState(() => Boolean(target))
  const history = useRef(false)
  const [mark, setMark] = useState<{ id?: string; size: number }>()
  const exists = useMemo(() => !!target && messages.some((m) => m.id === target), [target, messages])
  useLayoutEffect(() => {
    latest.current = messages
  }, [messages])
  const stop = useCallback(() => clearTimeout(timer.current), [])

  // Safety fallback so anchor/bookmark settling can never keep the list hidden.
  useEffect(() => {
    if (!settling) return
    if (!target || located.current || (!loading && !exists)) {
      setSettling(false)
      return
    }
    const fallback = setTimeout(() => setSettling(false), exists && !loading ? 320 : 650)
    return () => clearTimeout(fallback)
  }, [settling, target, loading, exists])

  // Resolve the stable id again on every attempt. A reply can arrive between
  // the approximate jump and the first measurement of a virtualized target.
  const jump = useCallback(() => {
    const list = ref.current
    if (!target || !list) return
    const index = latest.current.findIndex((m) => m.id === target)
    if (index < 0) return
    const frame = frames.current.get(target)
    const height = viewport.current
    if (frame && height > 0) {
      located.current = true
      const inside = anchor ? Math.min(frame.height, height) / 2 : resume!.inside
      list.scrollToOffset({ offset: bookmarkOffset(frame, inside, height), animated: false })
      setSettling(false)
      if (anchor) show(true)
      return
    }
    if (++attempts.current > 6) {
      setSettling(false)
      miss(true)
      return
    }
    list.scrollToIndex({ index, viewPosition: 0.5, animated: false })
    timer.current = setTimeout(jump, 160)
  }, [target, anchor, resume])
  useFocusEffect(
    useCallback(() => {
      if (!exists || loading || located.current) return
      attempts.current = 0
      timer.current = setTimeout(jump, 60)
      return stop
    }, [exists, loading, jump, stop]),
  )
  useEffect(() => {
    if (!highlight) return
    const timeout = setTimeout(() => show(false), 4200)
    return () => clearTimeout(timeout)
  }, [highlight])
  function failed({ index, averageItemLength }: { index: number; averageItemLength: number }) {
    ref.current?.scrollToOffset({ offset: index * Math.max(40, averageItemLength), animated: false })
  }

  const Cell = useMemo(
    () =>
      function TimelineCell({ item, onLayout, style, children, onFocusCapture }: CellProps) {
        const id = item.id
        useLayoutEffect(
          () => () => {
            frames.current.delete(id)
          },
          [id],
        )
        return (
          <View
            style={style}
            onFocusCapture={onFocusCapture}
            onLayout={(event) => {
              onLayout?.(event)
              const frame = event.nativeEvent.layout
              const previous = frames.current.get(id)
              frames.current.set(id, frame)
              const current = point.current
              // Native scroll anchoring handles insertions *before* a cell. In
              // an inverted list, growth inside the very same reply also moves text.
              if (
                current &&
                current.id === id &&
                previous &&
                frame.height !== previous.height &&
                !moving.current &&
                history.current &&
                viewport.current > 0 &&
                item.role === 'assistant' &&
                latest.current[0]?.id === id
              ) {
                const y = bookmarkOffset(frame, current.inside, viewport.current)
                if (Math.abs(offset.current - y) > 1)
                  ref.current?.scrollToOffset({ offset: y, animated: false })
              }
            }}
          >
            {children}
          </View>
        )
      },
    [],
  )

  function drag() {
    located.current = true
    returning.current = false
    moving.current = true
    setSettling(false)
    if (missed) miss(false)
    stop()
  }
  function retry() {
    miss(false)
    attempts.current = 0
    jump()
  }
  function scroll(y: number, height: number) {
    if (height <= 0) return
    viewport.current = height
    offset.current = y
    const next = readingHistory(y, history.current)
    // An animated jump may emit many intermediate offsets. Do not turn one
    // of them into a new bookmark or let a streaming layout stop the jump.
    if (returning.current && next) return
    returning.current = false
    if (next !== history.current) {
      history.current = next
      setMark(next ? { id: messages[0]?.id, size: messages[0]?.content.length || 0 } : undefined)
    }
    point.current = next ? bookmarkAt(frames.current, y, height) : undefined
    if (mayResume && located.current && (point.current || !next)) positions.save(scope, point.current)
  }
  function jumpLatest(animated: boolean) {
    stop()
    miss(false)
    setSettling(false)
    located.current = true
    returning.current = true
    point.current = undefined
    if (mayResume) positions.save(scope)
    ref.current?.scrollToOffset({ offset: 0, animated })
  }
  return {
    ref,
    offset,
    viewport,
    moving,
    mark,
    Cell,
    scroll,
    drag,
    failed,
    retry,
    jumpLatest,
    missed,
    highlight,
    exists,
    settling,
    // Only the initial read can request a history window. Future refreshes
    // must not send the reader back after they have scrolled away.
    resumeId,
  }
}

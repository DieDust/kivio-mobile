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
  bookmarkOffset,
  readingHistory,
  type Frame,
} from './timeline'

type CellProps = ComponentProps<NonNullable<FlatListProps<Message>['CellRendererComponent']>>

// Inverted timeline controller:
// - Normal conversation opens render immediately at offset = 0 (latest message) on frame 1
//   with zero opacity-0 blanking and zero unexpected teleporting into old scroll history.
// - Explicit deep-link anchors (`anchor` from notifications / search) scroll smoothly once
//   measured and briefly highlight the target message.
// - Avoids JS `onLayout -> scrollToOffset` loops so JS never fights React Native's native
//   C++ `maintainVisibleContentPosition` during 25fps streaming growth.
export function useTimeline(
  messages: Message[],
  _scope: string,
  anchor: string | undefined,
  _mayResume: boolean,
  loading: boolean,
) {
  const ref = useRef<FlatList<Message>>(null)
  const offset = useRef(0)
  const viewport = useRef(0)
  const frames = useRef(new Map<string, Frame>())
  const latest = useRef(messages)
  const moving = useRef(false)
  const returning = useRef(false)
  const target = anchor
  const located = useRef(!target)
  const resumeId = useCallback((): string | undefined => undefined, [])
  const attempts = useRef(0)
  const timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined)
  const [missed, miss] = useState(false)
  const [highlight, show] = useState(false)
  const history = useRef(false)
  const [mark, setMark] = useState<{ id?: string; size: number }>()
  const exists = useMemo(() => !!target && messages.some((m) => m.id === target), [target, messages])

  const prevAnchorRef = useRef(anchor)
  if (prevAnchorRef.current !== anchor) {
    prevAnchorRef.current = anchor
    located.current = !anchor
    attempts.current = 0
  }

  latest.current = messages

  const stop = useCallback(() => clearTimeout(timer.current), [])

  const jump = useCallback(() => {
    const list = ref.current
    if (!target || !list) return
    const index = latest.current.findIndex((m) => m.id === target)
    if (index < 0) return
    const frame = frames.current.get(target)
    const height = viewport.current
    if (frame && height > 0) {
      located.current = true
      const inside = Math.min(frame.height, height) / 2
      list.scrollToOffset({ offset: bookmarkOffset(frame, inside, height), animated: false })
      show(true)
      return
    }
    if (++attempts.current > 6) {
      miss(true)
      return
    }
    list.scrollToIndex({ index, viewPosition: 0.5, animated: false })
    timer.current = setTimeout(jump, 140)
  }, [target])

  useFocusEffect(
    useCallback(() => {
      if (!target || !exists || loading || located.current) return
      attempts.current = 0
      timer.current = setTimeout(jump, 48)
      return stop
    }, [target, exists, loading, jump, stop]),
  )

  useEffect(() => {
    if (!highlight) return
    const timeout = setTimeout(() => show(false), 4200)
    return () => clearTimeout(timeout)
  }, [highlight])

  const failed = useCallback(
    ({ index, averageItemLength }: { index: number; averageItemLength: number }) => {
      ref.current?.scrollToOffset({ offset: index * Math.max(48, averageItemLength), animated: false })
    },
    [],
  )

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
              frames.current.set(id, event.nativeEvent.layout)
            }}
          >
            {children}
          </View>
        )
      },
    [],
  )

  const drag = useCallback(() => {
    located.current = true
    returning.current = false
    moving.current = true
    miss((prev) => (prev ? false : prev))
    stop()
  }, [stop])

  const retry = useCallback(() => {
    miss(false)
    attempts.current = 0
    jump()
  }, [jump])

  const scroll = useCallback((y: number, height: number) => {
    if (height <= 0) return
    viewport.current = height
    offset.current = y
    const next = readingHistory(y, history.current)
    if (returning.current && next) return
    returning.current = false
    if (next !== history.current) {
      history.current = next
      const top = latest.current[0]
      setMark(next ? { id: top?.id, size: top?.content.length || 0 } : undefined)
    }
  }, [])

  const jumpLatest = useCallback(
    (animated: boolean) => {
      stop()
      miss(false)
      located.current = true
      returning.current = true
      history.current = false
      setMark(undefined)
      ref.current?.scrollToOffset({ offset: 0, animated })
    },
    [stop],
  )

  const cellRenderer = target ? Cell : undefined
  return useMemo(
    () => ({
      ref,
      offset,
      viewport,
      moving,
      mark,
      Cell: cellRenderer,
      scroll,
      drag,
      failed,
      retry,
      jumpLatest,
      missed,
      highlight,
      exists,
      settling: false,
      resumeId,
    }),
    [mark, cellRenderer, scroll, drag, failed, retry, jumpLatest, missed, highlight, exists, resumeId],
  )
}

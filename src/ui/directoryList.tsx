import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import { FlatList, Platform, View, type FlatListProps, type NativeScrollEvent, type NativeSyntheticEvent } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'
import { useKit, useLayoutMetrics, useTabReselect } from './kit'

type Anchor = { key: string; inset: number }
type Props<T> = FlatListProps<T> & {
  data: T[]
  keyExtractor: (item: T, index: number) => string
  section?: number
  filter?: string
  reselectTab?: string
}

const MAINTAIN_VISIBLE = { minIndexForVisible: 0, autoscrollToTopThreshold: 24 } as const

// Keep only a key and an intra-row offset per unfiltered section. Search never
// overwrites the reading position, and inactive sections keep no native rows.
export function DirectoryList<T>({ section = 0, filter = '', ...props }: Props<T>) {
  const [anchors] = useState(() => new Map<number, Anchor>())
  return (
    <Window
      {...props}
      key={section + (filter ? '-search' : '')}
      anchors={anchors}
      section={section}
      filter={filter}
    />
  )
}

function Window<T>({
  anchors,
  section = 0,
  filter,
  reselectTab,
  contentContainerStyle,
  ...props
}: Props<T> & { anchors: Map<number, Anchor> }) {
  const { reduceMotion } = useKit()
  const { rail } = useLayoutMetrics()
  const insets = useSafeAreaInsets()
  const list = useRef<FlatList<T>>(null)
  useTabReselect(reselectTab || '', () => {
    if (!reselectTab) return
    anchors.delete(section)
    list.current?.scrollToOffset({ offset: 0, animated: !reduceMotion })
  })
  const frames = useRef(new Map<string, { y: number; height: number }>())
  const [start] = useState(() => {
    const anchor = !filter && anchors.get(section)
    if (!anchor) return
    const index = props.data.findIndex((item, i) => props.keyExtractor(item, i) === anchor.key)
    if (index >= 0) return { ...anchor, index }
  })
  const pending = useRef(start)
  const previous = useRef(filter)
  useLayoutEffect(() => {
    if (previous.current !== filter) list.current?.scrollToOffset({ offset: 0, animated: false })
    previous.current = filter
  }, [filter])
  const Cell = useMemo<NonNullable<FlatListProps<T>['CellRendererComponent']>>(
    () =>
      function Cell({ cellKey, style, onFocusCapture, onLayout, children }) {
        const onLayoutRef = useRef(onLayout)
        onLayoutRef.current = onLayout
        useEffect(
          () => () => {
            frames.current.delete(cellKey)
          },
          [cellKey],
        )
        const handleLayout = useCallback(
          (event: Parameters<NonNullable<typeof onLayout>>[0]) => {
            onLayoutRef.current?.(event)
            const frame = event.nativeEvent.layout
            frames.current.set(cellKey, frame)
            if (pending.current?.key !== cellKey) return
            // Native text size and row heights may have changed since leaving.
            requestAnimationFrame(() => {
              const current = frames.current.get(cellKey)
              const anchor = pending.current
              if (!current || !anchor) return
              pending.current = undefined
              const offset = current.y + Math.min(anchor.inset, Math.max(0, current.height - 1))
              list.current?.scrollToOffset({ offset, animated: false })
            })
          },
          [cellKey],
        )
        return (
          <View style={style} onFocusCapture={onFocusCapture} onLayout={handleLayout}>
            {children}
          </View>
        )
      },
    [],
  )
  const isEmptyCenter = !props.data.length && !props.ListHeaderComponent
  const baseContentStyle = useMemo(
    () => ({
      paddingBottom: (rail ? 28 : 112) + insets.bottom,
      flexGrow: 1,
      justifyContent: isEmptyCenter ? ('center' as const) : undefined,
    }),
    [rail, insets.bottom, isEmptyCenter],
  )
  const resolvedContentStyle = useMemo(
    () => (contentContainerStyle ? [baseContentStyle, contentContainerStyle] : baseContentStyle),
    [baseContentStyle, contentContainerStyle],
  )
  const handleScrollToIndexFailed = useCallback(
    ({ averageItemLength, index }: { averageItemLength: number; index: number }) => {
      if (pending.current && averageItemLength > 0)
        list.current?.scrollToOffset({ offset: index * averageItemLength, animated: false })
    },
    [],
  )
  const handleScrollBeginDrag = useCallback(() => {
    pending.current = undefined
  }, [])
  const handleScroll = useCallback(
    (event: NativeSyntheticEvent<NativeScrollEvent>) => {
      if (pending.current) return
      const y = event.nativeEvent.contentOffset.y
      if (y <= 0) {
        anchors.delete(section)
        return
      }
      for (const [key, frame] of frames.current) {
        if (frame.y <= y && y < frame.y + frame.height) {
          anchors.set(section, { key, inset: y - frame.y })
          break
        }
      }
    },
    [anchors, section],
  )
  return (
    <FlatList<T>
      ref={list}
      initialNumToRender={12}
      maxToRenderPerBatch={8}
      windowSize={7}
      directionalLockEnabled
      keyboardShouldPersistTaps="handled"
      keyboardDismissMode={Platform.OS === 'ios' ? 'interactive' : 'on-drag'}
      contentInsetAdjustmentBehavior="never"
      automaticallyAdjustKeyboardInsets={false}
      {...props}
      contentContainerStyle={resolvedContentStyle}
      initialScrollIndex={start?.index}
      onScrollToIndexFailed={handleScrollToIndexFailed}
      maintainVisibleContentPosition={filter ? undefined : MAINTAIN_VISIBLE}
      CellRendererComponent={filter ? undefined : Cell}
      onScrollBeginDrag={handleScrollBeginDrag}
      scrollEventThrottle={120}
      onScroll={filter ? undefined : handleScroll}
    />
  )
}

import { corners } from './corners'
import { mobileEditor, queueLayout } from './chatLayout'
import { MotionPress as Pressable } from './phoneMotion'
import React, { useEffect, useRef, useState } from 'react'
import { Animated, Easing, ScrollView, Text, View, useWindowDimensions } from 'react-native'
import { ArrowUp, CornerUpLeft, ListOrdered, Pencil, X } from 'lucide-react-native'
import { useKit } from './kit'

export type PendingLine = { id: string; text: string; priority?: boolean; held?: boolean }
export type PendingChoice = 'remove' | 'edit' | 'promote' | 'send'
const row = { flexDirection: 'row', alignItems: 'center' } as const

/** Keep the departing row around for the exit transition. The actual
 * delivery state is owned by the runtime, never by the animation. */
function Line({
  item,
  layout,
  order,
  hidden,
  running,
  locked,
  guiding,
  onPress,
  done,
}: {
  item: PendingLine
  layout: ReturnType<typeof queueLayout>
  order: number
  hidden: boolean
  running: boolean
  locked: boolean
  guiding: boolean
  onPress: (op: PendingChoice, item: PendingLine) => void
  done: (key: string) => void
}) {
  const { c, t, reduceMotion } = useKit()
  const [open, toggle] = useState(false)
  const shift = useRef(new Animated.Value(0)).current
  const previous = useRef<{ order: number; top: number } | undefined>(undefined)
  useEffect(() => () => shift.stopAnimation(), [shift])
  // Reordering is different from inserting/removing a line. Animate from
  // the actual previous position so expanded text and larger fonts work too.
  // Don't animate a sibling's per-frame height changes a second time.
  function place(top: number) {
    const old = previous.current
    previous.current = { order, top }
    if (!old || old.order === order || hidden || reduceMotion || Math.abs(old.top - top) < 2) return
    shift.setValue(Math.min(144, Math.max(-144, old.top - top)))
    Animated.timing(shift, {
      toValue: 0,
      duration: 240,
      easing: Easing.out(Easing.cubic),
      useNativeDriver: false,
    }).start()
  }
  const progress = useRef(new Animated.Value(reduceMotion ? 1 : 0)).current
  const { rowHeight, single, compactAction } = layout
  const [natural, measure] = useState(rowHeight)
  const reveal = useRef(new Animated.Value(rowHeight)).current
  const [detail, show] = useState(false)
  useEffect(() => {
    if (open) show(true)
    const animation = Animated.timing(reveal, {
      toValue: open ? Math.max(rowHeight, natural) : rowHeight,
      duration: reduceMotion ? 0 : open ? 180 : 120,
      easing: Easing.out(Easing.cubic),
      useNativeDriver: false,
    })
    animation.start(({ finished }) => {
      if (finished && !open) show(false)
    })
    return () => animation.stop()
  }, [open, natural, reveal, reduceMotion, rowHeight])
  const callback = useRef(done)
  callback.current = done
  useEffect(() => {
    const animation = Animated.timing(progress, {
      toValue: hidden ? 0 : 1,
      duration: reduceMotion ? 0 : hidden ? 120 : 170,
      easing: Easing.out(Easing.cubic),
      useNativeDriver: false,
    })
    animation.start(({ finished }) => {
      if (finished && hidden) callback.current(item.id)
    })
    return () => animation.stop()
  }, [progress, hidden, reduceMotion, item.id])
  const first = !item.held && item.priority && running
  const action = item.held
    ? t('编辑草稿', 'Edit draft')
    : first
      ? t('下一条', 'Next')
      : running
        ? t('引导', 'Guide')
        : t('发送', 'Send')
  const Glyph = item.held ? Pencil : running ? CornerUpLeft : ArrowUp
  const mute = locked || hidden || guiding
  return (
    <Animated.View
      pointerEvents={hidden ? 'none' : 'auto'}
      accessibilityElementsHidden={hidden}
      importantForAccessibility={hidden ? 'no-hide-descendants' : 'auto'}
      onLayout={(event) => place(event.nativeEvent.layout.y)}
      style={{
        zIndex: first ? 1 : 0,
        overflow: 'hidden',
        opacity: progress,
        maxHeight: Animated.multiply(progress, reveal),
        transform: [
          {
            translateY: Animated.add(
              shift,
              progress.interpolate({ inputRange: [0, 1], outputRange: [hidden ? -3 : 4, 0] }),
            ),
          },
        ],
      }}
    >
      <View
        onLayout={(e) => measure(Math.ceil(e.nativeEvent.layout.height))}
        style={[
          row,
          {
            minHeight: rowHeight,
            flexShrink: 0,
            paddingLeft: 12,
            gap: 2,
            backgroundColor: first ? c.surface : c.card,
          },
        ]}
      >
        <Pressable
          disabled={mute}
          accessibilityRole="button"
          accessibilityLabel={single
            ? (running ? t('排队中，', 'Queued, ') : t('待发送，', 'Pending, ')) + item.text
            : item.text}
          accessibilityState={{ expanded: open, disabled: mute }}
          accessibilityHint={t('点按展开，长按编辑', 'Tap to expand, hold to edit')}
          onPress={() => toggle((v) => !v)}
          onLongPress={() => onPress('edit', item)}
          style={[row, { flex: 1, gap: 7, paddingVertical: 8, minHeight: rowHeight }]}
        >
          {single && <ListOrdered size={16} color={c.muted} />}
          <Text numberOfLines={detail ? 8 : 1} style={{ flex: 1, color: c.text, fontSize: 14, lineHeight: 20 }}>
            {item.text}
          </Text>
        </Pressable>
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={(guiding ? t('引导中', 'Guiding') : action) + ' ' + item.text}
          disabled={mute || first}
          accessibilityState={{ disabled: !!(mute || first) }}
          onPress={() => onPress(item.held ? 'edit' : running ? 'promote' : 'send', item)}
          style={({ pressed }) => [row, { minHeight: mobileEditor.target, minWidth: mobileEditor.target,
            maxWidth: '44%', justifyContent: 'center', opacity: pressed ? 0.62 : 1 }]}
        >
          <View
            style={[
              row,
              { flexShrink: 1, gap: 3, paddingHorizontal: compactAction ? 8 : 10, paddingVertical: 6,
                borderRadius: corners.field, backgroundColor: c.soft },
            ]}
          >
            {!compactAction && <Glyph size={14} color={c.accent} />}
            <Text numberOfLines={1} style={{ flexShrink: 1, fontSize: 13, fontWeight: '600', color: c.accent }}>
              {guiding ? t('引导中', 'Guiding') : action}
            </Text>
          </View>
        </Pressable>
        <Pressable
          disabled={mute}
          accessibilityRole="button"
          accessibilityLabel={t('从队列移除', 'Remove from queue') + ' ' + item.text}
          onPress={() => onPress('remove', item)}
          style={{ height: mobileEditor.target, width: mobileEditor.target, alignItems: 'center', justifyContent: 'center' }}
        >
          <X size={17} color={c.muted} />
        </Pressable>
      </View>
    </Animated.View>
  )
}

const none: PendingLine[] = []
export function PendingMessages({
  lines = none,
  running,
  locked,
  guiding,
  onPress,
}: {
  lines?: PendingLine[]
  running: boolean
  locked: boolean
  guiding?: string
  onPress: (op: PendingChoice, item: PendingLine) => void
}) {
  const { t, c, reduceMotion } = useKit()
  const expansion = useRef(new Animated.Value(1)).current
  const [rows, save] = useState(lines)
  const [folded, fold] = useState(false)
  const { width, fontScale } = useWindowDimensions()
  const layout = queueLayout(lines.length || rows.length, folded, width, fontScale)
  const disclosure = useRef(new Animated.Value(layout.single ? 0 : 1)).current
  useEffect(() => {
    const motion = Animated.timing(disclosure, {
      toValue: layout.single ? 0 : 1,
      duration: reduceMotion || !rows.length ? 0 : 135,
      easing: Easing.out(Easing.cubic),
      useNativeDriver: false,
    })
    motion.start()
    return () => motion.stop()
  }, [layout.single, disclosure, reduceMotion, !!rows.length])
  const [content, resize] = useState(152)
  const header = useRef(new Animated.Value(reduceMotion && lines.length ? 1 : 0)).current
  const hasLines = lines.length > 0
  const [headerHeight, measureHeader] = useState<number>(mobileEditor.target)
  useEffect(() => {
    if (!hasLines && !rows.length) return
    const animation = Animated.timing(header, {
      toValue: hasLines ? 1 : 0,
      duration: reduceMotion ? 0 : hasLines ? 190 : 125,
      easing: Easing.out(Easing.cubic),
      useNativeDriver: false,
    })
    animation.start()
    return () => animation.stop()
  }, [hasLines, header, reduceMotion, !!rows.length])
  useEffect(() => {
    const motion = Animated.timing(expansion, {
      toValue: folded ? 0 : 1,
      duration: reduceMotion ? 0 : folded ? 150 : 220,
      easing: Easing.out(Easing.cubic),
      useNativeDriver: false,
    })
    motion.start()
    return () => motion.stop()
  }, [folded, reduceMotion, expansion])
  const visible = useRef(lines)
  visible.current = lines
  useEffect(() => {
    save((old) => {
      const next = [...lines]
      old.forEach((item, index) => {
        if (!next.some((x) => x.id === item.id)) next.splice(index, 0, item)
      })
      return next.length === old.length &&
        next.every(
          (v, i) =>
            v.id === old[i].id &&
            v.text === old[i].text &&
            v.priority === old[i].priority &&
            v.held === old[i].held,
        )
        ? old
        : next
    })
  }, [lines])
  useEffect(() => {
    if (!rows.length) fold(false)
  }, [rows.length])
  if (!rows.length) return null
  return (
    <Animated.View
      pointerEvents={hasLines ? 'auto' : 'none'}
      accessibilityElementsHidden={!hasLines}
      importantForAccessibility={hasLines ? 'auto' : 'no-hide-descendants'}
      style={{
        opacity: header,
        backgroundColor: c.card,
        borderWidth: 1,
        borderColor: c.border,
        borderRadius: corners.card,
        marginHorizontal: 14,
        marginTop: 4,
        marginBottom: 1,
        overflow: 'hidden',
      }}
    >
      <Animated.View
        pointerEvents={layout.single ? 'none' : 'auto'}
        accessibilityElementsHidden={layout.single}
        importantForAccessibility={layout.single ? 'no-hide-descendants' : 'auto'}
        style={{ maxHeight: Animated.multiply(Animated.multiply(header, disclosure), headerHeight),
          opacity: disclosure, overflow: 'hidden' }}
      >
        <Pressable
          onLayout={(event) => measureHeader(Math.max(mobileEditor.target, Math.ceil(event.nativeEvent.layout.height)))}
          accessibilityRole="button"
          accessibilityState={{ expanded: !folded }}
          onPress={() => fold((v) => !v)}
          style={[row, { gap: 6, minHeight: mobileEditor.target, flexShrink: 0, paddingLeft: 13, paddingRight: 16 }]}
        >
          <ListOrdered size={15} color={c.muted} />
          <Text style={{ fontSize: 12, fontWeight: '600', color: c.muted, flex: 1 }}>
            {running ? t('排队中', 'Queued') : t('待发送', 'Pending')} · {lines.length || rows.length}
          </Text>
          <Text style={{ fontSize: 12, color: c.muted }}>
            {folded ? t('展开', 'Expand') : t('收起', 'Collapse')}
          </Text>
        </Pressable>
      </Animated.View>
      <Animated.View
        pointerEvents={folded ? 'none' : 'auto'}
        style={{
          maxHeight: expansion.interpolate({
            inputRange: [0, 1],
            outputRange: [0, folded ? Math.max(1, content) : 152],
          }),
          opacity: expansion,
          overflow: 'hidden',
        }}
      >
        <ScrollView
          nestedScrollEnabled
          keyboardShouldPersistTaps="handled"
          onContentSizeChange={(_, h) => {
            if (!folded && h > 0) resize(Math.min(152, Math.ceil(h)))
          }}
          style={{ maxHeight: 152 }}
          accessibilityElementsHidden={folded}
          importantForAccessibility={folded ? 'no-hide-descendants' : 'auto'}
        >
          {rows.map((item, order) => (
            <Line
              key={item.id}
              order={order}
              item={item}
              layout={layout}
              running={running}
              locked={locked}
              guiding={guiding === item.id}
              hidden={!lines.some((x) => x.id === item.id)}
              onPress={onPress}
              done={(key) => {
                if (!visible.current.some((x) => x.id === key)) save((old) => old.filter((x) => x.id !== key))
              }}
            />
          ))}
        </ScrollView>
      </Animated.View>
    </Animated.View>
  )
}

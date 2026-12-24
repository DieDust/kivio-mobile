import { corners } from './corners'
import React, { useEffect, useRef } from 'react'
import { Animated, Easing, PanResponder, StyleSheet, Text, View } from 'react-native'
import {
  ArrowDown,
  ArrowDownToLine,
  ArrowUp,
  ChevronLeft,
  ChevronRight,
  ClipboardPaste,
  Keyboard,
  KeyboardOff,
  Mic,
  Square,
  TextSelect,
  type LucideIcon,
} from 'lucide-react-native'
import { useKit } from './kit'
import { ChatPaper } from './chatWelcome'
import { MotionPress } from './pressMotion'
import type { FoldReader } from './foldInput'

type Action = { icon: LucideIcon; label: string; run: () => void; disabled?: boolean }
type Reader = React.RefObject<FoldReader | null>

function Tile({
  action: { icon: Icon, label, run, disabled },
  short = false,
  inline = false,
}: {
  action: Action
  short?: boolean
  inline?: boolean
}) {
  const { c } = useKit()
  return (
    <MotionPress
      accessibilityRole="button"
      accessibilityLabel={label}
      accessibilityState={{ disabled: !!disabled }}
      disabled={disabled}
      onPress={run}
      style={[
        s.tile,
        short ? s.key : s.full,
        inline && s.horizontal,
        { backgroundColor: short ? 'transparent' : c.card, opacity: disabled ? 0.32 : 1 },
      ]}
    >
      <Icon size={short ? 19 : 21} strokeWidth={1.8} color={short ? c.text : c.accent} />
      {!short && (
        <Text
          numberOfLines={1}
          adjustsFontSizeToFit
          minimumFontScale={0.78}
          style={[s.label, { color: c.text }]}
        >
          {label}
        </Text>
      )}
    </MotionPress>
  )
}

/** Hardware keyboard users keep a stationary editing surface. With a large
 * software keyboard these controls travel with the text field. */
export function EditKeys({
  side,
  text,
  move,
  select,
  paste,
  close,
}: {
  side: 'before' | 'after' | 'both' | 'compact'
  text: boolean
  move: (step: number) => void
  select: () => void
  paste: () => void
  close: () => void
}) {
  const { c, t } = useKit()
  const menu: Action[] = [
    { icon: ClipboardPaste, label: t('粘贴', 'Paste'), run: paste },
    { icon: TextSelect, label: t('全选', 'Select all'), run: select, disabled: !text },
    { icon: ChevronLeft, label: t('光标左移', 'Move cursor left'), run: () => move(-1), disabled: !text },
    { icon: ChevronRight, label: t('光标右移', 'Move cursor right'), run: () => move(1), disabled: !text },
    { icon: KeyboardOff, label: t('收起键盘', 'Hide keyboard'), run: close },
  ]
  const keys =
    side === 'before'
      ? menu.slice(0, 2)
      : side === 'after'
        ? menu.slice(2)
        : side === 'compact'
          ? menu.slice(-1)
          : menu
  return (
    <View style={[s.keys, { backgroundColor: c.hover }, side === 'both' && s.wide]}>
      {keys.map((action) => (
        <Tile short key={action.label} action={action} />
      ))}
    </View>
  )
}

function Pad({
  reader,
  summary,
  recording,
  voice,
  edit,
  blocked,
}: {
  reader?: Reader
  summary: boolean
  recording: boolean
  voice: () => void
  edit: () => void
  blocked: boolean
}) {
  const { c, t, reduceMotion } = useKit()
  const press = useRef(new Animated.Value(0)).current
  const travel = useRef(new Animated.Value(0)).current
  const response = React.useMemo(
    () =>
      PanResponder.create({
        onMoveShouldSetPanResponder: (_, g) =>
          !!reader?.current && Math.abs(g.dy) > 5 && Math.abs(g.dy) > Math.abs(g.dx),
        onPanResponderGrant: () => {
          reader?.current?.start()
          if (!reduceMotion) press.setValue(1)
        },
        onPanResponderMove: (_, g) => {
          reader?.current?.slide(g.dy * 2.4)
          if (!reduceMotion) travel.setValue(Math.tanh(g.dy / 75) * 12)
        },
        onPanResponderRelease: () => reset(),
        onPanResponderTerminate: () => reset(),
      }),
    [reader, reduceMotion, press, travel],
  )
  function reset() {
    Animated.parallel(
      [press, travel].map((value) =>
        Animated.timing(value, {
          toValue: 0,
          duration: reduceMotion ? 0 : 175,
          easing: Easing.out(Easing.cubic),
          useNativeDriver: true,
        }),
      ),
    ).start()
  }
  const listening = recording
  const Icon = listening ? Square : blocked ? Keyboard : Mic
  const label = listening
    ? t('结束听写', 'Stop dictation')
    : blocked
      ? t('键盘输入', 'Type a message')
      : t('语音输入', 'Dictate')
  return (
    <View style={[s.pad, { backgroundColor: c.soft }]}>
      <ChatPaper />
      {reader && !listening ? (
        <>
          <View
            style={s.sensor}
            {...response.panHandlers}
            accessible={true}
            accessibilityRole="adjustable"
            accessibilityLabel={t('滚动对话', 'Scroll conversation')}
            accessibilityActions={[{ name: 'increment' }, { name: 'decrement' }]}
            onAccessibilityAction={(e) => reader.current?.page(e.nativeEvent.actionName === 'decrement')}
          >
            <Animated.View
              style={[
                s.grip,
                {
                  transform: [{ translateY: travel }],
                  opacity: press.interpolate({ inputRange: [0, 1], outputRange: [0.76, 1] }),
                },
              ]}
            >
              <ArrowUp size={18} color={c.accent} />
              <Text numberOfLines={1} adjustsFontSizeToFit style={[s.label, { color: c.accent }]}>
                {t('滑动浏览对话', 'Swipe to scroll')}
              </Text>
              <ArrowDown size={18} color={c.accent} />
            </Animated.View>
          </View>
          {!summary && (
            <View style={[s.keys, { backgroundColor: c.card, marginBottom: 10 }]}>
              <Tile
                short
                action={{ icon: ArrowUp, label: t('上一屏', 'Page up'), run: () => reader.current?.page(true) }}
              />
              <Tile
                short
                action={{
                  icon: ArrowDown,
                  label: t('下一屏', 'Page down'),
                  run: () => reader.current?.page(false),
                }}
              />
              <Tile
                short
                action={{
                  icon: ArrowDownToLine,
                  label: t('回到最新', 'Jump to latest'),
                  run: () => reader.current?.latest(),
                }}
              />
            </View>
          )}
        </>
      ) : (
        <MotionPress
          style={s.primary}
          accessibilityRole="button"
          accessibilityLabel={label}
          onPress={blocked && !listening ? edit : voice}
        >
          <View style={[s.disk, { backgroundColor: listening ? c.danger : c.accent }]}>
            <Icon color={c.onAccent} size={24} strokeWidth={1.8} />
          </View>
          <Text style={[s.title, { color: c.text }]} numberOfLines={1}>
            {label}
          </Text>
        </MotionPress>
      )}
    </View>
  )
}

export type FoldTools = {
  reader?: Reader
  tools: Action[]
  paste: () => void
  voice: () => void
  edit: () => void
  blocked: boolean
  recording: boolean
}
export function FoldControls({ area, width, tools, ...rest }: FoldTools & { area: number; width: number }) {
  const { t, reduceMotion } = useKit()
  const [progress] = React.useState(() => new Animated.Value(reduceMotion ? 1 : 0))
  useEffect(() => {
    const a = Animated.timing(progress, {
      toValue: 1,
      duration: reduceMotion ? 0 : 205,
      easing: Easing.out(Easing.cubic),
      useNativeDriver: true,
    })
    a.start()
    return () => a.stop()
  }, [progress, reduceMotion])
  const short = area < 166
  const compact = area < 104
  const small = width < 500
  const actions = [{ icon: ClipboardPaste, label: t('粘贴', 'Paste'), run: rest.paste }, ...tools].slice(0, 4)
  return (
    <Animated.View
      style={[
        s.tools,
        {
          opacity: progress,
          transform: [{ translateY: progress.interpolate({ inputRange: [0, 1], outputRange: [8, 0] }) }],
        },
      ]}
    >
      {area >= 104 && <Pad {...rest} summary={short} />}
      <View style={[s.grid, compact && s.rail]}>
        {(compact ? [actions] : [actions.slice(0, 2), actions.slice(2)]).map((group, i) => (
          <View style={[s.line, compact && s.rail]} key={i}>
            {group.map((action) => (
              <Tile
                key={action.label}
                action={action}
                short={compact || (short && small)}
                inline={!small && (short || width >= 694)}
              />
            ))}
          </View>
        ))}
      </View>
    </Animated.View>
  )
}
const s = StyleSheet.create({
  horizontal: { flexDirection: 'row', gap: 9 },
  tools: {
    flex: 1,
    flexDirection: 'row',
    marginHorizontal: 12,
    marginVertical: 'auto',
    paddingVertical: 9,
    gap: 10,
    maxHeight: 241,
  },
  pad: { flex: 1.12, borderRadius: corners.sheet, overflow: 'hidden', alignItems: 'center', justifyContent: 'center' },
  grid: { flex: 1, gap: 9, justifyContent: 'center' },
  line: { flex: 1, flexDirection: 'row', gap: 9, maxHeight: 107 },
  rail: { alignItems: 'center', justifyContent: 'space-evenly', gap: 1 },
  tile: { alignItems: 'center', justifyContent: 'center', gap: 6, minWidth: 0 },
  full: { flex: 1, borderRadius: corners.card, paddingHorizontal: 5, maxHeight: 107 },
  key: { width: 42, height: 44 },
  keys: { flexDirection: 'row', alignItems: 'center', borderRadius: corners.pill, paddingHorizontal: 3, minHeight: 44 },
  wide: { alignSelf: 'center', marginBottom: 5, justifyContent: 'space-around', width: '86%', maxWidth: 380 },
  sensor: { flex: 1, width: '100%', justifyContent: 'center' },
  disk: { height: 50, width: 50, borderRadius: corners.pill, alignItems: 'center', justifyContent: 'center' },
  primary: { height: '100%', width: '100%', alignItems: 'center', justifyContent: 'center', gap: 7 },
  grip: { alignItems: 'center', justifyContent: 'center', gap: 5 },
  title: { fontSize: 16, fontWeight: '600' },
  label: { fontSize: 14, fontWeight: '500', flexShrink: 1 },
})

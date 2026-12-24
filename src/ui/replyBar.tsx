import { corners } from './corners'
import { chatFrame } from './chatLayout'
import React, { useEffect, useRef, useState } from 'react'
import {
  Animated,
  PanResponder,
  Platform,
  ScrollView,
  StyleSheet,
  Text,
  View,
  useWindowDimensions,
} from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'
import {
  Check,
  Copy,
  CornerUpLeft,
  MessageSquareQuote,
  ScanText,
  Smartphone,
  Ellipsis,
  FileText,
  GitFork,
  GripHorizontal,
  Minus,
  Monitor,
  Plus,
  RefreshCw,
  Share2,
  SlidersHorizontal,
  Trash2,
  Volume2,
  Gauge,
} from 'lucide-react-native'
import type { Turn } from '../../modules/kivio-agent'
import type { ReplyUsage } from '../core/types'
import {
  Segments,
  Sheet,
  Button,
  RevealMotion,
  useKit,
  animateLayout,
  useModalRoom,
  type Translate,
} from './kit'
import { AnchorPopup, MotionPress } from './phoneMotion'
import type { AnchorRect } from './popupPlacement'
import {
  replyActions,
  replyRoom,
  replyTarget,
  replyStats,
  desktopStats,
  computerKeys,
  relocateReply,
  appleReplyKeys,
  type ReplyKey,
  type ReplyLayout,
} from './replyStats'

const row = { flexDirection: 'row', alignItems: 'center' } as const
const desktopCell = 27
const platformActions = Platform.OS === 'ios' ? appleReplyKeys : undefined
export function replyLabels(t: Translate) {
  return {
    copy: [Copy, t('复制', 'Copy')],
    quote: [MessageSquareQuote, t('引用追问', 'Quote into input')],
    selectText: [ScanText, t('选择文字', 'Select text')],
    toPhone: [Smartphone, t('带回手机', 'Continue on phone')],
    speak: [Volume2, t('朗读', 'Read aloud')],
    regenerate: [RefreshCw, t('重新生成', 'Regenerate')],
    deleteTurn: [Trash2, t('删除这轮对话', 'Delete this turn')],
    branch: [GitFork, t('从这里分支', 'Branch from here')],
    repeat: [CornerUpLeft, t('编辑问题', 'Edit question')],
    save: [FileText, t('另存为文件', 'Save as file')],
    share: [Share2, t('分享', 'Share')],
    handoff: [Monitor, t('交给电脑', 'Send to computer')],
  } as const
}
type Keys = 'main' | 'extra'

function OrderRow({
  action,
  part,
  keys,
  move,
  reorder,
  step,
  drag,
  setDrag,
}: {
  action: ReplyKey
  part: Keys
  keys: ReplyKey[]
  move: () => void
  reorder: (position: number) => void
  step: number
  drag?: { from: number; to: number }
  setDrag: (value?: { from: number; to: number }) => void
}) {
  const { c, t, feedback, reduceMotion } = useKit()
  const [Glyph, label] = replyLabels(t)[action]
  const i = keys.indexOf(action)
  const add = part === 'extra'
  const active = drag?.from === i
  const offset = useRef(new Animated.Value(0)).current
  const scale = useRef(new Animated.Value(1)).current
  const lastPosition = useRef(i)
  const shift =
    drag && i !== drag.from ? (i > drag.from && i <= drag.to ? -1 : i < drag.from && i >= drag.to ? 1 : 0) : 0
  React.useLayoutEffect(() => {
    if (!active) {
      if (!drag || reduceMotion) offset.setValue(shift * step)
      else
        Animated.spring(offset, {
          toValue: shift * step,
          stiffness: 510,
          damping: 37,
          mass: 0.65,
          useNativeDriver: true,
        }).start()
    }
    if (!reduceMotion)
      Animated.spring(scale, {
        toValue: active ? 1.024 : 1,
        stiffness: 495,
        damping: 33,
        mass: 0.6,
        useNativeDriver: true,
      }).start()
  }, [active, shift, !!drag, reduceMotion, step, scale, offset])
  // A highlight change re-renders the row during a drag. Keep the same
  // responder, and measure from the screen rather than the moving handle.
  const origin = useRef(0)
  const handler = React.useMemo(
    () =>
      PanResponder.create({
        onStartShouldSetPanResponder: () => keys.length > 1,
        onPanResponderTerminationRequest: () => false,
        onPanResponderGrant: (e) => {
          origin.current = e.nativeEvent.pageY
          feedback('select')
          lastPosition.current = i
          setDrag({ from: i, to: i })
        },
        onPanResponderMove: (e) => {
          const delta = Math.max(
            -i * step,
            Math.min((keys.length - i - 1) * step, e.nativeEvent.pageY - origin.current),
          )
          const at = i + Math.round(delta / step)
          offset.setValue(delta)
          if (at !== lastPosition.current) {
            feedback('select')
            lastPosition.current = at
            setDrag({ from: i, to: at })
          }
        },
        onPanResponderRelease: (e) => {
          const end = i + Math.round((e.nativeEvent.pageY - origin.current) / step)
          const position = Number.isFinite(end)
            ? Math.max(0, Math.min(keys.length - 1, end))
            : lastPosition.current
          offset.setValue(0)
          setDrag(undefined)
          if (position !== i) reorder(position)
        },
        onPanResponderTerminate: () => {
          offset.setValue(0)
          setDrag(undefined)
        },
      }),
    [i, keys, step, feedback, offset, setDrag],
  )
  const Toggle = add ? Plus : Minus
  return (
    <Animated.View
      style={[
        row,
        {
          height: step,
          paddingLeft: 2,
          paddingRight: 4,
          zIndex: active ? 3 : 0,
          transform: [{ translateY: offset }, { scale }],
          borderRadius: corners.field,
          backgroundColor: active ? c.card : 'transparent',
          boxShadow: active ? '0 4px 12px -4px ' + c.shadowStrong : undefined,
        },
      ]}
    >
      <MotionPress
        accessibilityRole="button"
        accessibilityLabel={
          (add ? t('移到外面', 'Show in toolbar') : t('移入更多', 'Move to More')) + ' · ' + label
        }
        onPress={move}
        style={({ pressed }) => [
          row,
          {
            flex: 1,
            height: step - 2,
            borderRadius: corners.inset,
            gap: 12,
            paddingLeft: 9,
            backgroundColor: pressed ? c.hover : 'transparent',
          },
        ]}
      >
        <View
          style={{
            width: 22,
            height: 22,
            borderRadius: corners.pill,
            alignItems: 'center',
            justifyContent: 'center',
            backgroundColor: add ? c.soft : c.hover,
          }}
        >
          <Toggle size={14} color={add ? c.accent : c.secondary} strokeWidth={2.4} />
        </View>
        <Glyph size={17} color={c.text} strokeWidth={1.75} />
        <Text numberOfLines={1} style={{ flex: 1, fontSize: 15, color: c.text }}>
          {label}
        </Text>
      </MotionPress>
      {keys.length > 1 && (
        <View
          {...handler.panHandlers}
          style={{ width: 48, height: step, alignItems: 'center', justifyContent: 'center' }}
          accessible
          accessibilityRole="adjustable"
          accessibilityLabel={t('调整顺序', 'Reorder') + ' · ' + label}
          accessibilityValue={{ min: 1, max: keys.length, now: i + 1 }}
          accessibilityHint={t('上下拖动排序', 'Drag up or down to reorder')}
          accessibilityActions={[
            { name: 'increment', label: t('下移', 'Move down') },
            { name: 'decrement', label: t('上移', 'Move up') },
          ]}
          onAccessibilityAction={(e) => reorder(i + (e.nativeEvent.actionName === 'increment' ? 1 : -1))}
        >
          <GripHorizontal size={19} color={active ? c.accent : c.muted} />
        </View>
      )}
    </Animated.View>
  )
}

function OrderBlock({
  part,
  layout,
  onChange,
}: {
  part: Keys
  layout: ReplyLayout
  onChange: (v: ReplyLayout) => void
}) {
  const { t, c, feedback, reduceMotion } = useKit()
  const [drag, move] = useState<{ from: number; to: number }>()
  const { fontScale } = useWindowDimensions()
  const step = Math.ceil(Math.max(46, 29 * fontScale + 12))
  const keys = layout[part],
    main = part === 'main'
  return (
    <View style={{ gap: 6, marginTop: 14 }}>
      <Text style={{ marginHorizontal: 6, fontSize: 13, fontWeight: '500', color: c.secondary }}>
        {main ? t('回复下方', 'Under replies') : t('更多操作', 'More actions')}
      </Text>
      <View style={{ padding: 4, borderRadius: corners.card, backgroundColor: c.surface }}>
        {keys.length ? (
          keys.map((action) => (
            <OrderRow
              key={action}
              {...{ action, part, keys, drag, step }}
              setDrag={move}
              move={() => {
                feedback('select')
                animateLayout(reduceMotion)
                onChange(relocateReply(layout, action, main ? 'extra' : 'main'))
              }}
              reorder={(at) => onChange(relocateReply(layout, action, part, at))}
            />
          ))
        ) : (
          <Text style={{ fontSize: 14, color: c.secondary, padding: 12 }}>
            {main
              ? t('点下方的加号添加操作', 'Tap + below to add an action')
              : t('只保留编辑入口', 'Only the editor will appear here')}
          </Text>
        )}
      </View>
    </View>
  )
}

export function ReplyEditor({
  close,
  desktop: initial = false,
  switchable = false,
}: {
  close: () => void
  desktop?: boolean
  switchable?: boolean
}) {
  const { c, t, settings, change, feedback, reduceMotion } = useKit()
  const [desktop, switchTo] = useState(initial)
  const [local, localSet] = useState(() => replyActions(platformActions, settings.replyLayout))
  const [remote, remoteSet] = useState(() =>
    replyActions(computerKeys, settings.computerReplyLayout, computerKeys.length, true),
  )
  const [draft, set] = desktop ? ([remote, remoteSet] as const) : ([local, localSet] as const)
  const items = replyLabels(t)
  const restore = () => {
    animateLayout(reduceMotion)
    set(
      desktop
        ? replyActions(computerKeys, undefined, computerKeys.length, true)
        : replyActions(platformActions),
    )
    feedback('select')
  }
  const { paneHeight, fontScale } = useModalRoom()
  const sticky = paneHeight >= 395 && fontScale <= 1.85
  const picker = switchable ? (
    <View style={{ paddingHorizontal: 18, paddingTop: 12, paddingBottom: 4 }}>
      <Segments
        variant="pill"
        noMargin
        items={[t('手机', 'Phone'), t('电脑', 'Computer')]}
        index={desktop ? 1 : 0}
        onChange={(index) => switchTo(index === 1)}
      />
    </View>
  ) : undefined
  const done = (dismiss: () => void) => {
    change(
      switchable
        ? { replyLayout: local, computerReplyLayout: remote }
        : desktop
          ? { computerReplyLayout: remote }
          : { replyLayout: local },
    )
    feedback('confirm')
    dismiss()
  }
  return (
    <Sheet
      title={
        desktop && !switchable
          ? t('电脑回复操作', 'Computer reply actions')
          : t('编辑回复操作', 'Edit reply actions')
      }
      close={close}
      tall={switchable ? Math.max(684, Math.round(615 * Math.min(1.45, fontScale))) : false}
      pinned={sticky ? picker : undefined}
      pageKey={desktop ? 'computer' : 'phone'}
      footer={(dismiss) => (
        <View
          style={[
            row,
            {
              paddingHorizontal: 20,
              gap: 18,
              paddingTop: 8,
              paddingBottom: 12,
              justifyContent: 'space-between',
            },
          ]}
        >
          <MotionPress accessibilityRole="button" onPress={restore} style={[row, { minHeight: 44 }]}>
            <Text style={{ color: c.secondary, fontSize: 15 }}>{t('恢复默认', 'Reset')}</Text>
          </MotionPress>
          <View style={{ minWidth: 115 }}>
            <Button label={t('完成', 'Done')} onPress={() => done(dismiss)} />
          </View>
        </View>
      )}
    >
      {!sticky && picker}
      <RevealMotion reduce={reduceMotion} animate={switchable} offset={4} duration={160}>
        <View style={{ paddingHorizontal: 18, paddingTop: switchable ? 3 : 12 }}>
          <View style={[row, { flexWrap: 'wrap', justifyContent: 'center', minHeight: 38 }]}>
            {draft.main.map((key) => {
              const [Icon] = items[key]
              return (
                <View
                  key={key}
                  style={{ width: desktop ? desktopCell : replyTarget, height: 36, justifyContent: 'center', alignItems: 'center' }}
                >
                  <Icon size={16} color={c.text} strokeWidth={1.8} />
                </View>
              )
            })}
            <Ellipsis size={17} color={c.text} style={{ marginHorizontal: 5 }} />
          </View>
          <Text style={{ fontSize: 12.5, color: c.secondary, textAlign: 'center', marginTop: 2 }}>
            {t('点按收起或添加，拖动右侧手柄排序', 'Tap to show or hide. Drag the handles to reorder.')}
          </Text>
          <OrderBlock part="main" layout={draft} onChange={set} />
          <OrderBlock part="extra" layout={draft} onChange={set} />
        </View>
      </RevealMotion>
    </Sheet>
  )
}

type ToolbarProps = {
  turn: Pick<Turn, 'duration' | 'performance' | 'prompt' | 'originalPrompt' | 'recordId'>
  desktop?: boolean
  usage?: ReplyUsage
  actions?: readonly string[]
  busy: boolean
  click: (key: string, text: string) => void
  result: string
}
export function ReplyBar({ turn, actions, busy, click, result, desktop = false, usage }: ToolbarProps) {
  const { t, c, settings, feedback } = useKit()
  const { width, height, fontScale } = useWindowDimensions()
  const insets = useSafeAreaInsets()
  const [barWidth, measureBar] = useState(0)
  const available = barWidth || Math.max(0, width - insets.left - insets.right - 40)
  const stats = desktop ? desktopStats(usage) : replyStats(turn.duration, turn.performance)
  const room = replyRoom(available, fontScale, stats)
  const { main, extra } = replyActions(
    actions,
    desktop ? settings.computerReplyLayout : settings.replyLayout,
    desktop ? Math.max(0, Math.floor(available / desktopCell) - 1) : room.slots,
    desktop,
  )
  const items = replyLabels(t)
  const [panel, set] = useState<{ kind: 'more' | 'stats'; rect: AnchorRect }>()
  const [editing, edit] = useState(false)
  const [copied, mark] = useState(false)
  const timeout = useRef<ReturnType<typeof setTimeout> | undefined>(undefined)
  const dot = useRef<React.ComponentRef<typeof View>>(null)
  const speed = useRef<React.ComponentRef<typeof View>>(null)
  const ticket = useRef(0)
  useEffect(() => {
    set(undefined)
    mark(false)
    return () => {
      ticket.current++
      clearTimeout(timeout.current)
    }
  }, [width, height, turn.recordId, busy])
  const show = (kind: 'more' | 'stats') => {
    const button = kind === 'more' ? dot : speed
    const key = ++ticket.current
    button.current?.measureInWindow((x, y, w, h) => {
      if (!w || !h || key !== ticket.current) return
      feedback('select')
      set({ kind, rect: { x, y, width: w, height: h } })
    })
  }
  const run = (key: ReplyKey) => {
    if (key === 'copy') {
      clearTimeout(timeout.current)
      mark(true)
      timeout.current = setTimeout(() => mark(false), 1300)
    }
    feedback('select')
    click(key, key === 'repeat' ? turn.originalPrompt ?? turn.prompt : result)
  }
  const readings = [
    [stats.stream ? t('生成速度', 'Decode speed') : t('平均速度', 'Average speed'), stats.speed],
    [t('首个 token', 'First token'), stats.first],
    [t('输入 token', 'Input tokens'), stats.input],
    [t('输出 token', 'Output tokens'), stats.output],
    [
      t('共计 token', 'Total tokens'),
      ('total' in stats && stats.total) ||
        (stats.input && stats.output ? stats.input + stats.output : undefined),
    ],
    [t('模型用时', 'Model time'), stats.modelTime],
    [t('总耗时', 'Total time'), stats.time],
  ].filter(([, v]) => v)
  const title = desktop
    ? t('电脑回复', 'Computer response')
    : stats.source === 'actions'
      ? t('操作模型', 'Phone actions')
      : stats.source === 'plan'
        ? t('任务规划', 'Planning')
        : t('本次回复', 'Response')

  const details = !!(stats.output || stats.input || ('total' in stats && stats.total))
  const more = panel?.kind === 'more'
  const wrap = desktop
    ? !!stats.label && available < (main.length + 1) * desktopCell + stats.label.length * 5.8 * fontScale + 10
    : room.wrap
  const label = desktop ? stats.label : room.label(main.length)
  const target = desktop ? styles.desktopButton : styles.phoneButton
  const ink = c.secondary
  const shade = (held: boolean, on = false) => ({ backgroundColor: held || on ? c.hover : 'transparent' })
  const editLabel = t('编辑操作', 'Edit actions')
  return (
    <View
      style={[
        styles.bar,
        !desktop && { marginLeft: 0, marginTop: 2 },
        { flexDirection: wrap ? 'column' : 'row', alignItems: wrap ? 'flex-start' : 'center' },
      ]}
      onLayout={(e) => measureBar(e.nativeEvent.layout.width)}
    >
      <View style={row}>
        {main.map((key) => {
          const [Icon, label] = items[key]
          const done = copied && key === 'copy'
          const Glyph = done ? Check : Icon
          return (
            <MotionPress
              accessibilityRole="button"
              key={key}
              accessibilityLabel={label}
              disabled={busy}
              onPress={() => run(key)}
              style={({ pressed }) => [styles.button, target, shade(pressed)]}
            >
              <Glyph color={done ? c.accent : ink} size={desktop ? 15 : 17} strokeWidth={done ? 2.3 : 1.8} />
            </MotionPress>
          )
        })}
        <MotionPress
          ref={dot}
          accessibilityRole="button"
          accessibilityLabel={t('更多回复操作', 'More reply actions')}
          accessibilityState={{ expanded: more }}
          disabled={busy}
          onPress={() => show('more')}
          onLongPress={() => {
            feedback('select')
            edit(true)
          }}
          accessibilityHint={t('长按编辑操作', 'Hold to edit actions')}
          style={({ pressed }) => [styles.button, target, shade(pressed, more)]}
        >
          <Ellipsis size={desktop ? 17 : 19} color={ink} />
        </MotionPress>
      </View>
      {!!label && (
        <MotionPress
          ref={speed}
          disabled={!details}
          accessibilityRole={details ? 'button' : 'text'}
          accessibilityLabel={
            details
              ? title + ' · ' + readings.map(([key, value]) => key + ' ' + value).join(' · ')
              : stats.label
          }
          onPress={() => show('stats')}
          pressScale={0.94}
          style={({ pressed }) => [
            row,
            { minHeight: desktop ? (wrap ? 26 : 34) : replyTarget, paddingHorizontal: wrap ? 7 : 4, flexShrink: 1, borderRadius: corners.field },
            !desktop && !wrap && { marginLeft: 'auto', minWidth: replyTarget, justifyContent: 'flex-end' },
            shade(pressed, !!panel && !more),
          ]}
        >
          <Text
            numberOfLines={wrap ? 2 : 1}
            adjustsFontSizeToFit
            minimumFontScale={0.9}
            style={{ color: c.secondary, fontSize: 11.5, fontVariant: ['tabular-nums'] }}
          >
            {label}
          </Text>
        </MotionPress>
      )}
      {panel && (
        <AnchorPopup
          anchor={panel.rect}
          intent={more ? 'actions' : 'details'}
          cardWidth={
            more ? Math.min(270, 196 * Math.max(1, fontScale)) : Math.min(340, 254 * Math.max(1, fontScale))
          }
          estimatedHeight={
            more
              ? 16 + (extra.length + 1) * 44 * Math.max(fontScale, 1)
              : 58 + readings.length * 28 * Math.max(1, fontScale)
          }
          onClose={() => set(undefined)}
        >
          {(close, maxHeight) => (
            <ScrollView
              style={{ maxHeight }}
              contentContainerStyle={{ padding: 6 }}
              keyboardShouldPersistTaps="handled"
              bounces={false}
            >
              {more ? (
                <View>
                  {extra.map((key) => {
                    const [Glyph, label] = items[key]
                    const color = key === 'deleteTurn' ? c.danger : c.text
                    return (
                      <MotionPress
                        key={key}
                        accessibilityRole="menuitem"
                        accessibilityLabel={label}
                        disabled={busy}
                        onPress={() => close(() => run(key))}
                        style={({ pressed }) => [styles.choice, shade(pressed)]}
                      >
                        <Glyph color={color} size={17} strokeWidth={1.8} />
                        <Text style={{ fontSize: 14.5, color, fontWeight: '500', flex: 1 }}>{label}</Text>
                      </MotionPress>
                    )
                  })}
                  {!!extra.length && (
                    <View
                      style={{
                        height: StyleSheet.hairlineWidth,
                        backgroundColor: c.border,
                        marginHorizontal: 12,
                        marginVertical: 3,
                      }}
                    />
                  )}
                  <MotionPress
                    accessibilityLabel={editLabel}
                    accessibilityRole="menuitem"
                    onPress={() => close(() => edit(true))}
                    style={({ pressed }) => [styles.choice, shade(pressed)]}
                  >
                    <SlidersHorizontal size={17} color={c.secondary} strokeWidth={1.8} />
                    <Text style={{ fontSize: 14.5, color: c.secondary, fontWeight: '500', flex: 1 }}>
                      {editLabel}
                    </Text>
                  </MotionPress>
                </View>
              ) : (
                <View style={{ paddingHorizontal: 10, paddingVertical: 8, gap: 10 }}>
                  <View
                    style={[
                      row,
                      {
                        gap: 7,
                        paddingBottom: 9,
                        borderBottomWidth: StyleSheet.hairlineWidth,
                        borderColor: c.border,
                      },
                    ]}
                  >
                    <Gauge size={17} color={c.accent} strokeWidth={1.9} />
                    <Text style={{ fontSize: 15, color: c.text, fontWeight: '600', flex: 1 }}>{title}</Text>
                  </View>
                  {readings.map(([label, value], i) => (
                    <View
                      key={label}
                      style={[
                        row,
                        {
                          flexWrap: fontScale > 1.3 ? 'wrap' : 'nowrap',
                          gap: 5,
                          justifyContent: 'space-between',
                        },
                      ]}
                    >
                      <Text style={{ fontSize: 13, color: c.secondary, flexShrink: 1 }}>{label}</Text>
                      <Text
                        style={{
                          fontSize: 13,
                          fontVariant: ['tabular-nums'],
                          fontWeight: '500',
                          color: i === 0 ? c.accent : c.text,
                        }}
                      >
                        {value}
                      </Text>
                    </View>
                  ))}
                </View>
              )}
            </ScrollView>
          )}
        </AnchorPopup>
      )}
      {editing && <ReplyEditor desktop={desktop} close={() => edit(false)} />}
    </View>
  )
}
const styles = StyleSheet.create({
  bar: { marginLeft: -6, marginTop: chatFrame.actions, alignSelf: 'stretch' },
  desktopButton: { width: desktopCell, height: 35 },
  phoneButton: { width: replyTarget, height: replyTarget },
  button: { alignItems: 'center', justifyContent: 'center', borderRadius: corners.field },
  choice: { ...row, gap: 11, paddingHorizontal: 12, paddingVertical: 8, minHeight: 44, borderRadius: corners.inset },
})

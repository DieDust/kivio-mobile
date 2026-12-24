import { corners } from './corners'
import { MotionPress as Pressable } from './phoneMotion'
import React, { createContext, useCallback, useContext, useEffect, useRef, useState } from 'react'
import {
  Animated,
  Keyboard,
  Modal,
  Platform,
  Pressable as NativePressable,
  ScrollView,
  StyleSheet,
  Text,
  View,
} from 'react-native'
import { observeEscape } from '../system'
import { useSheetDrag } from './gestures'
import { CircleAlert, CircleHelp, Info, ShieldCheck, type LucideIcon } from 'lucide-react-native'
import { useKit, useModalRoom, useWindowMetrics } from './kit'

type Choice = { text: string; onPress?: () => void; style?: 'cancel' | 'default' | 'destructive' }
type Request = { title: string; message?: string; choices?: Choice[]; preview?: string }
type Ask = (title: string, message?: string, choices?: Choice[], preview?: string) => void
const PromptContext = createContext<Ask | undefined>(undefined)
export function usePrompt() {
  const ask = useContext(PromptContext)
  if (!ask) throw Error('PromptProvider missing')
  return ask
}

export function PromptProvider({ children }: { children: React.ReactNode }) {
  const [queue, setQueue] = useState<Array<Request & { sequence: number }>>([])
  const seq = useRef(0)
  const ask = useCallback<Ask>((title, message, choices, preview) => {
    Keyboard.dismiss()
    const sequence = ++seq.current
    setQueue((old) => old.concat({ title, message, choices, preview, sequence }))
  }, [])
  const current = queue[0]
  const used = useRef<Request | undefined>(undefined)
  useEffect(() => {
    used.current = undefined
  }, [current])
  function choose(choice?: Choice) {
    if (!current || used.current === current) return
    used.current = current
    setQueue((old) => old.filter((x) => x !== current))
    choice?.onPress?.()
  }
  return (
    <PromptContext.Provider value={ask}>
      {children}
      {!!current && <PromptLayer key={current.sequence} request={current} choose={choose} />}
    </PromptContext.Provider>
  )
}

function PromptLayer({ request, choose }: { request: Request; choose: (choice?: Choice) => void }) {
  const { c, reduceMotion, t, feedback } = useKit()
  const { paneHeight, insets, top, bottom, left, right, fontScale, paneWidth } = useModalRoom()
  const dialog =
    paneWidth >= 680 ||
    (!request.preview &&
      (request.choices?.length ?? 1) <= 2 &&
      (request.message?.length ?? 0) * fontScale < 230 &&
      paneHeight > 300)
  const [visible, show] = useState(true)
  const selection = useRef<Choice | undefined>(undefined)
  const locked = useRef(false)
  const complete = () => choose(selection.current ?? request.choices?.find((x) => x.style === 'cancel'))
  const drag = useSheetDrag(
    () => {
      if (Platform.OS === 'ios') show(false)
      else complete()
    },
    reduceMotion,
    () => feedback('select'),
    dialog,
    { windowHeight: paneHeight },
  )
  const finish = (choice?: Choice) => {
    if (locked.current || drag.closing) return
    locked.current = true
    selection.current = choice
    drag.dismiss()
  }
  const cancel = () => finish()
  useEffect(() => observeEscape(cancel))
  return (
    <Modal
      transparent
      visible={visible}
      presentationStyle="overFullScreen"
      supportedOrientations={[
        'portrait',
        'portrait-upside-down',
        'landscape',
        'landscape-left',
        'landscape-right',
      ]}
      statusBarTranslucent
      navigationBarTranslucent
      animationType="none"
      onRequestClose={cancel}
      onDismiss={Platform.OS === 'ios' ? complete : undefined}
    >
      <View
        style={{
          flex: 1,
          justifyContent: dialog ? 'center' : 'flex-end',
          paddingTop: dialog ? insets.top : top,
          paddingBottom: dialog ? insets.bottom : bottom,
          paddingLeft: dialog ? insets.left + 18 : left,
          paddingRight: dialog ? insets.right + 18 : right,
        }}
      >
        <Animated.View
          pointerEvents="none"
          style={[StyleSheet.absoluteFill, { backgroundColor: c.scrim, opacity: drag.backdropOpacity }]}
        />
        <NativePressable
          accessibilityRole="button"
          accessibilityLabel={t('关闭提示', 'Dismiss')}
          style={StyleSheet.absoluteFill}
          onPress={cancel}
        />
        <Animated.View
          accessibilityViewIsModal
          onAccessibilityEscape={cancel}
          onLayout={(e) => drag.measure(e.nativeEvent.layout.height)}
          pointerEvents={drag.closing || !visible ? 'none' : 'auto'}
          style={{
            alignSelf: 'center',
            width: '100%',
            maxWidth: dialog ? 394 : 560,
            maxHeight: Math.max(100, paneHeight - 22),
            backgroundColor: c.elevated,
            borderTopLeftRadius: dialog ? corners.dialog : corners.sheet,
            borderTopRightRadius: dialog ? corners.dialog : corners.sheet,
            borderBottomLeftRadius: dialog ? corners.dialog : 0,
            borderBottomRightRadius: dialog ? corners.dialog : 0,
            borderCurve: 'continuous',
            borderWidth: StyleSheet.hairlineWidth,
            borderColor: c.glassBorder,
            boxShadow: '0 12px 36px -8px ' + c.shadowStrong,
            overflow: 'hidden',
            paddingBottom: dialog ? 14 : (bottom ? 0 : insets.bottom) + 12,
            opacity: drag.contentOpacity,
            transform: [{ translateY: drag.translateY }, { scale: drag.scale }],
          }}
        >
          {!dialog && (
            <View {...drag.handlers} style={{ height: 25, alignItems: 'center', justifyContent: 'center' }}>
              <View
                style={{ backgroundColor: c.strong, opacity: 0.38, width: 36, height: 4, borderRadius: corners.pill }}
              />
            </View>
          )}
          <ScrollView
            keyboardShouldPersistTaps="handled"
            contentContainerStyle={{
              paddingLeft: 20 + (dialog || left ? 0 : insets.left),
              paddingRight: 20 + (dialog || right ? 0 : insets.right),
              paddingTop: dialog ? 14 : 0,
            }}
          >
            <PromptContent {...request} choose={finish} />
          </ScrollView>
        </Animated.View>
      </View>
    </Modal>
  )
}

export function PromptContent({
  title,
  message,
  preview,
  choices,
  choose,
  children,
  icon,
}: Request & {
  choose: (choice: Choice) => void
  children?: React.ReactNode
  icon?: LucideIcon
}) {
  const { c, t, feedback } = useKit()
  const danger = choices?.some((b) => b.style === 'destructive')
  const list = choices?.length ? choices : [{ text: t('知道了', 'Got it') }]
  const Symbol = icon ?? (danger ? CircleAlert : choices ? CircleHelp : Info)
  const { width, height, fontScale } = useWindowMetrics()
  const [measured, measure] = useState(0)
  const cell = ((measured || Math.min(width, 560) - 40) - (list.length - 1) * 12) / list.length - 20
  const vertical =
    list.length > 1 &&
    list.some(
      ({ text }) =>
        [...text].reduce((w, ch) => w + (ch.charCodeAt(0) < 128 ? 9.2 : 16.5), 0) * fontScale > cell,
    )
  return (
    <View
      onLayout={(event) => measure(event.nativeEvent.layout.width)}
      style={{ gap: 16, paddingTop: 6, paddingBottom: 5 }}
    >
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: 12 }}>
        <View
          style={{
            width: 43,
            height: 43,
            borderRadius: corners.field,
            backgroundColor: danger ? c.dangerSoft : c.soft,
            alignItems: 'center',
            justifyContent: 'center',
          }}
        >
          <Symbol size={24} color={danger ? c.danger : c.accent} strokeWidth={1.85} />
        </View>
        <Text
          accessibilityRole="header"
          style={{ flex: 1, fontWeight: '600', fontSize: 20, lineHeight: 28, color: c.text }}
        >
          {title}
        </Text>
      </View>
      {!!message && (
        <Text selectable style={{ fontSize: 15, lineHeight: 23, color: c.secondary }}>
          {message}
        </Text>
      )}
      {!!preview && (
        <ScrollView
          nestedScrollEnabled
          style={{ maxHeight: Math.min(252, height * 0.28), backgroundColor: c.surface, borderRadius: corners.field }}
          contentContainerStyle={{ padding: 12 }}
          showsVerticalScrollIndicator
        >
          <Text
            selectable
            style={{
              fontSize: 13,
              lineHeight: 19,
              color: c.text,
              fontFamily: Platform.OS === 'ios' ? 'Menlo' : 'monospace',
            }}
          >
            {preview}
          </Text>
        </ScrollView>
      )}
      {children}
      <View style={{ flexDirection: vertical ? 'column' : 'row', gap: 12, paddingTop: 3 }}>
        {list.map((choice, i) => {
          const primary = i === list.length - 1
          const risky = choice.style === 'destructive'
          return (
            <Pressable
              key={i}
              accessibilityRole="button"
              onPress={() => {
                feedback('select')
                choose(choice)
              }}
              style={({ pressed }) => ({
                minHeight: 49,
                ...(vertical ? {} : { flex: 1 }),
                justifyContent: 'center',
                alignItems: 'center',
                paddingVertical: 12,
                paddingHorizontal: 10,
                borderRadius: corners.pill,
                backgroundColor: risky ? c.dangerSoft : primary ? c.accent : c.hover,
                opacity: pressed ? 0.72 : 1,
              })}
            >
              <Text
                style={{
                  fontSize: 16,
                  fontWeight: '600',
                  color: risky ? c.danger : primary ? c.onAccent : c.text,
                  textAlign: 'center',
                }}
              >
                {choice.text}
              </Text>
            </Pressable>
          )
        })}
      </View>
    </View>
  )
}

export function FullAccess({ cancel, enable }: { cancel: () => void; enable: () => void }) {
  const { c, t } = useKit()
  return (
    <PromptContent
      title={t('开启完全访问？', 'Enable full access?')}
      icon={ShieldCheck}
      choices={[
        { text: t('取消', 'Cancel'), style: 'cancel', onPress: cancel },
        { text: t('开启完全访问', 'Enable full access'), onPress: enable },
      ]}
      choose={(choice) => choice.onPress?.()}
    >
      <View style={{ borderRadius: corners.card, backgroundColor: c.card, paddingHorizontal: 16 }}>
        {[
          [
            t('可以直接执行', 'Runs directly'),
            t('打开应用、设置计时器、进入日程编辑页。', 'Open apps, set timers and draft events.'),
          ],
          [
            t('仍需单独确认', 'Still needs approval'),
            t(
              '发送附件、申请系统权限和授权电脑。',
              'Send attachments, grant permissions or authorize a computer.',
            ),
          ],
        ].map(([name, description], i) => (
          <View
            key={name}
            style={{
              paddingVertical: 14,
              gap: 5,
              borderTopWidth: i ? StyleSheet.hairlineWidth : 0,
              borderColor: c.border,
            }}
          >
            <Text style={{ fontSize: 15, fontWeight: '600', color: c.text }}>{name}</Text>
            <Text style={{ fontSize: 14, color: c.muted, lineHeight: 21 }}>{description}</Text>
          </View>
        ))}
      </View>
    </PromptContent>
  )
}

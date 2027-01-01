import React, { memo, useEffect, useMemo, useRef, useState } from 'react'
import { Animated, Easing, StyleSheet, Text, View } from 'react-native'
import { Infinity as InfinityIcon, X } from 'lucide-react-native'
import Svg, { Circle } from 'react-native-svg'
import type { Chat } from '../core/types'
import { useKit, type Translate } from './kit'
import { useAppActive, useElapsed, useScreenFocused } from './motionClock'
import { MotionPress, type MenuItem } from './phoneMotion'
import {
  isPersistentCommand,
  persistentCommand,
  persistentRestriction,
  removePersistentCommand,
  type PersistentIssue,
  type PersistentPicker,
} from './persistentMode'

export function persistentHelp(issue: PersistentIssue, t: Translate) {
  switch (issue) {
    case 'multiple': return t('请先切换为单模型回复。', 'Choose a single reply model first.')
    case 'plan': return t('请先退出计划模式。', 'Leave Plan mode first.')
    case 'bot': return t('机器人对话不支持持续模式。', 'Persistent is unavailable in bot conversations.')
    default: return t('请写下要持续推进的任务。', 'Describe the task for Persistent mode.')
  }
}

// Keep the mode with the live editor. Only publish changes to the switch,
// never keystrokes, to the header and model picker.
export function usePersistentDraft(
  scope: string,
  runtime: Pick<Chat, 'agentId' | 'botId' | 'plan' | 'replyModelCount'>,
  available: boolean,
  text: string,
  edit: (next: string, immediate: boolean) => Promise<void>,
) {
  const [armed, arm] = useState<string>()
  const current = useRef({ scope, text })
  current.current = { scope, text }
  const builtin = runtime.agentId === 'builtin'
  const command = builtin && isPersistentCommand(text)
  const restriction = persistentRestriction(runtime)
  const enabled = available && builtin && !runtime.botId
  const selected = enabled && !command && !restriction && armed === scope
  useEffect(() => {
    if (!selected) arm(undefined)
  }, [selected, scope])

  const picker = useMemo<PersistentPicker | undefined>(() => {
    if (!enabled && !command) return
    return {
      scope, active: selected || command, restriction,
      toggle() {
        if (current.current.scope !== scope) return
        if (command) {
          if (isPersistentCommand(current.current.text)) void edit(removePersistentCommand(current.current.text), true)
        } else if (!restriction) arm(selected ? undefined : scope)
      },
    }
  }, [scope, command, enabled, selected, restriction, edit])

  return {
    picker, selected, command,
    onSent: () => arm(value => value === scope ? undefined : value),
    expandAlias: () => { void edit(persistentCommand, true) },
  }
}

export function persistentAction(picker: PersistentPicker | undefined, t: Translate): MenuItem | undefined {
  if (!picker) return
  return {
    icon: InfinityIcon,
    label: picker.active ? t('关闭持续模式', 'Turn off Persistent') : t('持续模式', 'Persistent'),
    detail: picker.restriction
      ? persistentHelp(picker.restriction, t)
      : t('仅本轮持续推进并复查结果，可能消耗更多 token。', 'Keep working and verify this turn. May use more tokens.'),
    disabled: !!picker.restriction && !picker.active,
    run: picker.toggle,
  }
}

export function PersistentToggle({ picker, preview }: { picker: PersistentPicker; preview?: boolean }) {
  const { c, dark, feedback, t, notice } = useKit()
  const active = preview ?? picker.active
  const action = persistentAction(picker, t)!
  return (
    <MotionPress
      accessibilityRole="switch"
      accessibilityState={{ checked: picker.active, disabled: action.disabled }}
      accessibilityLabel={t('持续模式，仅本轮', 'Persistent for this turn')}
      accessibilityHint={action.detail}
      onPress={() => {
        if (action.disabled) return notice(action.detail!)
        feedback('select')
        picker.toggle()
      }}
      style={({ pressed }) => [styles.toggle, { backgroundColor: pressed ? c.hover : 'transparent', opacity: action.disabled ? 0.45 : 1 }]}
    >
      <InfinityIcon size={21} strokeWidth={active ? 2.3 : 1.8}
        color={active ? (dark ? '#d2aafa' : '#7441bc') : c.muted} />
    </MotionPress>
  )
}

export function PersistentHint({ picker, disabled }: { picker?: PersistentPicker; disabled?: boolean }) {
  const { dark, c, t, feedback } = useKit()
  if (!picker?.active) return null
  const ink = picker.restriction ? c.warning : dark ? '#d2aafa' : '#7441bc'
  return (
    <MotionPress
      accessibilityRole="button"
      accessibilityLabel={t('关闭持续模式', 'Turn off Persistent')}
      disabled={disabled}
      onPress={() => { feedback('select'); picker.toggle() }}
      style={({ pressed }) => [styles.hint, { backgroundColor: pressed ? c.hover : dark ? '#d2aafa17' : '#7441bc0e' }]}
    >
      <InfinityIcon size={18} color={ink} strokeWidth={1.9} />
      <Text numberOfLines={2} style={[styles.label, { color: ink }]}>
        {picker.restriction ? persistentHelp(picker.restriction, t) : t('持续模式 · 仅本轮', 'Persistent · This turn only')}
      </Text>
      <X size={15} color={ink} strokeWidth={1.9} />
    </MotionPress>
  )
}

const Orbit = memo(function Orbit({ stopping }: { stopping: boolean }) {
  const { reduceMotion, dark } = useKit()
  const visible = useScreenFocused()
  const active = useAppActive()
  const [phase] = useState(() => new Animated.Value(0))
  const spin = !stopping && !reduceMotion && visible && active
  useEffect(() => {
    if (!spin) return
    const animation = Animated.loop(Animated.timing(phase, {
      toValue: 1, duration: 2400, easing: Easing.linear, useNativeDriver: true, isInteraction: false,
    }))
    animation.start()
    return () => { animation.stop(); phase.setValue(0) }
  }, [spin, phase])
  const ink = dark ? '#d2aafa' : '#7441bc'
  const tracer = dark ? '#fff6ff' : '#8541d8'
  const rotate = phase.interpolate({ inputRange: [0, 1], outputRange: ['0deg', '360deg'] })
  return (
    <View style={styles.orbit} accessible={false}>
      <View style={[styles.ring, { borderColor: ink }]} />
      {!stopping && (
        <Animated.View style={[StyleSheet.absoluteFill, { transform: [{ rotate }] }]}>
          <Svg width={32} height={32} viewBox="0 0 32 32">
            <Circle cx={16} cy={16} r={14} stroke={ink} fill="none" strokeWidth={1} strokeDasharray={[8, 90]} opacity={0.5} />
            <Circle cx={16} cy={16} r={14} stroke={tracer} fill="none" strokeWidth={1.35} strokeDasharray={[4, 90]} strokeDashoffset={-4} />
            <Circle cx={27.78} cy={23.57} r={1.65} fill={tracer} />
          </Svg>
        </Animated.View>
      )}
      <InfinityIcon size={19} strokeWidth={1.8} color={ink} />
    </View>
  )
})

export const PersistentStatus = memo(function PersistentStatus({
  startedAt, stopping,
}: { startedAt: number; stopping: boolean }) {
  const { c, t } = useKit()
  const elapsed = useElapsed(startedAt)
  return (
    <View style={styles.status} accessible accessibilityLabel={t('持续模式', 'Persistent') + ' · ' +
      (stopping ? t('正在停止', 'Stopping') : t('处理中', 'Processing')) + (elapsed ? ' · ' + elapsed : '')}>
      <Orbit stopping={stopping} />
      <Text numberOfLines={1} style={[styles.label, { color: c.text }]}>
        {stopping ? t('正在停止', 'Stopping') : t('持续处理中', 'Processing')}
      </Text>
      {!!elapsed && <Text style={[styles.clock, { color: c.secondary }]}>{elapsed}</Text>}
    </View>
  )
})

const styles = StyleSheet.create({
  toggle: { width: 40, height: 44, alignItems: 'center', justifyContent: 'center', borderRadius: 22, marginRight: -6 },
  hint: { alignSelf: 'flex-start', flexDirection: 'row', alignItems: 'center', gap: 7, paddingHorizontal: 12,
    minHeight: 38, borderRadius: 20, marginHorizontal: 6, marginBottom: 5, paddingVertical: 5 },
  status: { flexDirection: 'row', alignItems: 'center', gap: 9, paddingHorizontal: 16, paddingVertical: 4 },
  label: { fontSize: 13, fontWeight: '600', flexShrink: 1 },
  clock: { fontSize: 13, fontVariant: ['tabular-nums'] },
  orbit: { width: 32, height: 32, justifyContent: 'center', alignItems: 'center' },
  ring: { position: 'absolute', width: 29, height: 29, borderRadius: 15, opacity: 0.4, borderWidth: 0.75 },
})

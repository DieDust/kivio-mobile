import { corners } from '../ui/corners'
import React, { useCallback, useEffect, useRef, useState } from 'react'
import { AppState, Platform, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native'
import { LockKeyhole } from 'lucide-react-native'
import { useKit, touch } from '../ui/kit'
import { modify, noModifiers, terminalKey, type Modifiers } from './controls'

const keys = [
  ['Esc', '\x1b'],
  ['Tab', '\t'],
  ['Ctrl', 'ctrl'],
  ['Alt', 'alt'],
  ['↑', '\x1b[A'],
  ['↓', '\x1b[B'],
  ['←', '\x1b[D'],
  ['→', '\x1b[C'],
  ['Ctrl+C', '\x03'],
  ['Enter', '\r'],
  ['Home', '\x1b[H'],
  ['End', '\x1b[F'],
  ['PgUp', '\x1b[5~'],
  ['PgDn', '\x1b[6~'],
  ['Ctrl+L', '\x0c'],
  ['Ctrl+D', '\x04'],
  ['/', '/'],
  ['-', '-'],
  ['|', '|'],
  ['~', '~'],
  [':', ':'],
] as const
const repeatable = new Set(['↑', '↓', '←', '→', 'PgUp', 'PgDn'])

/** Bind transient modifiers to the focused terminal. Focus loss must discard a
 * held key before any new session can be attached. */
export function useTerminalInput(enabled: boolean, send: (value: string) => void) {
  const next = useRef(noModifiers)
  const [keysDown, indicate] = useState(noModifiers)
  const repeat = useRef<ReturnType<typeof setInterval> | undefined>(undefined)
  const stop = useCallback(() => {
    clearInterval(repeat.current)
    repeat.current = undefined
  }, [])
  const reset = useCallback(() => {
    stop()
    next.current = noModifiers
    indicate(noModifiers)
  }, [stop])
  useEffect(() => {
    if (!enabled) reset()
    const sub = AppState.addEventListener('change', (state) => {
      if (state !== 'active') reset()
    })
    const blur = Platform.OS === 'android' ? AppState.addEventListener('blur', reset) : undefined
    return () => {
      stop()
      sub.remove()
      blur?.remove()
    }
  }, [enabled, reset, stop])
  function change(name: keyof Modifiers, hold: boolean) {
    if (!enabled) return
    next.current = modify(next.current, name, hold)
    indicate(next.current)
  }
  function type(data: string) {
    if (!enabled || AppState.currentState !== 'active') return
    const value = terminalKey(data, next.current)
    if (value.state.ctrl !== next.current.ctrl || value.state.alt !== next.current.alt) {
      next.current = value.state
      indicate(value.state)
    }
    send(value.data)
  }
  function hold(data: string) {
    stop()
    type(data)
    repeat.current = setInterval(() => type(data), 88)
  }
  return { keysDown, change, type, hold, reset, stop, enabled }
}

export function TerminalKeys({
  input,
  side = false,
  snippets,
  fill,
}: {
  side?: boolean
  input: ReturnType<typeof useTerminalInput>
  snippets?: string[]
  fill?: (s: string) => void
}) {
  const { c, feedback, t, reduceMotion } = useKit()
  const [hint, setHint] = useState('')
  useEffect(() => {
    if (!hint) return
    const timer = setTimeout(() => setHint(''), 1800)
    return () => clearTimeout(timer)
  }, [hint])
  const names: Record<string, string> = {
    '↑': t('向上', 'Up'),
    '↓': t('向下', 'Down'),
    '←': t('向左', 'Left'),
    '→': t('向右', 'Right'),
  }
  return (
    <View style={[s.container, side && { width: 154, flex: 1, borderTopWidth: 0 }]}>
      {!!hint && (
        <View pointerEvents="none" style={s.hint}>
          <Text style={s.hintText}>{hint}</Text>
        </View>
      )}
      <ScrollView
        horizontal={!side}
        showsVerticalScrollIndicator={false}
        showsHorizontalScrollIndicator={false}
        keyboardShouldPersistTaps="always"
        onScrollBeginDrag={input.stop}
        directionalLockEnabled
        decelerationRate={reduceMotion ? 'normal' : 'fast'}
        contentContainerStyle={[
          s.content,
          side && {
            paddingHorizontal: 2,
            flexDirection: 'row',
            flexWrap: 'wrap',
            justifyContent: 'space-evenly',
          },
        ]}
      >
        {input.enabled &&
          keys.map(([label, value]) => {
            const mod = value === 'ctrl' || value === 'alt' ? value : undefined
            const active = mod ? input.keysDown[mod] : 'off'
            const locked = active === 'locked'
            const accented = active !== 'off'
            const long = mod
              ? () => {
                  feedback('confirm')
                  input.change(mod, true)
                  setHint(label + t(' 已锁定，再点一次解除', ' locked · tap to release'))
                }
              : repeatable.has(label)
                ? () => input.hold(value)
                : undefined
            return (
              <Pressable
                key={label}
                accessibilityRole="button"
                accessibilityLabel={names[label] || label}
                accessibilityState={mod ? { selected: accented } : undefined}
                accessibilityHint={
                  mod
                    ? t('轻点应用一次，长按锁定，再点解除', 'Tap once or hold to lock. Tap again to release.')
                    : undefined
                }
                onPressOut={input.stop}
                delayLongPress={350}
                onLongPress={long}
                onPress={() => {
                  feedback('select')
                  if (mod) {
                    input.change(mod, false)
                    setHint('')
                  } else input.type(value)
                }}
                style={[s.hit, side && { width: 74 }]}
              >
                {({ pressed }) => (
                  <View
                    style={[
                      s.cap,
                      side && { width: '100%', paddingHorizontal: 2 },
                      accented ? { backgroundColor: c.accent } : null,
                      pressed ? s.pressed : null,
                    ]}
                  >
                    {locked && <LockKeyhole color={c.onAccent} size={11} />}
                    <Text
                      maxFontSizeMultiplier={1.25}
                      style={[
                        s.label,
                        { color: accented ? c.onAccent : '#f2f2f5' },
                        names[label] ? s.arrow : null,
                      ]}
                    >
                      {label}
                    </Text>
                  </View>
                )}
              </Pressable>
            )
          })}
        {snippets?.map((name) => (
          <Pressable
            key={name}
            accessibilityRole="button"
            accessibilityLabel={t('填入 ', 'Insert ') + name}
            onPress={() => {
              input.reset()
              fill?.(name)
            }}
            style={s.hit}
          >
            {({ pressed }) => (
              <View style={[s.cap, pressed ? s.pressed : null]}>
                <Text style={s.label}>{name}</Text>
              </View>
            )}
          </Pressable>
        ))}
      </ScrollView>
    </View>
  )
}

const s = StyleSheet.create({
  container: {
    backgroundColor: '#1b1c20',
    borderTopColor: '#34363e',
    borderTopWidth: StyleSheet.hairlineWidth,
  },
  content: { paddingHorizontal: 7, paddingVertical: 1, flexGrow: 1, alignItems: 'center' },
  hit: { minHeight: touch, minWidth: touch, paddingHorizontal: 2.5, justifyContent: 'center' },
  cap: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 3,
    height: 35,
    minWidth: touch - 5,
    borderRadius: corners.inset,
    borderCurve: 'continuous',
    backgroundColor: '#2b2e36',
    paddingHorizontal: 10,
    borderColor: '#424650',
    borderWidth: StyleSheet.hairlineWidth,
  },
  label: { fontSize: 13, color: '#f2f2f5', fontWeight: '600' },
  arrow: { fontSize: 18, lineHeight: 22 },
  pressed: { backgroundColor: '#434856' },
  hint: {
    position: 'absolute',
    zIndex: 3,
    bottom: touch + 10,
    left: 13,
    paddingHorizontal: 12,
    paddingVertical: 7,
    borderRadius: corners.pill,
    backgroundColor: '#303743',
  },
  hintText: { color: '#fff', fontSize: 13 },
})

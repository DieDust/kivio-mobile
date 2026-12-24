import { corners } from './corners'
import React, { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { Animated, Easing, ScrollView, Text, View } from 'react-native'
import { Monitor, RefreshCw, Smartphone } from 'lucide-react-native'
import { useKit } from './kit'
import { useAppActive, useScreenFocused } from './motionClock'
import { row, useColors } from './phoneKit'
import { MotionPress as Pressable } from './phoneMotion'
import { enterCurve } from './pressMotion'
import { samePlace, type Place } from './phonePlaces'

// Never keep a disconnected directory, pending approval or preview around
// for an exit animation. Only the inert bookmark survives the transition.
export function useWorkspaceReveal(at: Place | undefined, open: boolean) {
  const { reduceMotion } = useKit()
  const [value] = useState(() => new Animated.Value(1))
  const waiting = useRef<Place | undefined>(undefined)
  const { host, environment, peer, id, kind } = at || {}
  useLayoutEffect(() => {
    const returning = open && samePlace(at, waiting.current)
    waiting.current = open ? undefined : at
    if (reduceMotion || !returning) {
      value.setValue(1)
      return
    }
    value.setValue(0)
    const animation = Animated.timing(value, {
      duration: 245,
      easing: enterCurve,
      toValue: 1,
      useNativeDriver: true,
      isInteraction: false,
    })
    animation.start()
    return () => animation.stop()
  }, [host, environment, peer, id, kind, open, reduceMotion, value])
  return {
    opacity: value.interpolate({ inputRange: [0, 1], outputRange: [0.76, 1] }),
    transform: [{ translateY: value.interpolate({ inputRange: [0, 1], outputRange: [6, 0] }) }],
  }
}

function LinkSignal({ waiting }: { waiting: boolean }) {
  const c = useColors()
  const { reduceMotion } = useKit()
  const active = useAppActive(waiting && !reduceMotion)
  const moving = useScreenFocused(active)
  const [light] = useState(() => new Animated.Value(0))
  useEffect(() => {
    if (!moving) return
    light.setValue(0)
    const pulse = Animated.loop(
      Animated.timing(light, {
        duration: 1420,
        easing: Easing.linear,
        toValue: 1,
        isInteraction: false,
        useNativeDriver: true,
      }),
    )
    pulse.start()
    return () => pulse.stop()
  }, [light, moving])
  const tint = waiting ? c.blue : c.sub
  return (
    <View style={[row, { height: 30, gap: 6 }]} importantForAccessibility="no-hide-descendants">
      <Smartphone size={20} color={tint} strokeWidth={1.8} />
      {[0.25, 0.46, 0.67].map((middle) => (
        <Animated.View
          key={middle}
          style={{
            width: 4,
            height: 4,
            borderRadius: corners.pill,
            backgroundColor: tint,
            opacity: moving
              ? light.interpolate({
                  inputRange: [middle - 0.23, middle, middle + 0.23],
                  outputRange: [0.22, 1, 0.22],
                  extrapolate: 'clamp',
                })
              : 0.55,
          }}
        />
      ))}
      <Monitor size={22} color={tint} strokeWidth={1.75} />
    </View>
  )
}

export function WorkspaceRecovery({
  label,
  detail,
  waiting,
  compact,
  button,
  retry,
  action,
}: {
  label: string
  detail: string
  waiting: boolean
  compact: boolean
  button: string
  retry: boolean
  action: () => void
}) {
  const c = useColors()
  const { feedback } = useKit()
  return (
    <ScrollView
      keyboardShouldPersistTaps="handled"
      contentContainerStyle={{
        paddingHorizontal: compact ? 10 : 17,
        paddingTop: compact ? 4 : 10,
        paddingBottom: compact ? 48 : 108,
      }}
    >
      <View
        style={{
          alignItems: 'flex-start',
          gap: 9,
          padding: compact ? 14 : 18,
          backgroundColor: c.surface,
          borderRadius: corners.card,
        }}
      >
        <LinkSignal waiting={waiting} />
        <View style={{ gap: 5, alignSelf: 'stretch' }} accessible accessibilityLiveRegion="polite">
          <Text style={{ fontSize: compact ? 16 : 18, fontWeight: '600', color: c.text }}>{label}</Text>
          {!!detail && <Text style={{ fontSize: 14, color: c.sub }}>{detail}</Text>}
        </View>
        {!waiting && (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={button}
            onPress={() => {
              feedback('select')
              action()
            }}
            style={({ pressed }) => [
              row,
              {
                minHeight: 44,
                marginTop: 3,
                gap: 7,
                paddingHorizontal: 15,
                paddingVertical: 9,
                borderRadius: corners.field,
                backgroundColor: pressed ? c.active : c.tint,
              },
            ]}
          >
            {retry && <RefreshCw size={16} color={c.blue} />}
            <Text style={{ fontSize: 14, fontWeight: '600', color: c.blue, flexShrink: 1 }}>{button}</Text>
          </Pressable>
        )}
      </View>
    </ScrollView>
  )
}

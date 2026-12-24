import React, { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import {
  Animated,
  Keyboard,
  PanResponder,
  Pressable,
  StyleSheet,
  View,
} from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'
import { useKit, useWindowMetrics } from './kit'
import {
  canStartPane,
  direction,
  fraction,
  paneWidth,
  shouldPan,
  shouldReveal,
  type PaneSide,
} from './paneMotion'

export function usePhonePane(enabled: boolean, onReveal: (side: PaneSide) => void, pinned = 0) {
  const { reduceMotion } = useKit()
  const { width, height } = useWindowMetrics()
  const distance = paneWidth(Math.max(0, width - pinned))
  const insets = useSafeAreaInsets()
  const offset = useRef(new Animated.Value(0)).current
  const [visible, display] = useState<PaneSide>()
  const slot = useRef<PaneSide | undefined>(undefined)
  const motion = useRef({ value: 0, from: 0, epoch: 0, dragging: false, target: 0, revealLeft: true, x: 0, y: 0 })
  const live = motion.current
  useEffect(() => {
    const id = offset.addListener(({ value }) => {
      if (!live.dragging) live.value = value
    })
    return () => {
      live.epoch++
      offset.removeListener(id)
      offset.stopAnimation()
    }
  }, [offset, live])

  function show(side: PaneSide) {
    if (slot.current === side) return
    Keyboard.dismiss()
    slot.current = side
    display(side)
    onReveal(side)
  }
  function settle(to: number, vx = 0) {
    const epoch = ++live.epoch
    live.dragging = false
    live.target = to
    const done = ({ finished }: { finished: boolean }) => {
      if (!finished || live.epoch !== epoch) return
      live.value = to
      if (!to) {
        slot.current = undefined
        display(undefined)
      }
    }
    if (reduceMotion) {
      offset.setValue(to)
      done({ finished: true })
      return
    }
    Animated.spring(offset, {
      toValue: to,
      velocity: Math.max(-5, Math.min(5, (vx * 1000) / distance)),
      stiffness: 400,
      damping: 40,
      mass: 1,
      overshootClamping: true,
      restDisplacementThreshold: 0.0015,
      restSpeedThreshold: 0.012,
      useNativeDriver: true,
    }).start(done)
  }
  function close() {
    if (!slot.current) return false
    Keyboard.dismiss()
    settle(0)
    return true
  }
  function open(side: PaneSide) {
    show(side)
    settle(direction(side))
  }
  useLayoutEffect(() => {
    if (!pinned || slot.current !== 'drawer') return
    live.epoch++
    live.dragging = false
    live.value = live.target = 0
    slot.current = undefined
    offset.stopAnimation()
    offset.setValue(0)
    display(undefined)
  }, [pinned, live, offset])
  useLayoutEffect(() => {
    if (!enabled && slot.current) close()
  }, [enabled])
  // The responder must survive child renders while a history list is scrolling.
  const latest = useRef({ enabled, distance, height, show, settle })
  latest.current = { enabled, distance, height, show, settle }
  const pan = useMemo(
    () =>
      PanResponder.create({
        onStartShouldSetPanResponderCapture: ({ nativeEvent }) => {
          // PanResponder's x0/y0 are still zero until the responder is granted.
          live.x = nativeEvent.pageX
          live.y = nativeEvent.pageY
          return false
        },
        onMoveShouldSetPanResponderCapture: (_, g) => {
          if (!latest.current.enabled || g.numberActiveTouches !== 1 || !shouldPan(g.dx, g.dy)) return false
          if (slot.current) return true
          if (pinned && g.dx > 0) return false
          live.revealLeft = g.dx > 0
          return canStartPane(live.x, live.y, g.dx, width, latest.current.height, insets.bottom)
        },
        onPanResponderGrant: () => {
          ++live.epoch
          live.dragging = true
          offset.stopAnimation()
          live.from = live.value
          if (!slot.current) latest.current.show(live.revealLeft ? 'drawer' : 'right')
          else Keyboard.dismiss()
        },
        onPanResponderMove: (_, g) => {
          if (!live.dragging || !slot.current) return
          live.value = fraction(live.from, g.dx, slot.current, latest.current.distance)
          offset.setValue(live.value)
        },
        onPanResponderRelease: (_, g) => {
          if (!live.dragging || !slot.current) return
          const side = slot.current
          const end = fraction(live.from, g.dx, side, latest.current.distance)
          latest.current.settle(shouldReveal(end, g.vx, side) ? direction(side) : 0, g.vx)
        },
        onPanResponderTerminationRequest: () => false,
        onPanResponderTerminate: () => {
          if (live.dragging) latest.current.settle(live.target)
        },
      }),
    [offset, live, width, pinned, insets.bottom],
  )
  const positions = useMemo(() => {
    const translate = (start: number, end: number) =>
      offset.interpolate({
        inputRange: [-1, 1],
        outputRange: [start, end],
        extrapolate: 'clamp',
      })
    return {
      chat: translate(-distance, distance),
      drawer: translate(-distance * 2, 0),
      right: translate(0, distance * 2),
      shade: offset.interpolate({ inputRange: [-1, 0, 1], outputRange: [0.16, 0, 0.16] }),
    }
  }, [offset, distance])
  return { visible, distance, open, close, positions, handlers: pan.panHandlers }
}

export function PhonePane({
  pane,
  children,
  keyboard,
  intercept,
}: {
  pane: ReturnType<typeof usePhonePane>
  children: React.ReactNode
  keyboard: number
  intercept?: () => boolean
}) {
  const { c, t } = useKit()
  const insets = useSafeAreaInsets()
  const side = pane.visible
  if (!side) return null
  const left = side === 'drawer'
  return (
    <View style={StyleSheet.absoluteFill} accessibilityViewIsModal>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={t("收起侧栏","Close sidebar")}
        style={StyleSheet.absoluteFill}
        onPress={()=>{if(!intercept?.())pane.close()}}
      >
        <Animated.View
          pointerEvents="none"
          style={[StyleSheet.absoluteFill, { opacity: pane.positions.shade, backgroundColor: '#0b111d' }]}
        />
      </Pressable>
      <Animated.View
        style={{
          position: 'absolute',
          top: 0,
          bottom: 0,
          width: pane.distance,
          backgroundColor: c.surface,
          ...(left
            ? { left: 0, borderRightWidth: StyleSheet.hairlineWidth }
            : { right: 0, borderLeftWidth: StyleSheet.hairlineWidth }),
          paddingTop: insets.top + 7,
          paddingBottom: Math.max(insets.bottom, keyboard) + 8,
          paddingLeft: left ? insets.left : 0,
          paddingRight: left ? 0 : insets.right,
          borderColor: c.border,
          transform: [{ translateX: pane.positions[side] }],
        }}
      >
        {children}
      </Animated.View>
    </View>
  )
}

import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react'
import {
  Animated,
  Easing,
  LayoutAnimation,
  PanResponder,
  Platform,
  Pressable as NativePressable,
  UIManager,
  type GestureResponderEvent,
  type LayoutRectangle,
} from 'react-native'
import { detent, direction, dismissDuration, moved, releaseTab, resist, shouldDismiss, type Axis } from './motion'

if (
  Platform.OS === 'android' &&
  !(globalThis as { nativeFabricUIManager?: unknown }).nativeFabricUIManager &&
  UIManager.setLayoutAnimationEnabledExperimental
) {
  UIManager.setLayoutAnimationEnabledExperimental(true)
}

const spring = { damping: 25, stiffness: 310, mass: 0.9, useNativeDriver: true, isInteraction: false }

export function animateLayout(reduce: boolean) {
  if (reduce) return
  LayoutAnimation.configureNext({
    duration: 210,
    create: {
      type: LayoutAnimation.Types.easeInEaseOut,
      property: LayoutAnimation.Properties.opacity,
    },
    update: {
      type: LayoutAnimation.Types.spring,
      springDamping: 0.86,
    },
    delete: {
      type: LayoutAnimation.Types.easeInEaseOut,
      property: LayoutAnimation.Properties.opacity,
    },
  })
}

// Physical 120fps native-driver press compression & elastic rebound.
export function useScalePress(reduce: boolean, pressedScale = 0.965, disabled = false) {
  const scale = useRef(new Animated.Value(1)).current
  const pressIn = useCallback(() => {
    if (reduce || disabled) return
    Animated.spring(scale, {
      toValue: pressedScale,
      damping: 26,
      stiffness: 520,
      mass: 0.55,
      useNativeDriver: true,
      isInteraction: false,
    }).start()
  }, [reduce, disabled, pressedScale, scale])

  const pressOut = useCallback(() => {
    if (reduce) {
      scale.setValue(1)
      return
    }
    Animated.spring(scale, {
      toValue: 1,
      damping: 16,
      stiffness: 340,
      mass: 0.65,
      useNativeDriver: true,
      isInteraction: false,
    }).start()
  }, [reduce, scale])

  useEffect(() => {
    if (disabled || reduce) scale.setValue(1)
  }, [disabled, reduce, scale])

  return { scale, onPressIn: pressIn, onPressOut: pressOut }
}

// Smooth native-driver chevron rotation.
export function useRotation(open: boolean, reduce: boolean, closedDeg = '-90deg', openDeg = '0deg') {
  const progress = useRef(new Animated.Value(open ? 1 : 0)).current
  useEffect(() => {
    if (reduce) {
      progress.setValue(open ? 1 : 0)
      return
    }
    Animated.spring(progress, {
      toValue: open ? 1 : 0,
      damping: 22,
      stiffness: 320,
      mass: 0.7,
      useNativeDriver: true,
      isInteraction: false,
    }).start()
  }, [open, reduce, progress])
  return useMemo(
    () => ({
      transform: [
        {
          rotate: progress.interpolate({
            inputRange: [0, 1],
            outputRange: [closedDeg, openDeg],
          }),
        },
      ],
    }),
    [progress, closedDeg, openDeg],
  )
}

// Keeps transient UI (floating pills, inline bars) mounted through a smooth exit transition.
export function usePresence(visible: boolean, reduce: boolean) {
  const [mounted, setMounted] = useState(visible)
  const mountedRef = useRef(visible)
  const progress = useRef(new Animated.Value(visible ? 1 : 0)).current
  useEffect(() => {
    if (visible) {
      const wasMounted = mountedRef.current
      mountedRef.current = true
      setMounted(true)
      if (reduce) {
        progress.setValue(1)
        return
      }
      if (!wasMounted) {
        progress.setValue(0)
      }
      Animated.spring(progress, {
        toValue: 1,
        damping: 22,
        stiffness: 320,
        mass: 0.75,
        useNativeDriver: true,
        isInteraction: false,
      }).start()
    } else {
      if (!mountedRef.current) {
        progress.setValue(0)
        return
      }
      if (reduce) {
        progress.setValue(0)
        mountedRef.current = false
        setMounted(false)
        return
      }
      Animated.timing(progress, {
        toValue: 0,
        duration: 150,
        easing: Easing.in(Easing.quad),
        useNativeDriver: true,
        isInteraction: false,
      }).start(({ finished }) => {
        if (finished) {
          mountedRef.current = false
          setMounted(false)
        }
      })
    }
  }, [visible, reduce, progress])
  return { mounted: visible || mounted, progress }
}

// Native press retention handles leaving a small target. Also cancel drags
// inside a large row, even if the finger returns before lifting.
function useTap(onPress?: ((event: GestureResponderEvent) => unknown) | null) {
  const start = useRef<{ x: number; y: number; cancelled: boolean } | undefined>(undefined)
  const move = ({ nativeEvent: e }: GestureResponderEvent) => {
    const origin = start.current
    if (origin && (e.touches?.length > 1 || moved(e.pageX - origin.x, e.pageY - origin.y)))
      origin.cancelled = true
  }
  return {
    pressRetentionOffset: 8,
    onTouchStart: ({ nativeEvent: e }: GestureResponderEvent) => {
      start.current = { x: e.pageX, y: e.pageY, cancelled: e.touches.length > 1 }
    },
    onTouchCancel: () => {
      start.current = undefined
    },
    onPressMove: move,
    onPress: (event: GestureResponderEvent) => {
      if (event.nativeEvent.changedTouches) {
        move(event)
        if (start.current?.cancelled) return
      }
      onPress?.(event)
    },
  }
}

export const FocusColor = createContext('#2457d6')
export function FocusablePressable({
  style,
  onFocus,
  onBlur,
  onPress,
  ...props
}: React.ComponentProps<typeof NativePressable>) {
  const tap = useTap(onPress)
  const outlineColor = useContext(FocusColor)
  const [focused, set] = useState(false)
  return (
    <NativePressable
      {...tap}
      {...props}
      onFocus={(event) => {
        set(true)
        onFocus?.(event)
      }}
      onBlur={(event) => {
        set(false)
        onBlur?.(event)
      }}
      style={(state) => [
        typeof style === 'function' ? style(state) : style,
        focused && !state.pressed && { outlineWidth: 2, outlineOffset: -2, outlineColor },
      ]}
    />
  )
}

function useDragAxis() {
  const axis = useRef<Axis>('undecided')
  return useMemo(
    () => ({
      onStartShouldSetPanResponderCapture() {
        axis.current = 'undecided'
        return false
      },
      claim(dx: number, dy: number) {
        if (axis.current === 'undecided') axis.current = direction(dx, dy)
        return axis.current
      },
    }),
    [],
  )
}

export function useSegmentTrack(
  count: number,
  index: number,
  reduce: boolean,
  choose: (next: number) => void,
  onDetent?: () => void,
) {
  const [bounds, set] = useState<LayoutRectangle[]>([])
  const track = useRef(new Animated.Value(0)).current
  const first = useRef(true)
  const landing = useRef<number | undefined>(undefined)
  const live = useRef({ bounds, choose, count, index, reduce, onDetent })
  live.current = { bounds, choose, count, index, reduce, onDetent }
  const center = (r: LayoutRectangle) => r.x + r.width / 2
  const current = bounds[index]
  const target = current && center(current)
  useEffect(() => {
    if (target == null) return
    if (first.current || reduce) track.setValue(target)
    else if (target !== landing.current) Animated.spring(track, { ...spring, toValue: target }).start()
    landing.current = undefined
    first.current = false
  }, [target, reduce, track])

  const axis = useDragAxis()
  const responder = useMemo(() => {
    let centers: number[] = []
    let minCenter = 0
    let maxCenter = 0
    let active = 0
    let origin = 0
    let cancelled = false
    let gesture = 0
    const settle = (next: number, velocity: number) => {
      ++gesture
      const { index, choose, bounds, reduce } = live.current
      if (!bounds[next] || next >= live.current.count) return
      const toValue = center(bounds[next])
      if (reduce) track.setValue(toValue)
      else Animated.spring(track, { ...spring, toValue, velocity: velocity * 1000 }).start()
      if (next !== index) {
        landing.current = toValue
        choose(next)
      }
    }
    return PanResponder.create({
      onStartShouldSetPanResponderCapture: axis.onStartShouldSetPanResponderCapture,
      onMoveShouldSetPanResponderCapture: (_, g) => {
        const { bounds, count } = live.current
        if (axis.claim(g.dx, g.dy) !== 'x' || g.numberActiveTouches !== 1 || count < 2) return false
        const line = Array.from({ length: count }, (_, i) => bounds[i])
        if (!line.every((r) => r && Math.abs(r.y - line[0].y) < 1)) return false
        centers = line.map(center)
        minCenter = centers[0]!
        maxCenter = centers[0]!
        for (let i = 1; i < centers.length; i++) {
          if (centers[i]! < minCenter) minCenter = centers[i]!
          if (centers[i]! > maxCenter) maxCenter = centers[i]!
        }
        return true
      },
      onPanResponderGrant: () => {
        cancelled = false
        active = live.current.index
        origin = centers[active]
        const turn = ++gesture
        track.stopAnimation((value) => {
          if (turn !== gesture || !Number.isFinite(value)) return
          origin = value
          active = detent(centers, active, origin)
        })
      },
      onPanResponderMove: (_, g) => {
        if (g.numberActiveTouches !== 1) cancelled = true
        if (cancelled) return
        const x = origin + g.dx
        const nextActive = detent(centers, active, x)
        if (nextActive !== active) {
          active = nextActive
          live.current.onDetent?.()
        }
        const near = centers[active]
        const offset = x - near
        if (live.current.reduce) track.setValue(near)
        else if (x < minCenter || x > maxCenter)
          track.setValue(near + resist(offset, 15))
        else {
          const attraction = Math.max(0, 1 - Math.abs(offset) / 16)
          track.setValue(x - 0.7 * attraction * offset)
        }
      },
      onPanResponderRelease: (_, g) => {
        if (cancelled || !live.current.bounds[active]) return settle(live.current.index, 0)
        const next = releaseTab(centers, active, origin + g.dx, g.vx, live.current.index)
        settle(next, Math.max(-1, Math.min(1, g.vx)))
      },
      onPanResponderTerminate: () => settle(live.current.index, 0),
    })
  }, [track, axis])
  return {
    handlers: responder.panHandlers,
    measure: (i: number, rect: LayoutRectangle) =>
      set((old) => {
        const last = old[i]
        if (
          last &&
          last.x === rect.x &&
          last.y === rect.y &&
          last.width === rect.width &&
          last.height === rect.height
        )
          return old
        const next = old.slice()
        next[i] = rect
        return next
      }),
    track,
    bottom: current ? current.y + current.height : undefined,
    frame: current,
  }
}

export function useSheetDrag(
  close: () => void,
  reduce: boolean,
  onThreshold?: () => void,
  dialog = false,
) {
  const height = useRef(0)
  const mounted = useRef(true)
  const closing = useRef(false)
  const translateY = useRef(new Animated.Value(reduce ? 0 : dialog ? 18 : 320)).current
  const scale = useRef(new Animated.Value(reduce || !dialog ? 1 : 0.96)).current
  const scrim = useRef(new Animated.Value(reduce ? 1 : 0)).current
  const live = useRef({ close, reduce, onThreshold, dialog })
  live.current = { close, reduce, onThreshold, dialog }

  useEffect(() => {
    mounted.current = true
    if (reduce) {
      translateY.setValue(0)
      scale.setValue(1)
      scrim.setValue(1)
    } else {
      Animated.parallel([
        Animated.spring(translateY, {
          toValue: 0,
          damping: 26,
          stiffness: 320,
          mass: 0.85,
          useNativeDriver: true,
          isInteraction: false,
        }),
        Animated.spring(scale, {
          toValue: 1,
          damping: 24,
          stiffness: 340,
          mass: 0.78,
          useNativeDriver: true,
          isInteraction: false,
        }),
        Animated.timing(scrim, {
          toValue: 1,
          duration: 170,
          easing: Easing.out(Easing.quad),
          useNativeDriver: true,
          isInteraction: false,
        }),
      ]).start()
    }
    return () => {
      mounted.current = false
    }
  }, [reduce, translateY, scale, scrim])

  const dismissWith = useCallback(
    (currentY = 0, velocityY = 0) => {
      if (closing.current) return
      if (live.current.reduce) {
        live.current.close()
        return
      }
      closing.current = true
      const isDialog = live.current.dialog
      const distance = isDialog ? 14 : Math.max(height.current || 0, 360)
      const duration = isDialog ? 140 : dismissDuration(height.current, currentY, velocityY)
      Animated.parallel([
        Animated.timing(translateY, {
          toValue: distance,
          duration,
          easing: velocityY > 0.45 ? Easing.out(Easing.quad) : Easing.in(Easing.cubic),
          useNativeDriver: true,
          isInteraction: false,
        }),
        ...(isDialog
          ? [
              Animated.timing(scale, {
                toValue: 0.96,
                duration,
                easing: Easing.in(Easing.quad),
                useNativeDriver: true,
                isInteraction: false,
              }),
            ]
          : []),
        Animated.timing(scrim, {
          toValue: 0,
          duration,
          easing: Easing.in(Easing.quad),
          useNativeDriver: true,
          isInteraction: false,
        }),
      ]).start(() => {
        closing.current = false
        live.current.close()
        // If the sheet stayed mounted (e.g. a dirty form raised a confirmation alert), restore smoothly.
        setTimeout(() => {
          if (mounted.current) {
            Animated.parallel([
              Animated.spring(translateY, { ...spring, toValue: 0 }),
              Animated.spring(scale, { ...spring, toValue: 1 }),
              Animated.timing(scrim, {
                toValue: 1,
                duration: 150,
                useNativeDriver: true,
                isInteraction: false,
              }),
            ]).start()
          }
        }, 48)
      })
    },
    [translateY, scale, scrim],
  )
  const dismiss = useCallback(() => dismissWith(0, 0), [dismissWith])

  const axis = useDragAxis()
  const responder = useMemo(() => {
    let origin = 0
    let dragging = false
    let crossed = false
    const settle = (velocity: number) => {
      dragging = false
      crossed = false
      if (live.current.reduce) translateY.setValue(0)
      else Animated.spring(translateY, { ...spring, toValue: 0, velocity: velocity * 1000 }).start()
    }
    return PanResponder.create({
      onStartShouldSetPanResponderCapture: axis.onStartShouldSetPanResponderCapture,
      onStartShouldSetPanResponder: (_, g) => !live.current.dialog && g.numberActiveTouches === 1 && !closing.current,
      onMoveShouldSetPanResponderCapture: (_, g) =>
        !live.current.dialog && !closing.current && axis.claim(g.dx, g.dy) === 'y' && g.numberActiveTouches === 1,
      onPanResponderGrant: () => {
        origin = 0
        dragging = true
        crossed = false
        translateY.stopAnimation((value) => {
          if (dragging) origin = value
        })
      },
      onPanResponderMove: (_, g) => {
        if (g.numberActiveTouches !== 1) dragging = false
        if (!dragging || live.current.reduce || axis.claim(g.dx, g.dy) !== 'y') return
        const y = g.dy + origin
        const over = y > Math.min(122, Math.max(60, height.current * 0.22))
        if (over !== crossed) {
          crossed = over
          if (over) live.current.onThreshold?.()
        }
        translateY.setValue(y < 0 ? resist(y, 18) : y)
      },
      onPanResponderRelease: (_, g) => {
        if (!dragging) return settle(0)
        dragging = false
        const currentY = g.dy + origin
        if (axis.claim(g.dx, g.dy) === 'y' && shouldDismiss(height.current, currentY, g.vy)) {
          dismissWith(currentY, g.vy)
        } else settle(Math.max(-1, Math.min(1, g.vy)))
      },
      onPanResponderTerminate: () => settle(0),
    })
  }, [axis, translateY, dismissWith])

  const backdropOpacity = useMemo(
    () =>
      Animated.multiply(
        scrim,
        translateY.interpolate({
          inputRange: [0, 320],
          outputRange: [1, 0.22],
          extrapolate: 'clamp',
        }),
      ),
    [scrim, translateY],
  )

  return {
    handlers: dialog ? {} : responder.panHandlers,
    height,
    translateY,
    scale,
    backdropOpacity,
    contentOpacity: dialog ? scrim : 1,
    dismiss,
  }
}

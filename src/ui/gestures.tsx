import { createContext, useContext, useEffect, useMemo, useRef, useState } from 'react'
import {
  Animated,
  PanResponder,
  Pressable as NativePressable,
  type GestureResponderEvent,
  type LayoutRectangle,
} from 'react-native'
import { direction, moved, resist, detent, releaseTab, shouldDismiss, type Axis } from './motion'

const spring = { damping: 25, stiffness: 310, mass: 0.9, useNativeDriver: true, isInteraction: false }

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
      // Accessibility and keyboard clicks have no touch coordinates.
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
  // Decide only once. A vertical scroll that later bends sideways stays vertical.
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
) {
  const [bounds, set] = useState<LayoutRectangle[]>([])
  const track = useRef(new Animated.Value(0)).current
  const first = useRef(true)
  const landing = useRef<number | undefined>(undefined)
  const live = useRef({ bounds, choose, count, index, reduce })
  live.current = { bounds, choose, count, index, reduce }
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
    let centers: number[] = [],
      active = 0,
      origin = 0
    let cancelled = false,
      gesture = 0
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
        // A wrapped group has no unambiguous horizontal ordering.
        if (!line.every((r) => r && Math.abs(r.y - line[0].y) < 1)) return false
        centers = line.map(center)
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
        active = detent(centers, active, x)
        const near = centers[active],
          offset = x - near
        if (live.current.reduce) track.setValue(near)
        else if (x < Math.min(...centers) || x > Math.max(...centers))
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
  }
}

export function useSheetDrag(close: () => void, reduce: boolean) {
  const height = useRef(0)
  const translateY = useRef(new Animated.Value(0)).current
  const live = useRef({ close, reduce })
  live.current = { close, reduce }
  const axis = useDragAxis()
  const responder = useMemo(() => {
    let origin = 0,
      dragging = false
    const settle = (velocity: number) => {
      dragging = false
      if (live.current.reduce) translateY.setValue(0)
      else Animated.spring(translateY, { ...spring, toValue: 0, velocity: velocity * 1000 }).start()
    }
    return PanResponder.create({
      onStartShouldSetPanResponderCapture: axis.onStartShouldSetPanResponderCapture,
      // The native Modal claims unhandled touches at its root. Claim the
      // header in the bubble phase after giving the close button first refusal.
      onStartShouldSetPanResponder: (_, g) => g.numberActiveTouches === 1,
      onMoveShouldSetPanResponderCapture: (_, g) =>
        axis.claim(g.dx, g.dy) === 'y' && g.numberActiveTouches === 1,
      onPanResponderGrant: () => {
        origin = 0
        dragging = true
        translateY.stopAnimation((value) => {
          if (dragging) origin = value
        })
      },
      onPanResponderMove: (_, g) => {
        if (g.numberActiveTouches !== 1) dragging = false
        if (!dragging || live.current.reduce || axis.claim(g.dx, g.dy) !== 'y') return
        const y = g.dy + origin
        translateY.setValue(y < 0 ? resist(y, 18) : y)
      },
      onPanResponderRelease: (_, g) => {
        if (!dragging) return settle(0)
        dragging = false
        if (axis.claim(g.dx, g.dy) === 'y' && shouldDismiss(height.current, g.dy + origin, g.vy)) {
          // A form with unsaved edits can refuse dismissal.
          settle(0)
          live.current.close()
        } else settle(Math.max(-1, Math.min(1, g.vy)))
      },
      onPanResponderTerminate: () => settle(0),
    })
  }, [axis, translateY])
  return { handlers: responder.panHandlers, height, translateY }
}

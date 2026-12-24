import React, { createContext, forwardRef, useContext, useEffect, useRef, useState } from 'react'
import { Animated, Easing, Pressable, StyleSheet, View, type PressableProps } from 'react-native'

// Both the Android/iOS phone shell and the remote computer views use the same
// press response. Stay still until the accessibility setting has been read.
export const ReducePressMotion = createContext(true)
const AnimatedPressable = Animated.createAnimatedComponent(Pressable)
export const enterCurve = Easing.bezier(0.25, 0.62, 0.21, 1)
export const leaveCurve = Easing.bezier(0.38, 0, 0.65, 1)

export function usePressPulse(disabled = false) {
  const reduceMotion = useContext(ReducePressMotion)
  const [press] = useState(() => new Animated.Value(0))
  const pressedAt = useRef(0)
  const skip = disabled || reduceMotion
  useEffect(() => {
    if (skip) press.setValue(0)
    return () => press.stopAnimation()
  }, [skip, press])
  const down = () => {
    if (skip) return
    pressedAt.current = performance.now()
    Animated.timing(press, {
      toValue: 1,
      duration: 82,
      easing: enterCurve,
      useNativeDriver: true,
      isInteraction: false,
    }).start()
  }
  const up = () => {
    if (skip) return
    const delay = Math.max(0, 60 - (performance.now() - pressedAt.current))
    Animated.spring(press, {
      toValue: 0,
      delay,
      mass: 0.48,
      stiffness: 420,
      damping: 22,
      useNativeDriver: true,
      isInteraction: false,
    }).start()
  }
  return { down, up, press }
}

/** Use a small displacement on full-width rows and a stronger one on small
 * glyphs. The animated pressable keeps its flex and accessibility semantics. */
export const MotionPress = forwardRef<
  React.ComponentRef<typeof View>,
  PressableProps & { pressScale?: number }
>(function MotionPress({ style, pressScale, onPressIn, onPressOut, ...props }, ref) {
  const { down, up, press } = usePressPulse(!!props.disabled)
  const [held, set] = useState(false)
  const interactive = typeof style === 'function'
  useEffect(() => {
    if (props.disabled) set(false)
  }, [props.disabled])
  const actual = interactive ? style({ pressed: held }) : style
  const previous = StyleSheet.flatten(actual)
  const width = previous?.width
  const scale = pressScale ?? (typeof width === 'number' && width <= 55 ? 0.86 : 0.978)
  // A custom transform, e.g. a scrubber translation, owns its animation.
  const selfAnimated = previous?.transform != null
  const backdrop =
    previous?.position === 'absolute' &&
    previous.top === 0 &&
    previous.bottom === 0 &&
    previous.left === 0 &&
    previous.right === 0
  const pulse = React.useMemo(
    () => press.interpolate({ inputRange: [0, 1], outputRange: [1, scale] }),
    [press, scale],
  )
  return (
    <AnimatedPressable
      {...props}
      ref={ref}
      style={selfAnimated || backdrop ? actual : [actual, { transform: [{ scale: pulse }] }]}
      onPressIn={(e) => {
        if (interactive) set(true)
        if (!selfAnimated && !backdrop) down()
        onPressIn?.(e)
      }}
      onPressOut={(e) => {
        if (interactive) set(false)
        if (!selfAnimated && !backdrop) up()
        onPressOut?.(e)
      }}
    />
  )
})

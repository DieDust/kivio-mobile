import React, { memo, useEffect, useId, useLayoutEffect, useState } from 'react'
import { Animated, Easing, StyleSheet, View } from 'react-native'
import { Infinity as InfinityIcon } from 'lucide-react-native'
import Svg, { Defs, Ellipse, LinearGradient, RadialGradient, Rect, Stop } from 'react-native-svg'
import { effortPaint, mix } from './desktopPalette'
import { EffortLens } from './effortLens'
import { useKit } from './kit'
import { useAppActive, useScreenFocused } from './motionClock'
import { effortThumb as inset } from './phoneSelection'

const lens = 30
const radius = 11
const height = radius * 2

// Diffuse layers under a single glass boundary, using the desktop pigments.
// Pan a cached surface on the UI thread, with no per-frame JS or WebView.
const Pigment = memo(function Pigment({ width, level }: { width: number; level: string }) {
  const { reduceMotion } = useKit()
  const visible = useScreenFocused()
  const active = useAppActive()
  const [phase] = useState(() => new Animated.Value(0))
  const id = useId().replace(/[^a-zA-Z0-9]/g, '')
  const paint = effortPaint(level)
  useEffect(() => {
    if (reduceMotion || !visible || !active) return
    const wave = (toValue: number) => Animated.timing(phase, {
      duration: 4000, easing: Easing.inOut(Easing.sin), toValue, useNativeDriver: true, isInteraction: false,
    })
    const animation = Animated.loop(Animated.sequence([wave(1), wave(0)]))
    animation.start()
    return () => { animation.stop(); phase.setValue(0) }
  }, [phase, visible, active, reduceMotion])
  const span = width * 1.22
  return (
    <Animated.View style={{ width: span, height, transform: [{ translateX: Animated.multiply(phase, -width * 0.22) }] }}>
      <Svg width={span} height={height}>
        <Defs>
          <LinearGradient id={id + 'band'} x1="0%" x2="93%" y1="30%" y2="70%">
            <Stop offset="0" stopColor={paint.depth} />
            <Stop offset="0.55" stopColor={paint.base} />
            <Stop offset="1" stopColor={paint.tint} />
          </LinearGradient>
          <RadialGradient id={id + 'cloud'} cx="50%" cy="50%" rx="50%" ry="50%">
            <Stop offset="0" stopColor={paint.glow} stopOpacity={0.92} />
            <Stop offset="0.38" stopColor={paint.tint} stopOpacity={0.72} />
            <Stop offset="1" stopColor={paint.tint} stopOpacity={0} />
          </RadialGradient>
        </Defs>
        <Rect width={span} height={height} fill={'url(#' + id + 'band)'} />
        <Ellipse cx="25%" cy="98%" rx="32%" ry="88%" fill={'url(#' + id + 'cloud)'} />
        <Ellipse cx="59%" cy="5%" rx="30%" ry="90%" fill={'url(#' + id + 'cloud)'} />
        <Ellipse cx="85%" cy="90%" rx="22%" ry="80%" fill={'url(#' + id + 'cloud)'} />
      </Svg>
    </Animated.View>
  )
})

export const EffortTrack = memo(function EffortTrack({ width, stops, end, ratio, level, held, mode, selected }: {
  width: number; stops: readonly { ratio: number }[]; end: number; ratio: number; level: string
  held: boolean; mode: boolean; selected: number
}) {
  const { dark, reduceMotion } = useKit()
  const [progress] = useState(() => new Animated.Value(ratio))
  const [pressure] = useState(() => new Animated.Value(0))
  useLayoutEffect(() => {
    if (held || reduceMotion) return progress.setValue(ratio)
    const spring = Animated.spring(progress, {
      toValue: ratio, stiffness: 900, damping: 36, mass: 1, useNativeDriver: true, isInteraction: false,
    })
    spring.start()
    return () => spring.stop()
  }, [progress, held, ratio, reduceMotion])
  useEffect(() => {
    if (reduceMotion) return pressure.setValue(0)
    const press = Animated.timing(pressure, { toValue: Number(held), duration: 125, useNativeDriver: true, isInteraction: false })
    press.start()
    return () => press.stop()
  }, [held, pressure, reduceMotion])
  if (width <= inset * 2) return null
  const travel = width - inset * 2
  const length = travel * end + height
  const x = progress.interpolate({ inputRange: [0, 1], outputRange: [0, travel], extrapolate: 'clamp' })
  const fill = progress.interpolate({ inputRange: [0, end], outputRange: [-length, 0], extrapolate: 'clamp' })
  const ink = effortPaint('persistent')
  return (
    <View pointerEvents="none" importantForAccessibility="no-hide-descendants" style={{ width, height: lens, justifyContent: 'center' }}>
      <View style={[styles.bed, { width: length, backgroundColor: dark ? '#302f42' : '#eee9f0' }]}>
        <Animated.View style={[styles.clip, { transform: [{ translateX: fill }] }]}>
          <Pigment width={length} level={level} />
        </Animated.View>
        <View style={[styles.clip, { borderColor: dark ? '#ffffff21' : '#16114012', borderWidth: 1 }]} />
      </View>
      {stops.map((stop, i) => (
        <View key={i} style={[styles.dot, { left: inset + travel * stop.ratio - 2,
          backgroundColor: i <= selected ? '#ffffffac' : dark ? '#a6a1ba' : '#aaa3b4' }]} />
      ))}
      {mode && level !== 'persistent' && <View style={[styles.mode, { backgroundColor: dark
        ? mix(ink.depth, ink.tint, 0.22) : mix('#ffffff', ink.tint, 0.14) }]}>
        <InfinityIcon size={18} color={dark ? ink.night : ink.ink} strokeWidth={2.2} />
      </View>}
      <Animated.View style={{ position: 'absolute', left: inset - lens / 2,
        transform: [{ translateX: x }, { scale: pressure.interpolate({ inputRange: [0, 1], outputRange: [1, 1.08] }) }] }}>
        <EffortLens level={level} size={lens} />
      </Animated.View>
    </View>
  )
})

const styles = StyleSheet.create({
  bed: { height, marginLeft: inset - radius, borderRadius: radius, overflow: 'hidden' },
  clip: { ...StyleSheet.absoluteFill, borderRadius: radius, overflow: 'hidden' },
  dot: { position: 'absolute', width: 4, height: 4, borderRadius: 2 },
  mode: { position: 'absolute', right: inset - 14, width: 28, height: 28, borderRadius: 14,
    alignItems: 'center', justifyContent: 'center' },
})

import { corners } from './corners'
import React, { useId, useLayoutEffect, useRef, useState } from 'react'
import { processColor, type ViewProps, StyleSheet, View } from 'react-native'
import { requireNativeViewManager } from 'expo-modules-core'
import { phone } from '../../modules/kivio-agent'
import Svg, {
  Ellipse,
  Circle,
  ClipPath,
  Defs,
  G,
  LinearGradient,
  Path,
  RadialGradient,
  Rect,
  Stop,
} from 'react-native-svg'
import { mix } from './desktopPalette'
import { EffortMotion, center, glints, crest, liquidPath, pad, type WaterTarget } from './liquidMotion'
import { useKit } from './kit'
import { effortThumb } from './phoneSelection'

const hues: Record<string, readonly [string, string, string]> = {
  L: ['#71eacd', '#13b798', '#008ca0'],
  M: ['#83d9ff', '#398aff', '#3453e9'],
  H: ['#6dc6ff', '#8665ff', '#9b37e2'],
  XH: ['#ad83ff', '#ca56e7', '#e52b96'],
  MAX: ['#ffd369', '#ff972b', '#fe5171'],
  ULT: ['#fa77bc', '#ec367c', '#9850ef'],
  '∞': ['#9473e8', '#ba76eb', '#ab4bad'],
}
const NativeTrack = phone
  ? requireNativeViewManager<
      ViewProps & {
        waterPalette: string
        waterPosition: number
        waterHeld: boolean
        waterBurst: number
        waterReduced: boolean
      }
    >('KivioAgent', 'PhoneLiquid')
  : null
type TrackProps = WaterTarget & { width: number; code: string; count: number }
function useTrackColors(code: string) {
  const { c, dark } = useKit()
  const palette = Object.prototype.hasOwnProperty.call(hues, code)
    ? hues[code]
    : ['#91beed', '#7592ce', '#697ace']
  const [first, mid, lastHue] = palette.map((color) => (dark ? mix(color, c.bg, 0.14) : color))
  return { first, mid, lastHue, inactive: mix(c.elevated, c.text, dark ? 0.14 : 0.095), c, dark }
}
export const LiquidTrack = React.memo(function LiquidTrack(props: TrackProps) {
  const { first, mid, lastHue, inactive, c, dark } = useTrackColors(props.code)
  if (!NativeTrack) return <PortableTrack {...props} />
  const colors = JSON.stringify([
    ...[first, mid, lastHue, inactive, c.muted, c.text].map((v) => processColor(v)),
    props.code === 'D',
    props.count,
    dark,
  ])
  return (
    <View pointerEvents="none" style={StyleSheet.absoluteFill} importantForAccessibility="no-hide-descendants">
      <NativeTrack
        waterPalette={colors}
        waterPosition={props.ratio}
        waterHeld={props.held}
        waterBurst={props.burst}
        waterReduced={props.reduced}
        style={{
          position: 'absolute',
          left: -pad,
          right: -pad,
          top: '50%',
          height: 2 * center,
          marginTop: -center,
        }}
      />
    </View>
  )
})
const PortableTrack = React.memo(function PortableTrack(
  props: WaterTarget & { width: number; code: string; count: number },
) {
  const { width: w, code, count } = props
  const { first, mid, lastHue, inactive, c, dark } = useTrackColors(code)
  const id = 'liquid' + useId().replace(/[^a-z0-9]/gi, '')
  const [motion] = useState(() => new EffortMotion(props))
  const [frame, draw] = useState(() => motion.frame(props, 0))
  const latest = useRef(props)
  const raf = useRef<number | undefined>(undefined)
  const last = useRef(-100)
  useLayoutEffect(() => {
    latest.current = props
    if (raf.current !== undefined) return
    const tick = (now: number) => {
      const f = motion.frame(latest.current, now)
      // Limit decorative idle shimmer, but keep direct manipulation at refresh rate.
      if (
        !f.moving ||
        latest.current.held ||
        f.splash < 1 ||
        Math.abs(f.ratio - latest.current.ratio) > 0.0001 ||
        now - last.current >= 40
      ) {
        last.current = now
        draw(f)
      }
      raf.current = f.moving ? requestAnimationFrame(tick) : undefined
    }
    raf.current = requestAnimationFrame(tick)
  }, [props, motion])
  useLayoutEffect(
    () => () => {
      if (raf.current !== undefined) cancelAnimationFrame(raf.current)
      raf.current = undefined
    },
    [],
  )
  if (w < 1) return null
  const travel = Math.max(0, w - effortThumb * 2)
  const at = effortThumb + travel * frame.ratio
  const paint = (type: string) => 'url(#' + id + type + ')'
  const wake = liquidPath(w, at, frame, 0),
    back = liquidPath(w, at, frame, 1)
  const fx = glints(w, frame)
  const blast = frame.splash
  const pulse = 1 - Math.pow(1 - blast, 3)
  const automatic = code === 'D'
  const end = automatic ? w : Math.min(w, at + 16)
  const glisten = at - 18 - ((frame.phase * 0.65) % 1) * (at + 25)
  return (
    <View
      pointerEvents="none"
      style={StyleSheet.absoluteFill}
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants"
    >
      <View
        style={{
          position: 'absolute',
          top: '50%',
          marginTop: -13,
          left: 2,
          right: 2,
          height: 26,
          borderRadius: corners.pill,
          backgroundColor: inactive,
          boxShadow: '0 2px 7px rgba(14,24,48,0.085)',
        }}
      />
      <Svg
        width={w + 2 * pad}
        height={2 * center}
        style={{ position: 'absolute', top: '50%', marginTop: -center, left: -pad }}
      >
        <Defs>
          <LinearGradient id={id + 'liquid'} x1="0%" y1="0%" x2="100%" y2="0%">
            <Stop offset="0" stopColor={first} />
            <Stop offset=".61" stopColor={mid} />
            <Stop offset="1" stopColor={lastHue} />
          </LinearGradient>
          <LinearGradient id={id + 'shine'} x1="0%" y1="0%" x2="0%" y2="100%">
            <Stop offset="0" stopColor="#19173f" stopOpacity={dark ? 0.19 : 0.07} />
            <Stop offset=".16" stopColor="#fff" stopOpacity={0.18} />
            <Stop offset=".55" stopColor="#fff" stopOpacity={0.01} />
            <Stop offset=".86" stopColor="#1e0d44" stopOpacity={0.085} />
            <Stop offset="1" stopColor="#fff" stopOpacity={0.25} />
          </LinearGradient>
          <RadialGradient id={id + 'light'} cx="50%" cy="50%" rx="50%" ry="50%">
            <Stop offset="0" stopColor="#ffffff" stopOpacity={0.46} />
            <Stop offset="1" stopColor="#ffffff" stopOpacity={0} />
          </RadialGradient>
          <ClipPath id={id + 'water'}>
            <Rect x={0} y={-15} width={end} height={30} rx={15} />
          </ClipPath>
        </Defs>
        <G x={pad} y={center}>
          <Rect x={0} y={-15} width={w} height={30} rx={15} fill={inactive} />
          <G clipPath={paint('water')} opacity={automatic ? (dark ? 0.48 : 0.29) : 1}>
            <Rect x={0} y={-15} width={end} height={30} rx={15} fill={paint('liquid')} opacity={0.48} />
            <Path d={back + 'L' + w + ' 16H0Z'} fill={paint('liquid')} opacity={0.67} />
            <Path d={wake + 'L' + w + ' 16H0Z'} fill={paint('liquid')} />
            <Path d={wake} stroke="#fff" strokeWidth={0.9} opacity={0.55 * frame.air} fill="none" />
            <Path d={back} stroke="#fff" strokeWidth={0.6} opacity={0.4 * frame.air} fill="none" />
            <Circle cx={glisten} cy={2} r={30} fill={paint('light')} />
            {blast < 1 && (
              <Ellipse
                cx={end * (1 - pulse)}
                cy={0}
                rx={42}
                ry={22}
                fill={paint('light')}
                opacity={0.96 * (1 - blast)}
              />
            )}
            <Path d={fx.drops} fill="#fff" opacity={0.58} />
            <Path d={fx.lights} fill="#fff" opacity={0.96} />
          </G>
          <Rect
            x={0}
            y={-15}
            width={w}
            height={30}
            rx={15}
            fill={paint('shine')}
            stroke={c.text}
            strokeOpacity={dark ? 0.13 : 0.06}
            strokeWidth={0.75}
          />
          {Array.from({ length: count }, (_, i) => {
            const x = count === 1 ? w - effortThumb : effortThumb + (travel * i) / Math.max(1, count - 1)
            return (
              <Circle
                key={i}
                cx={x}
                cy={0}
                r={2.22}
                fill={x <= at ? '#fff' : c.muted}
                opacity={x <= at ? 0.95 : 0.52}
              />
            )
          })}
          {blast < 1 && (
            <>
              <Circle
                cx={w - 16}
                cy={0}
                r={15 + pulse * 17}
                stroke={mid}
                strokeOpacity={0.65 * (1 - pulse)}
                fill="none"
                strokeWidth={2.5 - 2 * pulse}
              />
              {crest(w, blast).map(({ i, x, y, r, neck, body, light }) => {
                const hue = i % 2 === 0 ? mid : lastHue
                return (
                  <G key={i}>
                    {!!body && <Path d={body} fill={hue} opacity={neck * 0.86} />}
                    {!!light && (
                      <Path
                        d={light}
                        fill="none"
                        stroke="#fff"
                        strokeWidth={neck * 1.15}
                        opacity={neck * 0.63}
                      />
                    )}
                    <Circle cx={x} cy={y} r={r} fill={hue} opacity={0.94} />
                    <Circle cx={x - r * 0.28} cy={y - r * 0.28} r={r * 0.42} fill="#fff" opacity={0.89} />
                  </G>
                )
              })}
              <Path d={fx.tinted} fill={lastHue} />
              <Path d={fx.bright} fill="#fff" opacity={0.87} />
              <Path d={fx.sparkles} fill={mid} stroke={first} strokeWidth={0.6} />
            </>
          )}
        </G>
      </Svg>
      <View
        style={[
          styles.knob,
          {
            left: at - 17,
            transform: [
              { scaleX: frame.scale + 0.08 * Math.abs(frame.force) },
              { scaleY: frame.scale - 0.055 * Math.abs(frame.force) },
            ],
            boxShadow: '0 1px 3px rgba(8,21,48,.11), 0 3px 10px rgba(8,21,48,.13)',
          },
        ]}
      >
        <View style={[styles.seed, { backgroundColor: mid, boxShadow: '0 0 5px ' + mid + '60' }]}>
          <View style={styles.reflection} />
        </View>
      </View>
    </View>
  )
})
const styles = StyleSheet.create({
  knob: {
    position: 'absolute',
    top: '50%',
    marginTop: -17,
    width: 34,
    height: 34,
    borderRadius: corners.pill,
    backgroundColor: '#fff',
    alignItems: 'center',
    justifyContent: 'center',
    borderWidth: StyleSheet.hairlineWidth,
    borderColor: '#141d3518',
  },
  seed: { height: 9, width: 9, borderRadius: corners.pill },
  reflection: { height: 3, width: 3, borderRadius: corners.pill, backgroundColor: '#ffffff9a', top: 1, left: 1.5 },
})

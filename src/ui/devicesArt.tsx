import { memo } from 'react'
import { View } from 'react-native'
import Svg, { Circle, Defs, Ellipse, G, LinearGradient, Path, Rect, Stop } from 'react-native-svg'
import { useKit } from './kit'

// The same message and completion indicator on both devices.
export const DevicesArt = memo(function DevicesArt({ compact }: { compact: boolean }) {
  const { c, dark } = useKit()
  const frame = dark ? '#acbfe2' : '#2a406d'
  const trim = dark ? '#485e83' : '#cbdbf8'
  const screen = dark ? '#202b40' : '#ffffff'
  const sidebar = dark ? '#2a3851' : '#f0f5ff'
  return (
    <View
      pointerEvents="none"
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants"
      style={{ width: '100%', maxWidth: compact ? 210 : 300, aspectRatio: 312 / 180, alignSelf: 'center' }}
    >
      <Svg width="100%" height="100%" viewBox="0 0 312 180" accessible={false}>
        <Defs>
          <LinearGradient id="glow" x1="0" y1="0" x2="0" y2="1">
            <Stop offset="0" stopColor={c.accent} stopOpacity={0.09} />
            <Stop offset="1" stopColor={c.accent} stopOpacity={0} />
          </LinearGradient>
          <LinearGradient id="message" x1="0" y1="0" x2="1" y2="1">
            <Stop offset="0" stopColor="#518bff" />
            <Stop offset="1" stopColor="#2355d7" />
          </LinearGradient>
        </Defs>
        <Circle cx={155} cy={106} r={103} fill="url(#glow)" />
        <Ellipse cx={151} cy={154} rx={128} ry={8} fill={c.accent} opacity={0.1} />
        <Path
          d="M145 40C163 4 228 3 240 58"
          fill="none"
          stroke={c.accent}
          strokeWidth={2}
          strokeDasharray="4 6"
          strokeLinecap="round"
          opacity={0.52}
        />
        <G stroke={frame} strokeWidth={2.4} strokeLinejoin="round">
          <Rect x={39} y={41} width={181} height={108} rx={10} fill={screen} />
          <Path d="M24 141h211q-2 12-18 12H42q-16 0-18-12Z" fill={trim} />
        </G>
        <Path d="M112 142h36" stroke={frame} strokeWidth={3} strokeLinecap="round" />
        <Path d="M41 61h42v78H41z" fill={sidebar} />
        <Path d="M40 60h179M83 61v79" stroke={trim} strokeWidth={1.4} />
        {[51, 59, 67].map((x) => (
          <Circle key={x} cx={x} cy={51} r={2.15} fill={trim} />
        ))}
        <Path d="M52 76h20" stroke={c.accent} strokeWidth={4} strokeLinecap="round" />
        <Path d="M52 88h16m-16 12h19m-19 12h12" stroke={trim} strokeWidth={4} strokeLinecap="round" />
        <Path d="M136 73h47a10 10 0 0 1 10 10v10h-57a10 10 0 0 1 0-20Z" fill="url(#message)" />
        <Path d="M138 83h41" stroke="white" strokeWidth={3.8} strokeLinecap="round" />
        <Circle cx={108} cy={112} r={10} fill={c.soft} />
        <Path
          d="m104 112 3 3 5.5-6.5"
          stroke={c.accent}
          strokeWidth={2.2}
          strokeLinecap="round"
          strokeLinejoin="round"
          fill="none"
        />
        <Path d="M127 108h50m-50 10h35" stroke={trim} strokeWidth={4} strokeLinecap="round" />
        <G transform="rotate(6 234 112)">
          <Rect x={195} y={60} width={66} height={110} rx={14} fill={frame} opacity={0.12} />
          <Rect
            x={202}
            y={54}
            width={66}
            height={112}
            rx={14}
            fill={screen}
            stroke={frame}
            strokeWidth={2.6}
          />
          <Path d="M228 62h14" stroke={frame} strokeWidth={3.7} strokeLinecap="round" />
          <Path d="M228 80h21a8 8 0 0 1 8 8v8h-29a8 8 0 0 1 0-16Z" fill="url(#message)" />
          <Path d="M230 88h17" stroke="white" strokeWidth={3} strokeLinecap="round" />
          <Circle cx={220} cy={113} r={8} fill={c.soft} />
          <Path
            d="m216.8 113 2.3 2.4 4.4-5.2"
            stroke={c.accent}
            strokeWidth={2}
            strokeLinecap="round"
            strokeLinejoin="round"
            fill="none"
          />
          <Path d="M234 110h17m-17 7h11" stroke={trim} strokeWidth={3.6} strokeLinecap="round" />
          <Rect x={212} y={135} width={46} height={10} rx={5} fill={sidebar} stroke={trim} />
          <Path d="M225 159h20" stroke={frame} strokeWidth={2.7} strokeLinecap="round" />
        </G>
        <Path
          d="M263 32q17 1 21 17m-21-8q8 .5 11 8"
          fill="none"
          stroke={c.accent}
          strokeWidth={3}
          strokeLinecap="round"
        />
      </Svg>
    </View>
  )
})

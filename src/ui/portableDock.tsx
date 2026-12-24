import { corners } from './corners'
import React, { useLayoutEffect, useRef, useState } from 'react'
import { StyleSheet, Text, View } from 'react-native'
import Svg, { Path, Circle, Rect } from 'react-native-svg'
import { useKit } from './kit'
import { dockLabel, dockOrderFor } from './phoneSelection'
import { DockMotion, type DockTarget } from './phoneDockMotion'

const paths = {
  home: 'M20.25 14.25a2.75 2.75 0 0 1-2.75 2.75H8.1l-4.35 3.5V6.5A2.75 2.75 0 0 1 6.5 3.75h11a2.75 2.75 0 0 1 2.75 2.75z',
  lines: 'M8.5 9.5h7M8.5 13h4.5',
  stand: 'M12 16.5V20.5M8 20.5H16',
  sliders: 'M4 7.5h9.5M17.5 7.5H20M4 16.5h3.5M11.5 16.5H20',
  compose:
    'M11 4H6.5A2.5 2.5 0 0 0 4 6.5v11A2.5 2.5 0 0 0 6.5 20h11a2.5 2.5 0 0 0 2.5-2.5V13M17.2 3.3a1.9 1.9 0 0 1 2.7 2.7L12 13.9l-3.4.7.7-3.4z',
}

const Label = React.memo(function Label({
  index,
  selected,
  title,
}: {
  index: number
  selected: boolean
  title: string
}) {
  const { c } = useKit()
  const color = selected ? c.text : c.muted
  const ink = {
    stroke: color,
    strokeWidth: selected ? 2.1 : 1.84,
    strokeLinecap: 'round',
    strokeLinejoin: 'round',
    fill: selected ? color : 'none',
  } as const
  const hole = selected ? c.dockActive : color
  return (
    <View style={styles.item}>
      <Svg width={19} height={19} viewBox="0 0 24 24">
        {index === 0 ? (
          <>
            <Path d={paths.home} {...ink} />
            {selected && (
              <Path d={paths.lines} fill="none" stroke={hole} strokeLinecap="round" strokeWidth={1.8} />
            )}
          </>
        ) : index === 1 ? (
          <>
            <Path {...ink} d="M12 3.5v3" />
            <Rect x={3.5} y={6.5} width={17} height={13} rx={4.5} {...ink} />
            <Circle cx={9.25} cy={13} r={1.26} fill={hole} />
            <Circle cx={14.75} cy={13} r={1.26} fill={hole} />
          </>
        ) : index === 2 ? (
          <>
            <Rect {...ink} x={2.5} y={3.5} width={19} height={13} rx={2.3} />
            <Path {...ink} d={paths.stand} fill="none" />
          </>
        ) : (
          <>
            <Path {...ink} d={paths.sliders} fill="none" />
            <Circle {...ink} cx={15.5} cy={7.5} r={2.1} />
            <Circle {...ink} cx={9.5} cy={16.5} r={2.1} />
          </>
        )}
      </Svg>
      <Text
        maxFontSizeMultiplier={1.2}
        numberOfLines={1}
        style={{ fontSize: 11, lineHeight: 14, fontWeight: selected ? '700' : '500', color }}
      >
        {title}
      </Text>
    </View>
  )
})

// Only this small paint layer redraws while moving. Re-use both glyphs, the
// actual gesture handlers and all accessibility targets live in NavPill.
export const PortableDock = React.memo(function PortableDock(target: DockTarget & {computerChat?:boolean}) {
  const { c, zh } = useKit()
  const tabs = dockOrderFor(!!target.computerChat)
  const normal = dockOrderFor(false)
  const titles = tabs.map(id=>dockLabel(id,zh))
  const [track] = useState(() => new DockMotion())
  const [frame, draw] = useState(() => track.frame(target, 0))
  const requested = useRef(target)
  const raf = useRef<number | undefined>(undefined)
  const previous = useRef<number | undefined>(undefined)
  useLayoutEffect(() => {
    requested.current = target
    if (raf.current !== undefined) return
    const tick = (now: number) => {
      const dt = previous.current === undefined ? 1 / 60 : Math.max(0, now - previous.current) / 1000
      const next = track.frame(requested.current, dt)
      draw(next)
      previous.current = next.moving ? now : undefined
      raf.current = next.moving ? requestAnimationFrame(tick) : undefined
    }
    raf.current = requestAnimationFrame(tick)
  }, [target, track])
  useLayoutEffect(
    () => () => {
      if (raf.current !== undefined) cancelAnimationFrame(raf.current)
      raf.current = undefined
    },
    [],
  )
  const { items, shell, focus, button } = frame
  const glass = { backgroundColor: c.glass, borderColor: c.glassBorder }
  return (
    <>
      <View
        style={[
          styles.body,
          glass,
          {
            width: shell.length,
            left: 16 + shell.x - shell.length / 2,
            bottom: 16 - shell.y,
            transform: [{ rotate: shell.angle + 'rad' }],
          },
        ]}
      >
        <View
          style={[
            styles.active,
            focus,
            {
              left: focus.left - StyleSheet.hairlineWidth,
              top: (56 - focus.height) / 2 - StyleSheet.hairlineWidth,
              backgroundColor: c.dockActive,
              borderColor: c.glassBorder,
            },
          ]}
        />
      </View>
      {items.map((it, i) =>
        it.opacity <= 0.001 ? null : (
          <View
            key={i}
            style={{
              position: 'absolute',
              width: 56,
              height: 56,
              left: 16 + it.x - 28,
              bottom: 16 - it.y,
              opacity: it.opacity,
              transform: [{ scale: it.size / 19 }],
            }}
          >
            {it.selected < 1 && (
              <View style={[StyleSheet.absoluteFill, { opacity: 1 - it.selected }]}>
                <Label index={normal.indexOf(tabs[i]!)} title={titles[i]} selected={false} />
              </View>
            )}
            {it.selected > 0 && (
              <View style={[StyleSheet.absoluteFill, { opacity: it.selected }]}>
                <Label index={normal.indexOf(tabs[i]!)} title={titles[i]} selected />
              </View>
            )}
          </View>
        ),
      )}
      {button.alpha > 0.001 && (
        <View
          style={[
            styles.body,
            glass,
            {
              left: 16 + button.x - 28,
              bottom: 16,
              width: 56,
              opacity: button.alpha,
              transform: [{ scale: button.scale }],
            },
          ]}
        >
          <Svg width={21.4} height={21.4} viewBox="0 0 24 24">
            <Path
              d={paths.compose}
              stroke={c.text}
              strokeLinecap="round"
              strokeLinejoin="round"
              fill="none"
              strokeWidth={1.85}
            />
          </Svg>
        </View>
      )}
    </>
  )
})
const styles = StyleSheet.create({
  body: {
    position: 'absolute',
    height: 56,
    borderRadius: corners.pill,
    borderWidth: StyleSheet.hairlineWidth,
    alignItems: 'center',
    justifyContent: 'center',
    boxShadow: '0 5px 14px rgba(10,20,40,.09)',
  },
  active: {
    position: 'absolute',
    borderRadius: corners.pill,
    borderWidth: StyleSheet.hairlineWidth,
    boxShadow: '0 1.5px 4px rgba(10,20,40,.06)',
  },
  item: { flex: 1, justifyContent: 'center', alignItems: 'center', gap: 1 },
})

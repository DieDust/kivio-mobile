import { corners } from './corners'
import { ReservePaneSwipe } from './paneGesture'
import { MotionPress as Pressable } from './phoneMotion'
import React, { useEffect, useRef, useState } from 'react'
import { StyleSheet, Text, View, type GestureResponderEvent } from 'react-native'
import { ChevronRight } from 'lucide-react-native'
import { useKit } from './kit'
import { effortInk } from './desktopPalette'
import { compactEffort, effortThumb, effortTitle, effortValueWidth, effortGap, effortLabelInset, effortEndInset, type EffortOption } from './phoneSelection'
import { EffortTrack } from './liquidTrack'
import { beginEffortDrag, effortStops } from './effortDrag'
import { PersistentToggle } from './persistent'
import { withPersistentStop, type PersistentPicker } from './persistentMode'

export const railHeader = 42
export const railHeight = 54
type Grip = { gesture: NonNullable<ReturnType<typeof beginEffortDrag>>; signature: string; last: number }
export function EffortSlider({
  steps: levels,
  reset: defaultLevel,
  persistent,
  model,
  switchModel,
  external,
  compact = false,
}: {
  steps: EffortOption[]
  reset: EffortOption | undefined
  persistent?: PersistentPicker
  model: string
  switchModel?: () => void
  external?: number
  compact?: boolean
}) {
  const { c, dark, t, feedback } = useKit()
  const { levels: steps, reset } = withPersistentStop(levels, defaultLevel, persistent)
  const reserveSwipe = React.useContext(ReservePaneSwipe)
  const [width, measure] = useState(0)
  const [drag, preview] = useState<{ index: number; ratio: number }>()
  const touch = useRef<Grip | undefined>(undefined)
  const checked = steps.findIndex(s => s.checked)
  const selected = checked >= 0 ? checked : steps.findIndex(s => s.suggested)
  const count = steps.length
  const mode = count > levels.length
  const config = levels.map(s => compactEffort(s.key) === 'OFF' ? 'off' : s.key)
  const { stops, end } = effortStops(config.map(value => ({ value, disabled: false })), mode, false)
  const signature = JSON.stringify([model, persistent?.scope, config, mode, width])
  const index = external ?? selected
  const nearest = drag?.index ?? Math.min(count - 1, Math.round(index))
  const step = steps[nearest] ?? reset
  const held = !!drag || external !== undefined
  const active = compactEffort(step?.key ?? 'default')
  const title = step?.display ?? effortTitle(step?.key ?? 'default')
  const tone = effortInk(step?.key ?? 'default', c, dark)
  const before = stops[Math.floor(index)]?.ratio ?? 0
  const after = stops[Math.ceil(index)]?.ratio ?? before
  const ratio = drag?.ratio ?? before + (after - before) * (index - Math.floor(index))
  useEffect(() => {
    touch.current = undefined
    preview(undefined)
  }, [signature])
  if (!count)
    return compact ? null : (
      <Pressable
        accessibilityRole="button"
        onPress={switchModel}
        style={({ pressed }) => [styles.only, { backgroundColor: pressed ? c.hover : 'transparent' }]}
      >
        <View style={{ flex: 1, gap: 3 }}>
          <Text style={{ color: c.text, fontSize: 15, fontWeight: '600' }}>DEFAULT</Text>
          <Text numberOfLines={1} style={{ color: c.muted, fontSize: 12 }}>
            {t('使用模型默认设置', 'Use the model default')}
          </Text>
        </View>
        <ChevronRight size={15} color={c.muted} />
      </Pressable>
    )
  const commit = (i: number, tap = false) => {
    const next = i < 0 ? reset : steps[i]
    if (!next) return
    if (tap && mode && i === levels.length && next.checked) {
      persistent?.toggle()
    } else if (!next.checked) next.run()
  }
  const sample = (e: GestureResponderEvent, release: boolean) => {
    const grip = touch.current
    if (!grip || grip.signature !== signature || e.nativeEvent.touches?.length > 1) {
      touch.current = undefined
      preview(undefined)
      return
    }
    const result = grip.gesture.sample(e.nativeEvent.pageX, e.timeStamp, release)
    if (result.index !== grip.last) feedback(result.index === count - 1 ? 'confirm' : 'select')
    grip.last = result.index
    if (release) {
      touch.current = undefined
      preview(undefined)
      commit(result.index, !result.moved)
    } else preview(result)
  }
  const adjust = (delta: number) => commit(nearest + delta)
  const label = (
    <Pressable
      accessibilityRole="button"
      disabled={!reset || (nearest < 0 && !!reset.checked)}
      accessibilityLabel={persistent?.active ? t('关闭持续模式', 'Turn off Persistent') : t('恢复模型默认强度', 'Restore model default')}
      onPress={persistent?.active ? persistent.toggle : () => commit(-1)}
      style={({ pressed }) => [styles.label, { opacity: pressed ? 0.65 : 1 }]}
    >
      <Text numberOfLines={1} maxFontSizeMultiplier={1.2} adjustsFontSizeToFit minimumFontScale={0.8}
        style={{ width: '100%', fontWeight: '600', fontSize: 13, color: tone, letterSpacing: 0.13, fontVariant: ['tabular-nums'] }}>
        {active === '∞' ? t('持续', 'Persistent') : title}
      </Text>
    </Pressable>
  )
  const rail = (
    <View
      accessible
      accessibilityRole="adjustable"
      accessibilityLabel={persistent ? t('思考强度与持续模式', 'Reasoning effort and Persistent') : t('思考强度', 'Reasoning effort')}
      accessibilityValue={
        nearest < 0
          ? { text: reset?.title ?? 'DEFAULT' }
          : { min: 0, max: count - 1, now: nearest, text: step?.title }
      }
      accessibilityActions={[{ name: 'increment' }, { name: 'decrement' }]}
      onAccessibilityAction={(e) => {
        const key = e.nativeEvent.actionName
        if (key === 'increment' || key === 'decrement') adjust(key === 'increment' ? 1 : -1)
      }}
      style={{
        height: railHeight,
        justifyContent: 'center',
        flex: 1,
        minWidth: 0,
        opacity: width ? 1 : 0,
      }}
      onLayout={(e) => measure(e.nativeEvent.layout.width)}
      onTouchStart={reserveSwipe}
      onStartShouldSetResponder={() => width > 0}
      onResponderGrant={(e) => {
        const p = e.nativeEvent
        const travel = Math.max(1, width - 2 * effortThumb)
        // At phone widths the hit boxes for two neighbouring stops can touch.
        // Never claim the neighbouring stop just because the lens covers it.
        const start = p.pageX - p.locationX + effortThumb
        const gesture = beginEffortDrag(stops, mode ? levels.length : -1, start, travel, p.pageX, e.timeStamp, -1)
        if (!gesture) return
        touch.current = { gesture, signature, last: gesture.index }
        if (gesture.index !== selected) feedback('select')
        preview(gesture)
      }}
      onResponderMove={e => sample(e, false)}
      onResponderTerminationRequest={() => false}
      onResponderTerminate={() => {
        touch.current = undefined
        preview(undefined)
      }}
      onResponderRelease={e => sample(e, true)}
    >
      <EffortTrack
        width={width} level={active === 'OFF' ? 'off' : active === 'ON' ? 'high' : step?.key ?? 'default'} ratio={ratio} held={held}
        stops={mode ? stops.slice(0, -1) : stops} end={end} mode={mode}
      />
    </View>
  )
  return (
    <View>
      {!compact && (
        <Pressable style={styles.header} onPress={switchModel}
          accessibilityRole="button" accessibilityLabel={t('切换模型', 'Switch model')}>
          <Text numberOfLines={1} maxFontSizeMultiplier={1.2} ellipsizeMode="middle"
            style={{ flex: 1, fontWeight: '500', fontSize: 14, color: c.text }}>{model}</Text>
          <ChevronRight size={15} color={c.muted} />
        </Pressable>
      )}
      <View style={[styles.footer, { borderTopColor: c.glassBorder }]}>
        {label}
        {rail}
        {persistent && !mode && <PersistentToggle picker={persistent} />}
      </View>
    </View>
  )
}
const styles = StyleSheet.create({
  only: {
    paddingVertical: 11,
    paddingHorizontal: 13,
    gap: 12,
    borderRadius: corners.field,
    flexDirection: 'row',
    alignItems: 'center',
  },
  header: {
    height: railHeader, flexDirection: 'row', alignItems: 'center',
    paddingLeft: effortLabelInset, paddingRight: effortEndInset, gap: effortGap,
  },
  footer: {
    flexDirection: 'row', alignItems: 'center', borderTopWidth: StyleSheet.hairlineWidth,
    paddingLeft: effortLabelInset, paddingRight: effortEndInset, gap: effortGap, height: railHeight,
  },
  label: { width: effortValueWidth, flexShrink: 0, height: 44, justifyContent: 'center' },
})

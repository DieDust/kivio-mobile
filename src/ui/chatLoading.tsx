import { useEffect, useRef, useState, type ReactNode } from 'react'
import { Animated, Easing, ScrollView, StyleSheet, View, useWindowDimensions } from 'react-native'
import { ChevronRight, Sparkles } from 'lucide-react-native'
import { FocusablePressable as Pressable } from './gestures'
import {
  Logo,
  SurfaceCard,
  Txt,
  animateLayout,
  styles,
  useDelayed,
  useKit,
  usePresence,
  useRotation,
  useScalePress,
  usePress,
} from './kit'
import { useAppActive, useElapsed, useScreenFocused, useSecondClock } from './motionClock'
import { SHIMMER_PAUSE_MS, SHIMMER_SWEEP_MS, reasoningSummary, reasoningTail } from './streamMotion'

/**
 * Pause decorative looping motion whenever the screen is blurred,
 * the app is backgrounded, or the user prefers reduced motion.
 * Registers zero listeners when `enabled` is false.
 */
export function useMotionActive(enabled = true): boolean {
  const { reduceMotion } = useKit()
  const active = enabled && !reduceMotion
  const focused = useScreenFocused(active)
  const appActive = useAppActive(active)
  return active && focused && appActive
}

/**
 * Concentric breathing orbital indicator (inspired by dsh-Go ThinkingOrb).
 * Uses 100% native-driver transforms and opacity.
 */
export function ThinkingOrb({ size = 18, color }: { size?: number; color?: string }) {
  const { c } = useKit()
  const active = useMotionActive(true)
  const ink = color ?? c.accent
  const ring = useRef(new Animated.Value(0)).current
  const core = useRef(new Animated.Value(0)).current

  useEffect(() => {
    if (!active) {
      ring.setValue(0)
      core.setValue(0)
      return
    }
    const ringLoop = Animated.loop(
      Animated.sequence([
        Animated.timing(ring, {
          toValue: 1,
          duration: 1550,
          easing: Easing.out(Easing.cubic),
          useNativeDriver: true,
          isInteraction: false,
        }),
        Animated.timing(ring, {
          toValue: 0,
          duration: 0,
          useNativeDriver: true,
          isInteraction: false,
        }),
        Animated.delay(220),
      ]),
    )
    const coreLoop = Animated.loop(
      Animated.sequence([
        Animated.timing(core, {
          toValue: 1,
          duration: 880,
          easing: Easing.inOut(Easing.sin),
          useNativeDriver: true,
          isInteraction: false,
        }),
        Animated.timing(core, {
          toValue: 0,
          duration: 880,
          easing: Easing.inOut(Easing.sin),
          useNativeDriver: true,
          isInteraction: false,
        }),
      ]),
    )
    ringLoop.start()
    coreLoop.start()
    return () => {
      ringLoop.stop()
      coreLoop.stop()
    }
  }, [active, ring, core])

  const outerSize = Math.max(10, Math.round(size * 0.88))
  const coreSize = Math.max(5, Math.round(size * 0.36))

  return (
    <View
      pointerEvents="none"
      style={[styles.centered, { width: size, height: size, flexShrink: 0 }]}
    >
      {active ? (
        <Animated.View
          style={{
            position: 'absolute',
            width: outerSize,
            height: outerSize,
            borderRadius: outerSize / 2,
            borderWidth: 1.5,
            borderColor: ink,
            opacity: ring.interpolate({
              inputRange: [0, 0.25, 1],
              outputRange: [0.08, 0.52, 0],
            }),
            transform: [
              {
                scale: ring.interpolate({
                  inputRange: [0, 1],
                  outputRange: [0.58, 1.24],
                }),
              },
            ],
          }}
        />
      ) : (
        <View
          style={{
            position: 'absolute',
            width: outerSize,
            height: outerSize,
            borderRadius: outerSize / 2,
            borderWidth: 1.25,
            borderColor: ink,
            opacity: 0.28,
          }}
        />
      )}
      <Animated.View
        style={{
          width: coreSize,
          height: coreSize,
          borderRadius: coreSize / 2,
          backgroundColor: ink,
          opacity: active
            ? core.interpolate({ inputRange: [0, 1], outputRange: [0.68, 1] })
            : 0.85,
          transform: [
            {
              scale: active
                ? core.interpolate({ inputRange: [0, 1], outputRange: [0.88, 1.14] })
                : 1,
            },
          ],
        }}
      />
    </View>
  )
}

/**
 * Soft native-driver shimmer label synchronized to T3 Code Mobile's
 * 1350ms sweep + 1450ms pause cadence. Preserves exact CJK/Latin kerning
 * and ellipsis without requiring native MaskedView.
 */
export function ShimmerLabel({
  text,
  fontSize = 13.5,
  lineHeight = 19,
  color,
  highlightColor,
  weight = '500',
}: {
  text: string
  fontSize?: number
  lineHeight?: number
  color?: string
  highlightColor?: string
  weight?: '400' | '500' | '600'
}) {
  const { c } = useKit()
  const active = useMotionActive(true)
  const sweep = useRef(new Animated.Value(0)).current

  useEffect(() => {
    if (!active) {
      sweep.setValue(0)
      return
    }
    const half = Math.round(SHIMMER_SWEEP_MS / 2)
    const loop = Animated.loop(
      Animated.sequence([
        Animated.timing(sweep, {
          toValue: 1,
          duration: half,
          easing: Easing.inOut(Easing.sin),
          useNativeDriver: true,
          isInteraction: false,
        }),
        Animated.timing(sweep, {
          toValue: 0,
          duration: SHIMMER_SWEEP_MS - half,
          easing: Easing.inOut(Easing.sin),
          useNativeDriver: true,
          isInteraction: false,
        }),
        Animated.delay(SHIMMER_PAUSE_MS),
      ]),
    )
    loop.start()
    return () => loop.stop()
  }, [active, sweep])

  const baseInk = color ?? c.muted
  const brightInk = highlightColor ?? c.text
  const textStyle = {
    fontSize,
    lineHeight,
    fontWeight: weight,
  } as const

  return (
    <View style={{ flexShrink: 1, position: 'relative' }}>
      <Txt
        kind="meta"
        numberOfLines={1}
        style={[textStyle, { color: baseInk }]}
      >
        {text}
      </Txt>
      {active && (
        <Animated.Text
          pointerEvents="none"
          numberOfLines={1}
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
          style={[
            StyleSheet.absoluteFill,
            styles.meta,
            textStyle,
            {
              color: brightInk,
              opacity: sweep.interpolate({
                inputRange: [0, 1],
                outputRange: [0.16, 0.92],
              }),
            },
          ]}
        >
          {text}
        </Animated.Text>
      )}
    </View>
  )
}

/**
 * 2px gliding accent bar overlaid at the top edge of the chat viewport while
 * refreshing a cached chat. Absolute positioning avoids any 2px FlatList jump,
 * and usePresence lets it fade out smoothly when syncing finishes.
 */
export function TopSyncBar({ visible, inline = false }: { visible: boolean; inline?: boolean }) {
  const { c, reduceMotion } = useKit()
  const { width } = useWindowDimensions()
  const presence = usePresence(visible, reduceMotion)
  const active = useMotionActive(presence.mounted && visible)
  const slide = useRef(new Animated.Value(0)).current
  const barWidth = Math.max(76, Math.min(132, Math.round(width * 0.28)))

  useEffect(() => {
    if (!active) {
      slide.setValue(0)
      return
    }
    const loop = Animated.loop(
      Animated.sequence([
        Animated.timing(slide, {
          toValue: 1,
          duration: 1250,
          easing: Easing.inOut(Easing.cubic),
          useNativeDriver: true,
          isInteraction: false,
        }),
        Animated.timing(slide, {
          toValue: 0,
          duration: 0,
          useNativeDriver: true,
          isInteraction: false,
        }),
        Animated.delay(140),
      ]),
    )
    loop.start()
    return () => loop.stop()
  }, [active, slide])

  if (!presence.mounted) return null

  return (
    <Animated.View
      pointerEvents="none"
      style={
        inline
          ? {
              height: 2,
              width: '100%',
              backgroundColor: c.border,
              overflow: 'hidden',
              opacity: presence.progress,
            }
          : {
              position: 'absolute',
              top: 0,
              left: 0,
              right: 0,
              zIndex: 12,
              height: 2,
              backgroundColor: c.border,
              overflow: 'hidden',
              opacity: presence.progress,
            }
      }
    >
      <Animated.View
        style={{
          height: 2,
          width: barWidth,
          borderRadius: 1,
          backgroundColor: c.accent,
          opacity: 0.85,
          transform: [
            {
              translateX: slide.interpolate({
                inputRange: [0, 1],
                outputRange: [-barWidth, Math.max(width, 320)],
              }),
            },
          ],
        }}
      />
    </Animated.View>
  )
}

function useSkeletonPulse(enabled: boolean): Animated.AnimatedInterpolation<number> | number {
  const active = useMotionActive(enabled)
  const pulse = useRef(new Animated.Value(0)).current

  useEffect(() => {
    if (!active) {
      pulse.setValue(0)
      return
    }
    const loop = Animated.loop(
      Animated.sequence([
        Animated.timing(pulse, {
          toValue: 1,
          duration: 950,
          easing: Easing.inOut(Easing.sin),
          useNativeDriver: true,
          isInteraction: false,
        }),
        Animated.timing(pulse, {
          toValue: 0,
          duration: 950,
          easing: Easing.inOut(Easing.sin),
          useNativeDriver: true,
          isInteraction: false,
        }),
      ]),
    )
    loop.start()
    return () => loop.stop()
  }, [active, pulse])

  return active
    ? pulse.interpolate({ inputRange: [0, 1], outputRange: [0.46, 0.9] })
    : 0.68
}

function SkeletonBar({
  width,
  height = 13,
  radius = 7,
  color,
}: {
  width: `${number}%` | number
  height?: number
  radius?: number
  color: string
}) {
  return (
    <View
      style={{
        width,
        height,
        borderRadius: radius,
        borderCurve: 'continuous',
        backgroundColor: color,
      }}
    />
  )
}

/**
 * Cold-open chat skeleton: 4 staggered realistic message blocks
 * (user bubbles + assistant prose + code block silhouette).
 */
export function ChatSkeleton() {
  const { c } = useKit()
  const opacity = useSkeletonPulse(true)
  const tone = c.hover
  const softTone = c.surface

  return (
    <Animated.View
      pointerEvents="none"
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants"
      style={{ paddingHorizontal: 20, paddingVertical: 14, gap: 20, opacity }}
    >
      {/* User bubble 1 */}
      <View
        style={{
          alignSelf: 'flex-end',
          width: '62%',
          borderRadius: 18,
          borderBottomEndRadius: 6,
          borderCurve: 'continuous',
          backgroundColor: softTone,
          paddingHorizontal: 15,
          paddingVertical: 12,
          gap: 8,
        }}
      >
        <SkeletonBar width="92%" height={13} color={tone} />
        <SkeletonBar width="54%" height={13} color={tone} />
      </View>

      {/* Assistant reply 1 with code card silhouette */}
      <View style={{ gap: 9, paddingRight: 16 }}>
        <SkeletonBar width="94%" height={13} color={tone} />
        <SkeletonBar width="86%" height={13} color={tone} />
        <SkeletonBar width="64%" height={13} color={tone} />
        <View
          style={{
            marginTop: 4,
            borderRadius: 14,
            borderCurve: 'continuous',
            backgroundColor: softTone,
            borderWidth: StyleSheet.hairlineWidth,
            borderColor: c.border,
            padding: 13,
            gap: 8,
          }}
        >
          <SkeletonBar width="32%" height={10} radius={5} color={tone} />
          <SkeletonBar width="84%" height={11} radius={5} color={tone} />
          <SkeletonBar width="70%" height={11} radius={5} color={tone} />
        </View>
      </View>

      {/* User bubble 2 */}
      <View
        style={{
          alignSelf: 'flex-end',
          width: '48%',
          borderRadius: 18,
          borderBottomEndRadius: 6,
          borderCurve: 'continuous',
          backgroundColor: softTone,
          paddingHorizontal: 15,
          paddingVertical: 12,
        }}
      >
        <SkeletonBar width="82%" height={13} color={tone} />
      </View>

      {/* Assistant reply 2 */}
      <View style={{ gap: 9, paddingRight: 24 }}>
        <SkeletonBar width="80%" height={13} color={tone} />
        <SkeletonBar width="48%" height={13} color={tone} />
      </View>
    </Animated.View>
  )
}

/**
 * Compact top skeleton rendered inside ListFooterComponent while
 * auto-loading older conversation history.
 */
export function OlderHistorySkeleton() {
  const { c, t } = useKit()
  const opacity = useSkeletonPulse(true)

  return (
    <View style={{ paddingHorizontal: 20, paddingTop: 10, paddingBottom: 14, gap: 12 }}>
      <Animated.View style={{ gap: 12, opacity }} pointerEvents="none">
        <View
          style={{
            alignSelf: 'flex-end',
            width: '46%',
            borderRadius: 16,
            borderBottomEndRadius: 5,
            borderCurve: 'continuous',
            backgroundColor: c.surface,
            paddingHorizontal: 14,
            paddingVertical: 10,
          }}
        >
          <SkeletonBar width="78%" height={12} color={c.hover} />
        </View>
        <View style={{ gap: 8, paddingRight: 36 }}>
          <SkeletonBar width="76%" height={12} color={c.hover} />
          <SkeletonBar width="44%" height={12} color={c.hover} />
        </View>
      </Animated.View>
      <View style={[styles.row, { justifyContent: 'center', gap: 7, paddingTop: 2 }]}>
        <ThinkingOrb size={13} color={c.muted} />
        <ShimmerLabel
          text={t('正在加载更早消息…', 'Loading older messages…')}
          fontSize={12.5}
          lineHeight={17}
        />
      </View>
    </View>
  )
}

/**
 * In-stream live activity indicator (ThinkingOrb + ShimmerLabel + elapsed time).
 * Shown seamlessly in the assistant's slot before the first text token arrives.
 */
export function LiveTurnIndicator({
  label,
  detail,
  since,
  retryAtMs,
  color,
  compact = false,
}: {
  label: string
  detail?: string
  since?: number
  retryAtMs?: number
  color?: string
  compact?: boolean
}) {
  const { c, t } = useKit()
  const elapsed = useElapsed(since, !retryAtMs)
  const retryNow = useSecondClock(Boolean(retryAtMs))
  const currentNow = retryNow > 0 ? retryNow : Date.now()
  const retrySecs = retryAtMs ? Math.max(0, Math.ceil((retryAtMs - currentNow) / 1000)) : 0
  const metaText = retryAtMs
    ? retrySecs > 0
      ? t(`${retrySecs} 秒后`, `in ${retrySecs}s`)
      : undefined
    : elapsed
  const ink = color ?? c.accent

  return (
    <View
      accessibilityRole="text"
      accessibilityLiveRegion="polite"
      style={{ gap: 2, paddingVertical: compact ? 3 : 6, alignSelf: 'flex-start', maxWidth: '100%' }}
    >
      <View style={[styles.row, { gap: compact ? 7 : 9, maxWidth: '100%' }]}>
        <ThinkingOrb size={compact ? 15 : 18} color={ink} />
        <ShimmerLabel
          text={label}
          fontSize={compact ? 13 : 14}
          lineHeight={compact ? 18 : 20}
          color={c.muted}
          highlightColor={c.text}
        />
        {!!metaText && (
          <Txt
            kind="meta"
            style={{
              color: c.muted,
              fontSize: compact ? 12 : 12.5,
              fontVariant: ['tabular-nums'],
              flexShrink: 0,
            }}
          >
            {metaText}
          </Txt>
        )}
      </View>
      {!!detail && (
        <Txt
          kind="meta"
          numberOfLines={1}
          style={{ paddingLeft: compact ? 22 : 27, fontSize: 12, lineHeight: 16, color: c.muted }}
        >
          {detail}
        </Txt>
      )}
    </View>
  )
}

/**
 * dsh-Go inspired 3-line fixed-height live reasoning window that seamlessly
 * folds into a single-line summary pill once main answer text starts or the
 * turn completes. Tap anytime to inspect the full thought process.
 */
export function ThinkingPill({
  reasoning,
  active,
  since,
  color,
}: {
  reasoning: string
  active: boolean
  since?: number
  color?: string
}) {
  const { c, t, feedback, reduceMotion } = useKit()
  const [expanded, setExpanded] = useState(false)
  const userToggledRef = useRef(false)
  const wasActiveRef = useRef(active)
  const elapsed = useElapsed(since, active)
  const chevronStyle = useRotation(expanded, reduceMotion, '0deg', '90deg')
  const springPress = useScalePress(reduceMotion, 0.975)

  useEffect(() => {
    const prev = wasActiveRef.current
    wasActiveRef.current = active
    if (prev && !active) {
      animateLayout(reduceMotion)
      if (!userToggledRef.current) setExpanded(false)
    }
  }, [active, reduceMotion])

  const press = usePress(() => {
    feedback('select')
    animateLayout(reduceMotion)
    userToggledRef.current = true
    setExpanded((v) => !v)
  })

  const ink = color ?? c.accent
  const tail = active && !expanded ? reasoningTail(reasoning, 3) : ''
  const summary = !active ? reasoningSummary(reasoning, t) : ''

  return (
    <View style={{ gap: 6, alignSelf: active || expanded ? 'stretch' : 'flex-start', maxWidth: '100%' }}>
      <Animated.View style={{ transform: [{ scale: springPress.scale }] }}>
        <Pressable
          accessibilityRole="button"
          accessibilityState={{ expanded }}
          {...press}
          onPressIn={() => {
            press.onPressIn?.()
            springPress.onPressIn()
          }}
          onPressOut={springPress.onPressOut}
          style={({ pressed }) => ({
            borderRadius: active ? 12 : 10,
            borderCurve: 'continuous',
            backgroundColor: pressed ? c.hover : c.surface,
            borderWidth: StyleSheet.hairlineWidth,
            borderColor: active ? c.softLine : c.border,
            paddingHorizontal: 11,
            paddingVertical: active ? 8 : 6,
            gap: active && !!tail ? 6 : 0,
          })}
        >
          <View style={[styles.row, { gap: 6, minHeight: 22 }]}>
            {active ? (
              <ThinkingOrb size={15} color={ink} />
            ) : (
              <Sparkles size={13.5} strokeWidth={1.75} color={c.muted} />
            )}
            {active ? (
              <ShimmerLabel
                text={t('正在思考', 'Thinking')}
                fontSize={13}
                lineHeight={18}
                color={c.secondary}
                highlightColor={c.text}
              />
            ) : (
              <Txt
                kind="meta"
                numberOfLines={1}
                style={{ fontSize: 13, lineHeight: 18, fontWeight: '500', color: c.secondary, flexShrink: 1 }}
              >
                {summary !== t('思考过程', 'Thought process')
                  ? `${t('思考过程', 'Thought')} · ${summary}`
                  : summary}
              </Txt>
            )}
            {active && !!elapsed && (
              <Txt kind="meta" style={{ fontSize: 11.5, color: c.muted, fontVariant: ['tabular-nums'], flexShrink: 0 }}>
                {elapsed}
              </Txt>
            )}
            <View style={{ flex: active ? 1 : 0 }} />
            <Animated.View style={chevronStyle}>
              <ChevronRight size={14} strokeWidth={1.75} color={c.muted} />
            </Animated.View>
          </View>
          {active && !!tail && !expanded && (
            <Txt
              kind="meta"
              numberOfLines={3}
              style={{
                fontSize: 12.5,
                lineHeight: 18,
                color: c.muted,
                paddingLeft: 21,
              }}
            >
              {tail}
            </Txt>
          )}
        </Pressable>
      </Animated.View>
      {expanded && (
        <View
          style={{
            backgroundColor: c.surface,
            borderRadius: 12,
            borderCurve: 'continuous',
            borderWidth: StyleSheet.hairlineWidth,
            borderColor: c.border,
            paddingHorizontal: 12,
            paddingVertical: 10,
          }}
        >
          <ScrollView nestedScrollEnabled style={{ maxHeight: 260 }}>
            <Txt kind="meta" selectable style={{ fontSize: 13, lineHeight: 19.5, color: c.secondary }}>
              {reasoning}
            </Txt>
          </ScrollView>
        </View>
      )}
    </View>
  )
}

/**
 * Gentle 140ms Thinking -> First-Token hand-off reveal (inspired by dsh-Go _handOff).
 * Keeps root wrapper stable once mounted so streaming never remounts Reply.
 */
export function FirstTokenHandoff({
  animate,
  children,
}: {
  animate: boolean
  children: ReactNode
}) {
  const { reduceMotion } = useKit()
  const [shouldAnimate] = useState(() => animate && !reduceMotion)
  const progress = useRef(new Animated.Value(shouldAnimate ? 0 : 1)).current

  useEffect(() => {
    if (!shouldAnimate) return
    Animated.timing(progress, {
      toValue: 1,
      duration: 140,
      easing: Easing.out(Easing.cubic),
      useNativeDriver: true,
      isInteraction: false,
    }).start()
  }, [shouldAnimate, progress])

  if (!shouldAnimate) return <>{children}</>

  return (
    <Animated.View
      style={{
        opacity: progress,
        transform: [
          {
            translateY: progress.interpolate({
              inputRange: [0, 1],
              outputRange: [3, 0],
            }),
          },
        ],
      }}
    >
      {children}
    </Animated.View>
  )
}

/**
 * Live active tool strip shown while a streaming turn is executing tools.
 * Tappable to expand full arguments/output; automatically transitions into
 * compact TurnFold when streaming ends.
 */
export function ActiveToolCard({
  label,
  detail,
  countText,
  expanded,
  toggle,
}: {
  label: string
  detail?: string
  countText?: string
  expanded: boolean
  toggle: () => void
}) {
  const { c, feedback, reduceMotion } = useKit()
  const chevronStyle = useRotation(expanded, reduceMotion, '0deg', '90deg')
  const springPress = useScalePress(reduceMotion, 0.975)
  const press = usePress(() => {
    feedback('select')
    animateLayout(reduceMotion)
    toggle()
  })

  return (
    <Animated.View style={{ alignSelf: 'stretch', transform: [{ scale: springPress.scale }] }}>
      <Pressable
        accessibilityRole="button"
        accessibilityState={{ expanded }}
        {...press}
        onPressIn={() => {
          press.onPressIn?.()
          springPress.onPressIn()
        }}
        onPressOut={springPress.onPressOut}
        style={({ pressed }) => [
          styles.row,
          {
            minHeight: 40,
            paddingHorizontal: 12,
            paddingVertical: 8,
            borderRadius: 12,
            borderCurve: 'continuous',
            backgroundColor: pressed ? c.hover : c.surface,
            borderWidth: StyleSheet.hairlineWidth,
            borderColor: c.softLine,
            gap: 8,
          },
        ]}
      >
        <ThinkingOrb size={16} color={c.sky} />
        <View style={{ flex: 1, gap: 1 }}>
          <View style={[styles.row, { gap: 6 }]}>
            <ShimmerLabel
              text={label}
              fontSize={13}
              lineHeight={18}
              color={c.secondary}
              highlightColor={c.text}
              weight="500"
            />
            {!!countText && (
              <Txt
                kind="meta"
                style={{
                  fontSize: 11.5,
                  color: c.muted,
                  fontVariant: ['tabular-nums'],
                  flexShrink: 0,
                }}
              >
                {countText}
              </Txt>
            )}
          </View>
          {!!detail && !expanded && (
            <Txt kind="mono" numberOfLines={1} style={{ fontSize: 11.5, lineHeight: 15, color: c.muted }}>
              {detail}
            </Txt>
          )}
        </View>
        <Animated.View style={chevronStyle}>
          <ChevronRight size={14} strokeWidth={1.75} color={c.muted} />
        </Animated.View>
      </Pressable>
    </Animated.View>
  )
}

/**
 * Subtle breathing vertical streaming cursor attached to the trailing edge
 * of live assistant text while tokens are arriving.
 */
export function StreamingCursor() {
  const { c } = useKit()
  const active = useMotionActive(true)
  const opacity = useRef(new Animated.Value(0.85)).current

  useEffect(() => {
    if (!active) {
      opacity.setValue(0.8)
      return
    }
    const loop = Animated.loop(
      Animated.sequence([
        Animated.timing(opacity, {
          toValue: 0.22,
          duration: 460,
          easing: Easing.inOut(Easing.sin),
          useNativeDriver: true,
          isInteraction: false,
        }),
        Animated.timing(opacity, {
          toValue: 0.92,
          duration: 460,
          easing: Easing.inOut(Easing.sin),
          useNativeDriver: true,
          isInteraction: false,
        }),
      ]),
    )
    loop.start()
    return () => loop.stop()
  }, [active, opacity])

  return (
    <Animated.View
      pointerEvents="none"
      style={{
        width: 2.5,
        height: 15,
        borderRadius: 1.5,
        backgroundColor: c.accent,
        opacity,
      }}
    />
  )
}

/**
 * Lightweight entry motion ONLY for live messages arriving during the session.
 * Locks its wrapper choice on initial mount so changing `animate` after the TTL
 * never unmounts/remounts an active streaming MessageRow subtree.
 */
export function StreamEntryMotion({
  animate,
  fromUser,
  children,
}: {
  animate: boolean
  fromUser: boolean
  children: ReactNode
}) {
  const { reduceMotion } = useKit()
  const [shouldAnimate] = useState(() => animate && !reduceMotion)
  const progress = useRef(new Animated.Value(shouldAnimate ? 0 : 1)).current

  useEffect(() => {
    if (!shouldAnimate) return
    Animated.timing(progress, {
      toValue: 1,
      duration: fromUser ? 190 : 210,
      easing: Easing.out(Easing.cubic),
      useNativeDriver: true,
      isInteraction: false,
    }).start()
  }, [shouldAnimate, fromUser, progress])

  if (!shouldAnimate) return <>{children}</>

  return (
    <Animated.View
      style={{
        opacity: progress,
        transform: [
          {
            translateY: progress.interpolate({
              inputRange: [0, 1],
              outputRange: [fromUser ? 9 : 6, 0],
            }),
          },
        ],
      }}
    >
      {children}
    </Animated.View>
  )
}

export type LoadingVariant = 'rows' | 'code' | 'cards' | 'inline'

/**
 * Context-aware Paper-Warmth skeleton used across lists, code/diff readers,
 * metric cards, and inline lookups. Waits 130ms before appearing so instant
 * local/cached responses never flash decorative placeholders.
 */
export function SectionSkeleton({
  variant = 'rows',
  label,
  inset = true,
}: {
  variant?: LoadingVariant
  label?: string
  inset?: boolean
}) {
  const { c, t, reduceMotion } = useKit()
  const visible = useDelayed(true, 130)
  const opacity = useSkeletonPulse(visible)
  const enter = useRef(new Animated.Value(0)).current

  useEffect(() => {
    if (!visible) {
      enter.setValue(0)
      return
    }
    if (reduceMotion) {
      enter.setValue(1)
      return
    }
    Animated.timing(enter, {
      toValue: 1,
      duration: 180,
      easing: Easing.out(Easing.cubic),
      useNativeDriver: true,
      isInteraction: false,
    }).start()
  }, [visible, reduceMotion, enter])

  if (!visible) return <View style={{ minHeight: variant === 'inline' ? 36 : 72 }} />

  const statusLabel =
    label ??
    (variant === 'code'
      ? t('正在读取内容…', 'Reading content…')
      : variant === 'cards'
        ? t('正在加载数据…', 'Loading data…')
        : t('正在同步…', 'Syncing…'))
  const padX = inset ? 20 : 0

  if (variant === 'inline') {
    return (
      <Animated.View
        accessibilityRole="progressbar"
        accessibilityLiveRegion="polite"
        style={[
          styles.row,
          {
            paddingHorizontal: padX,
            paddingVertical: 12,
            gap: 9,
            opacity: enter,
          },
        ]}
      >
        <ThinkingOrb size={16} color={c.accent} />
        <ShimmerLabel text={statusLabel} fontSize={13.5} lineHeight={19} />
      </Animated.View>
    )
  }

  const tone = c.hover
  const softTone = c.surface

  return (
    <Animated.View
      accessibilityRole="progressbar"
      accessibilityLiveRegion="polite"
      style={{
        paddingHorizontal: padX,
        paddingVertical: 14,
        gap: 14,
        opacity: enter,
      }}
    >
      <View style={[styles.row, { gap: 8 }]}>
        <ThinkingOrb size={15} color={c.accent} />
        <ShimmerLabel text={statusLabel} fontSize={13} lineHeight={18} />
      </View>

      {variant === 'code' ? (
        <Animated.View style={{ opacity }} pointerEvents="none">
          <SurfaceCard style={{ padding: 14, gap: 10, borderRadius: 16 }}>
            <View style={[styles.row, { justifyContent: 'space-between', paddingBottom: 4 }]}>
              <SkeletonBar width="36%" height={11} radius={5} color={tone} />
              <SkeletonBar width={48} height={10} radius={5} color={softTone} />
            </View>
            <SkeletonBar width="88%" height={11} radius={5} color={softTone} />
            <SkeletonBar width="74%" height={11} radius={5} color={softTone} />
            <SkeletonBar width="92%" height={11} radius={5} color={tone} />
            <SkeletonBar width="62%" height={11} radius={5} color={softTone} />
            <SkeletonBar width="80%" height={11} radius={5} color={softTone} />
          </SurfaceCard>
        </Animated.View>
      ) : variant === 'cards' ? (
        <Animated.View style={{ gap: 12, opacity }} pointerEvents="none">
          {(['72%', '58%'] as const).map((w, idx) => (
            <SurfaceCard key={idx} style={{ padding: 16, gap: 10, borderRadius: 18 }}>
              <View style={[styles.row, { justifyContent: 'space-between' }]}>
                <SkeletonBar width="34%" height={11} radius={5} color={softTone} />
                <SkeletonBar width={44} height={11} radius={5} color={softTone} />
              </View>
              <SkeletonBar width={w} height={18} radius={7} color={tone} />
              <SkeletonBar width="84%" height={11} radius={5} color={softTone} />
            </SurfaceCard>
          ))}
        </Animated.View>
      ) : (
        <Animated.View style={{ gap: 14, opacity }} pointerEvents="none">
          {([
            ['66%', '84%'],
            ['52%', '70%'],
            ['60%', '46%'],
          ] as const).map(([titleW, subW], idx) => (
            <View
              key={idx}
              style={[
                styles.row,
                {
                  gap: 12,
                  paddingVertical: 4,
                },
              ]}
            >
              <View
                style={{
                  width: 34,
                  height: 34,
                  borderRadius: 10,
                  borderCurve: 'continuous',
                  backgroundColor: softTone,
                }}
              />
              <View style={{ flex: 1, gap: 7 }}>
                <SkeletonBar width={titleW} height={13} radius={6} color={tone} />
                <SkeletonBar width={subW} height={11} radius={5} color={softTone} />
              </View>
              <SkeletonBar width={36} height={10} radius={5} color={softTone} />
            </View>
          ))}
        </Animated.View>
      )}
    </Animated.View>
  )
}

/**
 * Interactive card / image placeholder skeleton used inside RichMedia cards.
 */
export function MediaTileSkeleton({
  height = 148,
  label,
  compact = false,
}: {
  height?: number
  label?: string
  compact?: boolean
}) {
  const { c } = useKit()
  const opacity = useSkeletonPulse(true)
  if (compact) {
    return (
      <Animated.View
        pointerEvents="none"
        style={[
          StyleSheet.absoluteFill,
          styles.centered,
          { backgroundColor: c.surface, opacity, padding: 12, gap: 8 },
        ]}
      >
        <View
          style={{
            width: 30,
            height: 30,
            borderRadius: 9,
            borderCurve: 'continuous',
            backgroundColor: c.hover,
          }}
        />
        <SkeletonBar width="64%" height={9} radius={4} color={c.hover} />
      </Animated.View>
    )
  }
  return (
    <View style={{ minHeight: height, padding: 16, justifyContent: 'space-between', gap: 14 }}>
      <Animated.View pointerEvents="none" style={{ gap: 10, opacity }}>
        <SkeletonBar width="48%" height={13} radius={6} color={c.hover} />
        <SkeletonBar width="88%" height={11} radius={5} color={c.surface} />
        <SkeletonBar width="72%" height={11} radius={5} color={c.surface} />
      </Animated.View>
      {!!label && (
        <View style={[styles.row, { gap: 8 }]}>
          <ThinkingOrb size={15} color={c.accent} />
          <ShimmerLabel text={label} fontSize={12.5} lineHeight={17} />
        </View>
      )}
    </View>
  )
}

/**
 * Quiet cold-launch splash shown only when initial storage/route restoration
 * takes longer than 160ms, preventing blank white/dark flashes or raw spinners.
 */
export function LaunchSplash() {
  const { c, t, reduceMotion } = useKit()
  const visible = useDelayed(true, 160)
  const active = useMotionActive(visible)
  const enter = useRef(new Animated.Value(0)).current
  const breathe = useRef(new Animated.Value(0)).current

  useEffect(() => {
    if (!visible) return
    if (reduceMotion) {
      enter.setValue(1)
      return
    }
    Animated.timing(enter, {
      toValue: 1,
      duration: 220,
      easing: Easing.out(Easing.cubic),
      useNativeDriver: true,
      isInteraction: false,
    }).start()
  }, [visible, reduceMotion, enter])

  useEffect(() => {
    if (!active) {
      breathe.setValue(0)
      return
    }
    const loop = Animated.loop(
      Animated.sequence([
        Animated.timing(breathe, {
          toValue: 1,
          duration: 1300,
          easing: Easing.inOut(Easing.sin),
          useNativeDriver: true,
          isInteraction: false,
        }),
        Animated.timing(breathe, {
          toValue: 0,
          duration: 1300,
          easing: Easing.inOut(Easing.sin),
          useNativeDriver: true,
          isInteraction: false,
        }),
      ]),
    )
    loop.start()
    return () => loop.stop()
  }, [active, breathe])

  if (!visible) return <View style={[styles.page, { backgroundColor: c.bg }]} />

  return (
    <View style={[styles.page, styles.centered, { backgroundColor: c.bg }]}>
      <Animated.View
        style={[
          styles.centered,
          {
            gap: 16,
            opacity: enter,
            transform: [
              {
                scale: enter.interpolate({
                  inputRange: [0, 1],
                  outputRange: [0.95, 1],
                }),
              },
            ],
          },
        ]}
      >
        <View style={[styles.centered, { width: 68, height: 68 }]}>
          <Animated.View
            pointerEvents="none"
            style={{
              position: 'absolute',
              width: 64,
              height: 64,
              borderRadius: 22,
              borderCurve: 'continuous',
              backgroundColor: c.soft,
              borderWidth: StyleSheet.hairlineWidth,
              borderColor: c.softLine,
              opacity: active
                ? breathe.interpolate({ inputRange: [0, 1], outputRange: [0.55, 0.95] })
                : 0.75,
              transform: [
                {
                  scale: active
                    ? breathe.interpolate({ inputRange: [0, 1], outputRange: [0.94, 1.06] })
                    : 1,
                },
              ],
            }}
          />
          <Logo size={34} />
        </View>
        <View style={[styles.row, { gap: 7 }]}>
          <ThinkingOrb size={14} color={c.accent} />
          <ShimmerLabel
            text={t('正在准备…', 'Preparing…')}
            fontSize={13}
            lineHeight={18}
            color={c.muted}
            highlightColor={c.text}
          />
        </View>
      </Animated.View>
    </View>
  )
}

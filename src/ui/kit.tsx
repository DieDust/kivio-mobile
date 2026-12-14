import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useLayoutEffect,
  useRef,
  useState,
  type ElementRef,
  type RefObject,
  type ReactNode,
} from 'react'
import {
  AccessibilityInfo,
  BackHandler,
  ActivityIndicator,
  KeyboardAvoidingView,
  Modal,
  Platform,
  Animated,
  I18nManager,
  type ActivityIndicatorProps,
  ScrollView,
  StatusBar,
  StyleSheet,
  Text,
  TextInput,
  View,
  useColorScheme,
  useWindowDimensions,
  type TextInputProps,
  type TextProps,
} from 'react-native'
import { useFocusEffect } from '@react-navigation/native'
import { SafeAreaView } from 'react-native-safe-area-context'
import { useLocales } from 'expo-localization'
import { ChevronLeft, ChevronRight, Search, X, type LucideIcon } from 'lucide-react-native'
import Svg, { Path } from 'react-native-svg'
import { momo } from '../generated/momo'
import { FocusColor, FocusablePressable as Pressable, useSegmentTrack, useSheetDrag } from './gestures'
import { haptic, setActivityLanguage, setNavigationAppearance } from '../system'
import { transport } from '../../modules/kivio-transport'

import { light, night } from './palette'
import { rowLayout, type DirectoryKind } from './rowLayout'
export { light, night } from './palette'

type Preferences = {
  theme: 'system' | 'light' | 'dark'
  language: 'system' | 'zh' | 'en'
  taskTab: 0 | 1
  haptics: boolean
  resume: boolean
}
const defaults: Preferences = {
  theme: 'light',
  language: 'system',
  taskTab: 0,
  haptics: true,
  resume: true,
}
export type Translate = (zh: string, en: string) => string
type Kit = {
  c: typeof light
  t: Translate
  dark: boolean
  zh: boolean
  reduceMotion: boolean
  preferencesReady: boolean
  feedback: typeof haptic
  settings: Preferences
  change: (patch: Partial<Preferences>) => void
  notice: (message: string) => void
}
type PressTarget = RefObject<ElementRef<typeof View> | null>
const FocusReturn = createContext<RefObject<PressTarget | null> | null>(null)
export function useCommandOrigin() {
  const source = useContext(FocusReturn)
  return useCallback(
    (button: ElementRef<typeof View> | null) => {
      if (source) source.current = { current: button ?? TextInput.State.currentlyFocusedInput() ?? null }
    },
    [source],
  )
}

export function usePress(press?: () => void, intent?: () => void) {
  const source = useContext(FocusReturn)
  const ref = useRef<ElementRef<typeof View>>(null)
  return {
    ref,
    onPress: () => {
      if (source) source.current = ref
      press?.()
    },
    // Let scrolling claim a touch before starting speculative reads.
    delayHoverIn: 180,
    onHoverIn: intent,
    onPressIn: intent,
    unstable_pressDelay: intent ? 65 : undefined,
  }
}

const Context = createContext<Kit | null>(null)
export function useKit() {
  const value = useContext(Context)
  if (!value) throw new Error('KitProvider missing')
  return value
}

export function KitProvider({ children }: { children: ReactNode }) {
  const source = useRef<PressTarget | null>(null)
  const system = useColorScheme()
  const languages = useLocales()
  const [settings, set] = useState(defaults)
  const save = useRef(Promise.resolve())
  const live = useRef(defaults)
  const [message, notice] = useState('')
  const [preferencesReady, loaded] = useState(false)
  const [reduceMotion, reduce] = useState(true)
  useEffect(() => {
    let changed = false
    AccessibilityInfo.isReduceMotionEnabled()
      .then((value) => {
        if (!changed) reduce(value)
      })
      .catch(() => {})
    const sub = AccessibilityInfo.addEventListener('reduceMotionChanged', (value) => {
      changed = true
      reduce(value)
    })
    transport
      .read('ui-settings')
      .then((raw) => {
        if (!raw || live.current !== defaults) return
        const data = JSON.parse(raw)
        set(
          (live.current = {
            theme: data?.theme === 'system' || data?.theme === 'dark' ? data.theme : 'light',
            language: data?.language === 'zh' || data?.language === 'en' ? data.language : 'system',
            taskTab: data?.taskTab === 1 ? 1 : 0,
            haptics: data?.haptics !== false,
            resume: data?.resume !== false,
          }),
        )
      })
      .catch(() => {})
      .finally(() => loaded(true))
    return () => {
      changed = true
      sub.remove()
    }
  }, [])
  useEffect(() => {
    if (!message) return
    const timer = setTimeout(() => notice(''), 5600)
    return () => clearTimeout(timer)
  }, [message])
  const dark = settings.theme === 'system' ? system === 'dark' : settings.theme === 'dark'
  useEffect(() => setNavigationAppearance(dark), [dark])
  const zh = settings.language === 'system' ? languages[0]?.languageCode === 'zh' : settings.language === 'zh'
  useEffect(() => setActivityLanguage(zh), [zh])
  const t: Translate = useCallback((a, b) => (zh ? a : b), [zh])
  const change = useCallback(
    (patch: Partial<Preferences>) => {
      set((live.current = { ...live.current, ...patch }))
      const next = JSON.stringify(live.current)
      save.current = save.current
        .then(() => transport.write('ui-settings', next))
        .catch(() => notice(t('未能保存偏好设置', 'Could not save preferences')))
    },
    [t],
  )
  const c = dark ? night : light
  const feedback = useCallback<typeof haptic>((kind) => {
    if (live.current.haptics) haptic(kind)
  }, [])
  const kit = useMemo(
    () => ({ c, t, dark, zh, settings, change, notice, reduceMotion, preferencesReady, feedback }),
    [c, t, dark, zh, settings, change, reduceMotion, preferencesReady, feedback],
  )
  return (
    <FocusReturn.Provider value={source}>
      <Context.Provider value={kit}>
        <FocusColor.Provider value={c.accent}>
          <StatusBar barStyle={dark ? 'light-content' : 'dark-content'} />
          <SafeAreaView style={{ flex: 1, backgroundColor: c.bg }}>
            {/* RN calculates max(0, frame.bottom - keyboard.screenY) on each layout,
          including Android edge-to-edge and devices that already resized. */}
            <KeyboardAvoidingView style={{ flex: 1 }} behavior="padding">
              <View style={{ flex: 1 }}>{children}</View>
              {!!message && (
                <Pressable
                  accessibilityRole="alert"
                  accessibilityLiveRegion="polite"
                  onPress={() => notice('')}
                  style={{
                    position: 'absolute',
                    top: 8,
                    right: 12,
                    left: 12,
                    maxWidth: 540,
                    alignSelf: 'center',
                    borderRadius: 14,
                    backgroundColor: c.text,
                    padding: 16,
                    flexDirection: 'row',
                    alignItems: 'center',
                    gap: 12,
                  }}
                >
                  <Text style={[styles.body, { flex: 1, color: c.bg }]}>{message}</Text>
                  <X color={c.bg} size={18} />
                </Pressable>
              )}
            </KeyboardAvoidingView>
          </SafeAreaView>
        </FocusColor.Provider>
      </Context.Provider>
    </FocusReturn.Provider>
  )
}

// The action locks immediately. Only the progress decoration waits.
export function useDelayed(active: boolean, delay = 160) {
  const [visible, set] = useState(false)
  useEffect(() => {
    if (!active) {
      set(false)
      return
    }
    const timer = setTimeout(() => set(true), delay)
    return () => clearTimeout(timer)
  }, [active, delay])
  return active && visible
}
export function DelayedSpinner(props: ActivityIndicatorProps) {
  const visible = useDelayed(true)
  return (
    <ActivityIndicator {...props} animating={visible} style={[props.style, !visible && { opacity: 0 }]} />
  )
}

const forward = I18nManager.isRTL ? { transform: [{ scaleX: -1 }] } : undefined
export const touch = Platform.OS === 'ios' ? 44 : 48
export const styles = StyleSheet.create({
  page: { flex: 1 },
  pad: { padding: 16, gap: 12 },
  row: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  wrap: { flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', gap: 8 },
  headline: { fontSize: 28, lineHeight: 36, fontWeight: '700', letterSpacing: -0.7 },
  title: { fontSize: 17, lineHeight: 24, fontWeight: '600', letterSpacing: -0.18 },
  body: { fontSize: 16, lineHeight: 24 },
  label: { fontSize: 15, lineHeight: 22, fontWeight: '500' },
  meta: { fontSize: 13, lineHeight: 18, fontVariant: ['tabular-nums'] },
  mono: { fontSize: 13, lineHeight: 20, fontFamily: Platform.OS === 'ios' ? 'Menlo' : 'monospace' },
  centered: { justifyContent: 'center', alignItems: 'center' },
})
export function Txt({
  kind = 'body',
  style,
  ...rest
}: TextProps & { kind?: 'headline' | 'title' | 'body' | 'label' | 'meta' | 'mono' }) {
  const { c } = useKit()
  const title = kind === 'headline' || kind === 'title'
  return (
    <Text
      textBreakStrategy={title ? 'balanced' : undefined}
      lineBreakStrategyIOS={title ? 'standard' : undefined}
      {...rest}
      style={[styles[kind], { color: kind === 'meta' ? c.muted : c.text }, style]}
    />
  )
}
// Kivio website/assets/kivio-mark.svg, viewBox 0 0 100 100.
const markPath =
  'M58.95 24.69L55.38 25.45L52.2 26.58L49.0 28.25L46.31 30.16L44.12 32.05L40.08 36.14L31.11 45.61L30.9 45.92L30.96 46.28L32.43 48.05L33.7 48.95L35.33 49.41L37.1 49.14L37.99 48.7L39.05 47.86L44.2 42.7L47.29 40.1L48.96 39.06L50.82 38.22L52.45 37.69L54.27 37.34L56.17 37.26L58.07 37.36L61.26 38.21L64.65 39.95L68.04 42.54L73.43 47.46L76.15 49.62L78.69 51.13L81.22 52.12L82.75 52.47L85.46 52.73L97.65 52.72L98.0 52.58L97.92 52.25L88.95 41.16L83.91 35.35L80.56 31.91L77.41 29.37L75.27 27.98L73.14 26.87L71.02 26.01L68.33 25.2L64.31 24.57L61.87 24.51ZM2.04 46.95L1.94 47.15L2.1 47.45L11.18 59.8L15.38 65.09L18.44 68.27L21.12 70.49L24.78 72.78L28.59 74.37L32.07 75.2L35.84 75.49L39.32 75.19L43.13 74.16L46.83 72.44L49.74 70.48L52.09 68.49L54.91 65.61L62.42 57.4L66.44 53.0L67.04 52.13L65.93 50.62L64.45 49.39L62.95 48.94L61.35 49.04L60.39 49.4L59.43 50.07L52.2 57.49L50.18 59.27L48.27 60.6L45.88 61.76L43.35 62.43L40.99 62.62L38.87 62.45L36.94 61.95L35.41 61.33L32.21 59.4L29.55 57.16L22.92 50.78L21.05 49.4L18.76 48.15L16.57 47.39L13.82 46.93Z'
export function Logo({ size = 32 }: { size?: number }) {
  const { c } = useKit()
  return (
    <Svg width={size} height={size} viewBox="0 0 100 100" accessible={false}>
      <Path d={markPath} fill={c.accent} />
    </Svg>
  )
}
export function Avatar({ id, size = 36, color }: { id: string; size?: number; color?: string }) {
  const shape = Object.hasOwn(momo, id) ? momo[id] : momo.seahorse
  const ink = color && /^#[a-f0-9]{6}$/i.test(color) ? color : shape.defaultColor
  const veryLight =
    [1, 3, 5].reduce(
      (l, pos, index) => l + [0.2126, 0.7152, 0.0722][index] * parseInt(ink.slice(pos, pos + 2), 16),
      0,
    ) >
    0.72 * 255
  return (
    <Svg width={size} height={size} viewBox="16 16 208 208" accessible={false}>
      <Path
        d={shape.bodyD}
        fill={ink}
        stroke={veryLight ? '#c4cbd6' : undefined}
        strokeWidth={veryLight ? 4 : 0}
      />
      {shape.eyes.map((eye, i) => (
        <Path key={i} d={eye} fill={veryLight ? '#1e293b' : '#f3efe6'} />
      ))}
    </Svg>
  )
}

type Action = { label: string; onPress: () => void; disabled?: boolean; busy?: boolean }
export function Button({
  label,
  onPress,
  disabled,
  busy,
  selected,
  variant = 'primary',
  expanded,
  icon: Icon,
}: Action & {
  selected?: boolean
  expanded?: boolean
  variant?: 'primary' | 'secondary' | 'danger' | 'plain'
  icon?: LucideIcon
}) {
  const { c } = useKit()
  const press = usePress(onPress)
  const progress = useDelayed(!!busy)
  const fg = disabled
    ? c.muted
    : variant === 'primary'
      ? c.onAccent
      : variant === 'danger'
        ? c.danger
        : variant === 'plain'
          ? c.accent
          : c.text
  const bg = disabled
    ? c.hover
    : variant === 'primary'
      ? c.accent
      : variant === 'plain'
        ? 'transparent'
        : selected === false
          ? c.bg
          : c.surface
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      accessibilityState={{ disabled: disabled || busy, busy, selected, expanded }}
      disabled={disabled || busy}
      {...press}
      style={({ pressed }) => [
        styles.row,
        styles.centered,
        {
          minHeight: touch,
          minWidth: touch,
          maxWidth: '100%',
          paddingHorizontal: variant === 'plain' ? 8 : 16,
          paddingVertical: 10,
          backgroundColor: pressed && variant === 'plain' ? c.soft : bg,
          borderWidth: selected === false && !disabled ? 1 : 0,
          borderColor: c.strong,
          borderRadius: 10,
          opacity: pressed ? 0.82 : 1,
        },
      ]}
    >
      {Icon && (progress ? <ActivityIndicator size="small" color={fg} /> : <Icon size={18} color={fg} />)}
      {!Icon && progress && <ActivityIndicator style={{ position: 'absolute' }} color={fg} />}
      <Txt
        kind="label"
        style={{ color: fg, textAlign: 'center', flexShrink: 1, opacity: progress && !Icon ? 0 : 1 }}
      >
        {label}
      </Txt>
    </Pressable>
  )
}
export function IconButton({
  icon: Icon,
  label,
  onPress,
  disabled,
  busy,
  color,
  fill,
  size = 22,
}: Action & { icon: LucideIcon; color?: string; fill?: string; size?: number }) {
  const { c } = useKit()
  const press = usePress(onPress)
  const progress = useDelayed(!!busy)
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      accessibilityState={{ disabled: disabled || busy, busy }}
      disabled={disabled || busy}
      {...press}
      style={({ pressed }) => [
        styles.centered,
        {
          width: touch,
          height: touch,
          borderRadius: touch / 2,
          backgroundColor: pressed ? c.hover : 'transparent',
        },
      ]}
    >
      {progress ? (
        <ActivityIndicator color={c.accent} />
      ) : (
        <View
          style={[
            styles.centered,
            { width: 36, height: 36, borderRadius: 18, backgroundColor: disabled && fill ? c.hover : fill },
          ]}
        >
          <Icon color={disabled ? c.muted : color || c.text} strokeWidth={fill ? 2.15 : 1.75} size={size} />
        </View>
      )}
    </Pressable>
  )
}
export function Header({
  title,
  subtitle,
  subtitleEllipsizeMode,
  onBack,
  right,
  left,
  onTitle,
  compact,
}: {
  title: string
  subtitle?: string
  subtitleEllipsizeMode?: TextProps['ellipsizeMode']
  onBack?: () => void
  right?: ReactNode
  left?: ReactNode
  onTitle?: () => void
  compact?: boolean
}) {
  const { t, c } = useKit()
  const { fontScale } = useWindowDimensions()
  const titlePress = usePress(onTitle)
  const detail = !!onBack || compact
  const content = (
    <>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: 4 }}>
        <Txt
          accessibilityRole="header"
          kind={detail ? 'title' : 'headline'}
          style={{ flexShrink: 1 }}
          numberOfLines={fontScale > 1.3 && !subtitle ? 2 : 1}
        >
          {title}
        </Txt>
        {!!onTitle && <ChevronRight size={16} color={c.muted} style={forward} />}
      </View>
      {!!subtitle && (
        <Txt kind="meta" numberOfLines={1} ellipsizeMode={subtitleEllipsizeMode}>
          {subtitle}
        </Txt>
      )}
    </>
  )
  return (
    <View
      style={{
        flexDirection: 'row',
        alignItems: 'center',
        paddingLeft: onBack ? 2 : 20,
        paddingRight: 8,
        minHeight: detail ? 58 : 64,
        paddingVertical: 4,
        borderBottomWidth: detail ? StyleSheet.hairlineWidth : 0,
        borderColor: c.border,
      }}
    >
      {onBack && (
        <IconButton
          icon={I18nManager.isRTL ? ChevronRight : ChevronLeft}
          label={t('返回', 'Back')}
          onPress={onBack}
        />
      )}
      {left}
      {onTitle ? (
        <Pressable
          accessibilityRole="button"
          {...titlePress}
          style={({ pressed }) => ({
            flex: 1,
            minHeight: touch,
            justifyContent: 'center',
            opacity: pressed ? 0.65 : 1,
          })}
        >
          {content}
        </Pressable>
      ) : (
        <View style={{ flex: 1 }}>{content}</View>
      )}
      {right}
    </View>
  )
}
export function Section({
  title,
  count,
  action,
  highlight,
}: {
  title: string
  count?: number
  action?: Action & { compactIcon?: LucideIcon }
  highlight?: boolean
}) {
  const { c } = useKit()
  const { fontScale, width } = useWindowDimensions()
  const pane = useContext(ListPaneWidth)
  const compact = (pane ?? width) / fontScale < 300
  const more = usePress(action?.onPress)
  return (
    <View style={[styles.row, { paddingLeft: 20, paddingRight: 8, marginTop: 16, minHeight: touch }]}>
      <View
        accessible
        accessibilityRole="header"
        style={[styles.row, { flex: 1, flexWrap: 'wrap', paddingVertical: 6 }]}
      >
        <Txt kind="title" style={{ fontWeight: '600', flexShrink: 1, letterSpacing: -0.2 }}>
          {title}
        </Txt>
        {count !== undefined && (
          <View
            style={[
              styles.centered,
              {
                minWidth: 22,
                paddingHorizontal: 6,
                paddingVertical: 2,
                borderRadius: 11,
                backgroundColor: highlight ? c.soft : c.surface,
              },
            ]}
          >
            <Txt kind="meta" style={{ fontWeight: '600', color: highlight ? c.accent : c.muted }}>
              {count}
            </Txt>
          </View>
        )}
      </View>
      {action &&
        (compact && action.compactIcon ? (
          <IconButton
            label={action.label}
            icon={action.compactIcon}
            onPress={action.onPress}
            color={c.accent}
          />
        ) : (
          <Pressable
            {...more}
            accessibilityRole="button"
            accessibilityLabel={action.label}
            disabled={action.disabled || action.busy}
            style={({ pressed }) => [
              styles.row,
              {
                gap: 2,
                minHeight: touch,
                minWidth: touch,
                maxWidth: '44%',
                justifyContent: 'flex-end',
                paddingHorizontal: 8,
                opacity: pressed ? 0.55 : 1,
              },
            ]}
          >
            <Txt kind="meta" style={{ flexShrink: 1 }}>
              {action.label}
            </Txt>
            <ChevronRight color={c.muted} size={15} strokeWidth={1.7} style={forward} />
          </Pressable>
        ))}
    </View>
  )
}

// A split view can have a compact list beside a roomy conversation.
export const ListPaneWidth = createContext<number | null>(null)
export const ListAtRoot = createContext(true)
export const SheetPresence = createContext<(delta: 1 | -1) => void>(() => {})

export function Row({
  title,
  titleLines = 1,
  context,
  preview,
  previewLines = 2,
  directory,
  metaIcon: MetaIcon,
  subtitle,
  icon: Icon,
  iconColor,
  chevron,
  onPress,
  onIntent,
  right,
  leading,
  secondary,
  disabled,
  selected,
  accessibilityLabel,
  unread,
  full,
}: {
  title: string
  titleLines?: number
  context?: string
  preview?: string
  previewLines?: number
  /** Directory results open in full. Keep their source and any action ahead of the excerpt. */
  directory?: DirectoryKind
  metaIcon?: LucideIcon
  subtitle?: string
  icon?: LucideIcon
  iconColor?: string
  chevron?: boolean
  onPress?: () => void
  onIntent?: () => void
  right?: ReactNode
  leading?: ReactNode
  secondary?: ReactNode
  disabled?: boolean
  selected?: boolean
  accessibilityLabel?: string
  unread?: boolean
  full?: boolean
}) {
  const { c } = useKit()
  const { fontScale, width } = useWindowDimensions()
  const press = usePress(onPress, onIntent)
  const pane = useContext(ListPaneWidth) ?? width
  const inset = leading ? 72 : Icon ? 52 : 20
  const available = pane - (secondary ? touch + 6 : 20) - inset
  const { stacked, actionFirst, bounded, unlimited, compactPreview } = rowLayout(
    directory,
    available,
    fontScale,
    pane < 350 && !!secondary,
    !!full,
  )
  const detail = !!(subtitle || context || preview)
  const meta = [subtitle, context].filter(Boolean).join(' · ')
  const metadata = !!meta && (
    <View style={[styles.row, { gap: 5 }]}>
      {MetaIcon && <MetaIcon size={14} color={c.muted} strokeWidth={1.65} />}
      <Txt
        kind="meta"
        numberOfLines={bounded ? 1 : unlimited || context ? undefined : 2}
        ellipsizeMode={bounded ? 'middle' : 'tail'}
        style={{ flexShrink: 1 }}
      >
        {meta}
      </Txt>
    </View>
  )
  return (
    <View
      style={{
        flexDirection: 'row',
        alignItems: 'center',
        paddingEnd: secondary ? 6 : 0,
        backgroundColor: selected ? c.soft : undefined,
      }}
    >
      <Pressable
        accessible
        accessibilityLabel={accessibilityLabel}
        accessibilityRole={onPress ? 'button' : undefined}
        accessibilityState={{ disabled, selected }}
        disabled={disabled || !onPress}
        {...press}
        style={({ pressed }) => [
          styles.row,
          {
            flex: 1,
            gap: 12,
            minHeight: detail ? 66 : touch,
            paddingStart: 20,
            paddingEnd: secondary ? 0 : 20,
            paddingVertical: directory ? 12 : detail ? 13 : 11,
            alignItems: directory ? 'flex-start' : 'center',
            backgroundColor: pressed ? c.surface : undefined,
          },
        ]}
      >
        {leading ??
          (Icon && (
            <Icon
              size={20}
              color={iconColor || c.muted}
              strokeWidth={1.75}
              style={detail ? { alignSelf: 'flex-start', marginTop: 2 } : undefined}
            />
          ))}
        <View style={{ flex: 1, gap: directory ? 3 : 4 }}>
          {actionFirst && right}
          <View style={[styles.row, { alignItems: 'flex-start' }]}>
            <Txt
              numberOfLines={unlimited ? undefined : titleLines}
              style={{
                flex: 1,
                lineHeight: 22,
                fontWeight: unread || directory === 'attention' ? '600' : '500',
                color: disabled ? c.muted : c.text,
              }}
            >
              {title}
            </Txt>
            {!stacked && !!right && (
              <View style={{ maxWidth: directory ? '42%' : '33%', alignItems: 'flex-end', paddingTop: 2 }}>
                {right}
              </View>
            )}
          </View>
          {!!directory && metadata}
          {!!preview && (
            <Txt
              numberOfLines={compactPreview ? 1 : unlimited ? undefined : previewLines}
              style={{ fontSize: 14, lineHeight: 21, color: c.secondary }}
            >
              {preview}
            </Txt>
          )}
          {!directory && metadata}
          {stacked && !actionFirst && (!bounded || !meta) && right}
        </View>
        {(chevron ?? (!right && !secondary)) && onPress && (
          <ChevronRight size={16} color={c.muted} style={forward} />
        )}
      </Pressable>
      {secondary}
      <View
        pointerEvents="none"
        style={{
          position: 'absolute',
          height: StyleSheet.hairlineWidth,
          backgroundColor: c.border,
          start: inset,
          end: 20,
          bottom: 0,
        }}
      />
    </View>
  )
}
export function Field({ label, style, ...props }: TextInputProps & { label?: string }) {
  const { c } = useKit()
  const [focused, focus] = useState(false)
  return (
    <View style={{ gap: 6 }}>
      {!!label && <Txt kind="label">{label}</Txt>}
      <TextInput
        {...props}
        accessibilityLabel={props.accessibilityLabel || label || props.placeholder}
        placeholderTextColor={c.muted}
        selectionColor={c.accent}
        onFocus={(e) => {
          focus(true)
          props.onFocus?.(e)
        }}
        onBlur={(e) => {
          focus(false)
          props.onBlur?.(e)
        }}
        style={[
          styles.body,
          {
            backgroundColor: c.bg,
            color: c.text,
            minHeight: touch,
            paddingVertical: focused ? 9 : 10,
            paddingHorizontal: focused ? 11 : 12,
            borderWidth: focused ? 2 : 1,
            borderColor: focused ? c.accent : c.strong,
            borderRadius: 10,
          },
          style,
        ]}
      />
    </View>
  )
}
export function SearchToggle({
  value,
  change,
}: {
  value: string | null
  change: (value: string | null) => void
}) {
  const { t } = useKit()
  const atRoot = useContext(ListAtRoot)
  const searching = value !== null
  useFocusEffect(
    useCallback(() => {
      if (!searching || !atRoot) return
      const back = BackHandler.addEventListener('hardwareBackPress', () => {
        change(null)
        return true
      })
      return () => back.remove()
    }, [searching, change, atRoot]),
  )
  return (
    <IconButton
      icon={searching ? X : Search}
      label={searching ? t('关闭搜索', 'Close search') : t('搜索', 'Search')}
      onPress={() => change(searching ? null : '')}
    />
  )
}

export function SearchBar({
  value,
  onChange,
  autoFocus,
  onSubmit,
  placeholder,
}: {
  value: string
  onChange: (v: string) => void
  placeholder: string
  autoFocus?: boolean
  onSubmit?: () => void
}) {
  const { c, t } = useKit()
  const [focused, focus] = useState(false)
  const { width, fontScale } = useWindowDimensions()
  const short = ((useContext(ListPaneWidth) ?? width) - 80) / fontScale < 204
  return (
    <View
      style={[
        styles.row,
        {
          marginHorizontal: 20,
          marginBottom: 8,
          paddingLeft: 12,
          minHeight: touch,
          borderRadius: 12,
          backgroundColor: focused ? c.bg : c.surface,
          borderColor: focused ? c.accent : 'transparent',
          borderWidth: 1,
        },
      ]}
    >
      <Search color={focused ? c.accent : c.muted} size={19} />
      <TextInput
        autoFocus={autoFocus}
        onSubmitEditing={onSubmit}
        onFocus={() => focus(true)}
        onBlur={() => focus(false)}
        selectionColor={c.accent}
        accessibilityLabel={placeholder}
        placeholder={short ? t('搜索', 'Search') : placeholder}
        value={value}
        autoCorrect={false}
        autoCapitalize="none"
        onChangeText={onChange}
        placeholderTextColor={c.muted}
        returnKeyType="search"
        style={[styles.body, { color: c.text, flex: 1, minHeight: touch - 2 }]}
      />
      {!!value && <IconButton icon={X} label={t('清空搜索', 'Clear search')} onPress={() => onChange('')} />}
    </View>
  )
}
export function Segments({
  items,
  index,
  onChange,
}: {
  items: string[]
  index: number
  onChange: (n: number) => void
}) {
  const { c, feedback, reduceMotion } = useKit()
  const choose = (i: number) => {
    if (i === index || i < 0 || i >= items.length) return
    feedback('select')
    onChange(i)
  }
  const slider = useSegmentTrack(items.length, index, reduceMotion, choose)
  const { width, fontScale } = useWindowDimensions()
  const compact = (useContext(ListPaneWidth) ?? width) / fontScale < 290
  return (
    <View
      {...slider.handlers}
      style={{
        paddingHorizontal: compact ? 8 : 12,
        marginBottom: 4,
        gap: compact ? 2 : 14,
        borderBottomWidth: StyleSheet.hairlineWidth,
        borderColor: c.border,
        flexDirection: 'row',
        flexWrap: 'wrap',
      }}
    >
      {items.map((label, i) => (
        <Pressable
          key={label}
          accessibilityRole="tab"
          accessibilityState={{ selected: index === i }}
          accessibilityActions={[{ name: 'increment' }, { name: 'decrement' }]}
          onAccessibilityAction={(e) => {
            if (e.nativeEvent.actionName === 'increment') choose(i + 1)
            if (e.nativeEvent.actionName === 'decrement') choose(i - 1)
          }}
          onLayout={(e) => slider.measure(i, e.nativeEvent.layout)}
          onPress={() => choose(i)}
          style={({ pressed }) => [
            styles.centered,
            {
              minWidth: touch,
              maxWidth: '100%',
              minHeight: touch,
              paddingHorizontal: 8,
              paddingVertical: 10,
              opacity: pressed ? 0.6 : 1,
            },
          ]}
        >
          <Txt
            kind="label"
            style={{
              textAlign: 'center',
              fontWeight: index === i ? '600' : '400',
              color: index === i ? c.text : c.muted,
            }}
          >
            {label}
          </Txt>
        </Pressable>
      ))}
      {slider.bottom != null && (
        <Animated.View
          pointerEvents="none"
          style={{
            position: 'absolute',
            ...(I18nManager.isRTL ? { end: 0 } : { start: 0 }),
            top: slider.bottom - 3,
            width: 24,
            height: 3,
            borderRadius: 2,
            backgroundColor: c.accent,
            transform: [{ translateX: Animated.subtract(slider.track, 12) }],
          }}
        />
      )}
    </View>
  )
}
export function Empty({
  icon: Icon,
  title,
  body,
  children,
}: {
  icon?: LucideIcon
  title: string
  body?: string
  children?: ReactNode
}) {
  const { c } = useKit()
  return (
    <View
      style={[
        styles.centered,
        {
          alignSelf: 'center',
          width: '100%',
          maxWidth: 412,
          paddingVertical: 44,
          paddingHorizontal: 24,
          gap: 10,
        },
      ]}
    >
      {Icon && (
        <View
          style={[
            styles.centered,
            { width: 64, height: 64, backgroundColor: c.soft, borderRadius: 32, marginBottom: 6 },
          ]}
        >
          <Icon color={c.accent} strokeWidth={1.65} size={30} />
        </View>
      )}
      <Txt kind="title" style={{ textAlign: 'center' }}>
        {title}
      </Txt>
      {!!body && (
        <Txt textBreakStrategy="balanced" style={{ textAlign: 'center', color: c.muted, marginBottom: 6 }}>
          {body}
        </Txt>
      )}
      {children}
    </View>
  )
}
export function Sheet({
  title,
  close,
  children,
  toolbar,
  restoreFocus,
}: {
  title: string
  close: () => void
  children: ReactNode
  toolbar?: ReactNode
  restoreFocus?: RefObject<boolean>
}) {
  const { c, t, reduceMotion } = useKit()
  const presence = useContext(SheetPresence)
  const switcher = !!toolbar
  useLayoutEffect(() => {
    if (switcher) return
    presence(1)
    return () => presence(-1)
  }, [presence, switcher])
  const drag = useSheetDrag(close, reduceMotion)
  const heading = useRef<ElementRef<typeof Text>>(null)
  const lastPress = useContext(FocusReturn)
  const [trigger] = useState(() => lastPress?.current)
  useEffect(
    () => () => {
      requestAnimationFrame(() => {
        if (restoreFocus && !restoreFocus.current) return
        const node = trigger?.current
        if (node)
          node.measureInWindow((_, __, width, height) => {
            if (width > 0 && height > 0 && trigger?.current === node) {
              node.focus()
              AccessibilityInfo.sendAccessibilityEvent(node, 'focus')
            }
          })
      })
    },
    [trigger, restoreFocus],
  )
  return (
    <Modal
      onRequestClose={close}
      transparent
      animationType={reduceMotion ? 'none' : 'fade'}
      accessibilityViewIsModal
      onAccessibilityEscape={close}
      onShow={() => {
        if (!toolbar && heading.current) AccessibilityInfo.sendAccessibilityEvent(heading.current, 'focus')
      }}
    >
      <KeyboardAvoidingView
        behavior="padding"
        style={{ flex: 1, justifyContent: 'flex-end', backgroundColor: '#00000060' }}
      >
        <Pressable
          style={StyleSheet.absoluteFill}
          accessible={false}
          focusable={false}
          importantForAccessibility="no"
          onPress={close}
        />
        <Animated.View
          onLayout={(e) => {
            drag.height.current = e.nativeEvent.layout.height
          }}
          accessibilityViewIsModal
          onAccessibilityEscape={close}
          style={{
            backgroundColor: c.bg,
            height: toolbar ? '86%' : undefined,
            maxHeight: '92%',
            borderTopLeftRadius: 22,
            borderTopRightRadius: 22,
            borderCurve: 'continuous',
            width: '100%',
            maxWidth: 600,
            alignSelf: 'center',
            transform: [{ translateY: drag.translateY }],
          }}
        >
          <SafeAreaView edges={['bottom', 'left', 'right']} style={toolbar ? styles.page : { flexShrink: 1 }}>
            <View {...drag.handlers}>
              <View
                style={{
                  alignSelf: 'center',
                  marginTop: 8,
                  width: 36,
                  height: 4,
                  borderRadius: 2,
                  backgroundColor: c.strong,
                }}
              />
              <View
                style={[
                  styles.row,
                  {
                    paddingLeft: 16,
                    paddingRight: 8,
                    paddingBottom: 4,
                    borderBottomColor: c.border,
                    borderBottomWidth: StyleSheet.hairlineWidth,
                  },
                ]}
              >
                <Text
                  ref={heading}
                  accessibilityRole="header"
                  style={[styles.title, { color: c.text, flex: 1 }]}
                  numberOfLines={2}
                >
                  {title}
                </Text>
                <IconButton icon={X} label={t('关闭', 'Close')} onPress={close} />
              </View>
            </View>
            {toolbar}
            <ScrollView
              keyboardShouldPersistTaps="handled"
              keyboardDismissMode="on-drag"
              directionalLockEnabled
              overScrollMode="never"
              contentContainerStyle={{ paddingBottom: 12 }}
            >
              {children}
            </ScrollView>
          </SafeAreaView>
        </Animated.View>
      </KeyboardAvoidingView>
    </Modal>
  )
}

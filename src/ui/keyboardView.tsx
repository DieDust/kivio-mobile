import { useSafeAreaInsets } from 'react-native-safe-area-context'
import { typingViewport, hideTypingHeader } from './adaptive'
import { windowObserver } from '../../modules/kivio-agent'
import { memo, useEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react'
import {
  Animated,
  Dimensions,
  Easing,
  Keyboard,
  Platform,
  useWindowDimensions,
  View,
  type KeyboardEvent,
} from 'react-native'
import {
  getNativeKeyboardOverlap,
  getNativeKeyboardSpacerView,
  setNativeKeyboardModalScopeDepth,
} from '../../modules/kivio-transport'
import {
  computeIosKeyboardOverlap,
  computeSpacerTargetHeight,
  normalizeKeyboardDuration,
} from './keyboardMath'

/**
 * Matches iOS UIKit `UIViewAnimationCurve` 7 (`_UIKeyboardAnimationCurve`):
 * high initial velocity off the tap (~78% travel in the first 100ms, ~94% by 162ms)
 * instead of RN 0.88 Fabric `utils.cpp`'s unimplemented linear `AnimationType::Keyboard` fallback.
 */
export const IOS_KEYBOARD_EASING = Easing.bezier(0.2, 0.9, 0.2, 1.0)

export type KeyboardFrameSnapshot = {
  open: boolean
  screenY?: number
  /** UIKit overlap. Android measures the bottom of each active surface separately. */
  height: number
  duration: number
}

let currentFrame: KeyboardFrameSnapshot = {
  open: Keyboard.isVisible(),
  screenY: Platform.OS === 'android' ? Keyboard.metrics()?.screenY : undefined,
  height: 0,
  duration: 250,
}

let openListenersInitialized = false
let modalScopeDepth = 0

const frameListeners = new Set<(frame: KeyboardFrameSnapshot) => void>()
const openBoolListeners = new Set<() => void>()

function publishFrame(next: KeyboardFrameSnapshot) {
  const prevOpen = currentFrame.open
  const prevHeight = currentFrame.height
  if (prevOpen === next.open && prevHeight === next.height && currentFrame.screenY === next.screenY) return
  currentFrame = next
  // Fire fallback animated spacers FIRST synchronously inside the native event tick before any React re-render.
  for (const fn of frameListeners) fn(next)
  if (prevOpen !== next.open) {
    for (const fn of openBoolListeners) fn()
  }
}

function ensureKeyboardListeners() {
  if (openListenersInitialized) return
  openListenersInitialized = true

  if (Platform.OS === 'ios') {
    const onFrame = (event?: KeyboardEvent) => {
      const winHeight = Dimensions.get('window').height
      const overlap = computeIosKeyboardOverlap(winHeight, event?.endCoordinates)
      publishFrame({
        open: overlap > 24,
        height: overlap,
        duration: normalizeKeyboardDuration(event?.duration),
      })
    }
    const onHide = (event?: KeyboardEvent) => {
      publishFrame({
        open: false,
        height: 0,
        duration: normalizeKeyboardDuration(event?.duration),
      })
    }
    Keyboard.addListener('keyboardWillChangeFrame', onFrame)
    Keyboard.addListener('keyboardWillShow', onFrame)
    Keyboard.addListener('keyboardWillHide', onHide)
  } else {
    const hide = () => publishFrame({ open: false, height: 0, duration: 0 })
    Keyboard.addListener('keyboardDidShow', (event) => {
      publishFrame({ open: true, height: 0, duration: 0, screenY: event.endCoordinates.screenY })
    })
    Keyboard.addListener('keyboardDidHide', hide)
    windowObserver?.addListener('onWindowImeHidden', hide)
  }
}

export function enterKeyboardModalScope() {
  modalScopeDepth++
  if (Platform.OS === 'ios') setNativeKeyboardModalScopeDepth(modalScopeDepth)
  return () => {
    modalScopeDepth = Math.max(0, modalScopeDepth - 1)
    if (Platform.OS === 'ios') setNativeKeyboardModalScopeDepth(modalScopeDepth)
  }
}

export function getKeyboardFrame(): KeyboardFrameSnapshot {
  ensureKeyboardListeners()
  return currentFrame
}

function subscribeOpenBool(listener: () => void) {
  ensureKeyboardListeners()
  openBoolListeners.add(listener)
  return () => {
    openBoolListeners.delete(listener)
  }
}

function subscribeFrame(listener: () => void) {
  ensureKeyboardListeners()
  frameListeners.add(listener)
  return () => { frameListeners.delete(listener) }
}
export function usePopupKeyboard() {
  return useSyncExternalStore(subscribeFrame, getKeyboardFrame)
}
export function useTypingViewport() {
  const { height, fontScale } = useWindowDimensions()
  const { top } = useSafeAreaInsets()
  const usable = typingViewport(height,top,usePopupKeyboard())
  return { usable, hideHeader: hideTypingHeader(usable,fontScale) }
}

const androidTop = () => getKeyboardFrame().screenY
export function useAndroidImeTop() {
  return useSyncExternalStore(subscribeFrame, androidTop)
}

const noopSubscribe = () => () => {}
const falseSnapshot = () => false
const openSnapshot = () => getKeyboardFrame().open

/**
 * Lightweight keyboard visibility hook decoupled from `KitContext`.
 * Pass `enabled = false` when the caller doesn't currently depend on keyboard state
 * so opening/closing the keyboard triggers zero re-renders of that component.
 */
export function useKeyboardOpen(enabled = true): boolean {
  return useSyncExternalStore(
    enabled ? subscribeOpenBool : noopSubscribe,
    enabled ? openSnapshot : falseSnapshot,
  )
}

export type KeyboardBottomSpacerProps = {
  baseInset?: number
  backgroundColor?: string
  active?: boolean
  inModal?: boolean
  reduceMotion?: boolean
}

const NativeIosKeyboardSpacer = memo(function NativeIosKeyboardSpacer({
  baseInset,
  backgroundColor,
  active,
  inModal,
  reduceMotion,
}: {
  baseInset: number
  backgroundColor?: string
  active: boolean
  inModal: boolean
  reduceMotion: boolean
}) {
  const NativeSpacer = getNativeKeyboardSpacerView()!
  // Compute initial height synchronously from native coordinator without initializing JS Keyboard listeners.
  const [initialHeight] = useState(() =>
    computeSpacerTargetHeight({
      platform: 'ios',
      baseInset,
      keyboardOverlap: getNativeKeyboardOverlap(),
      active,
      inModal,
      modalScopeDepth,
      previousHeight: baseInset,
    }),
  )
  const spacerStyle = useMemo(
    () => ({
      height: initialHeight,
      backgroundColor,
    }),
    [initialHeight, backgroundColor],
  )
  return (
    <NativeSpacer
      pointerEvents="none"
      baseInset={baseInset}
      active={active}
      inModal={inModal}
      reduceMotion={reduceMotion}
      style={spacerStyle}
    />
  )
})

const FallbackIosKeyboardSpacer = memo(function FallbackIosKeyboardSpacer({
  baseInset,
  backgroundColor,
  active,
  inModal,
  reduceMotion,
}: {
  baseInset: number
  backgroundColor?: string
  active: boolean
  inModal: boolean
  reduceMotion: boolean
}) {
  const initialTarget = computeSpacerTargetHeight({
    platform: 'ios',
    baseInset,
    keyboardOverlap: getKeyboardFrame().height,
    active,
    inModal,
    modalScopeDepth,
    previousHeight: baseInset,
  })
  const [heightAnim] = useState(() => new Animated.Value(initialTarget))
  const targetRef = useRef(initialTarget)
  const propsRef = useRef({ baseInset, active, inModal, reduceMotion })
  propsRef.current = { baseInset, active, inModal, reduceMotion }

  // Sync baseline changes (e.g. device rotation or safe-area update) when idle.
  useEffect(() => {
    const kb = getKeyboardFrame()
    const nextTarget = computeSpacerTargetHeight({
      platform: 'ios',
      baseInset,
      keyboardOverlap: kb.height,
      active,
      inModal,
      modalScopeDepth,
      previousHeight: targetRef.current,
    })
    if (nextTarget === targetRef.current) return
    targetRef.current = nextTarget
    heightAnim.stopAnimation()
    heightAnim.setValue(nextTarget)
  }, [baseInset, active, inModal, heightAnim])

  useEffect(() => {
    ensureKeyboardListeners()
    const onFrame = (frame: KeyboardFrameSnapshot) => {
      const { baseInset: base, active: isActive, inModal: isModal, reduceMotion: reduced } = propsRef.current
      if (!isActive) return
      const nextTarget = computeSpacerTargetHeight({
        platform: 'ios',
        baseInset: base,
        keyboardOverlap: frame.height,
        active: isActive,
        inModal: isModal,
        modalScopeDepth,
        previousHeight: targetRef.current,
      })
      if (nextTarget === targetRef.current) return
      targetRef.current = nextTarget
      if (reduced || frame.duration <= 0) {
        heightAnim.stopAnimation()
        heightAnim.setValue(nextTarget)
        return
      }
      Animated.timing(heightAnim, {
        toValue: nextTarget,
        duration: frame.duration,
        easing: IOS_KEYBOARD_EASING,
        useNativeDriver: false,
      }).start()
    }
    frameListeners.add(onFrame)
    return () => {
      frameListeners.delete(onFrame)
    }
  }, [heightAnim])

  return (
    <Animated.View
      pointerEvents="none"
      style={{
        height: heightAnim,
        backgroundColor,
      }}
    />
  )
})

// Android 15+ edge-to-edge windows may report adjustResize without shrinking
// the RN root. Measure the spacer's own lower edge to avoid both occlusion and
// double padding in resized windows, immersive UI, and split-screen mode.
const AndroidKeyboardSpacer = memo(function AndroidKeyboardSpacer({
  baseInset,
  active,
  inModal,
  backgroundColor,
}: Required<Omit<KeyboardBottomSpacerProps, 'backgroundColor' | 'reduceMotion'>> & {
  backgroundColor?: string
}) {
  const { width, height } = useWindowDimensions()
  const anchor = useRef<React.ElementRef<typeof View>>(null)
  const [space, setSpace] = useState(baseInset)
  useEffect(() => {
    let serial = 0
    function update() {
      const top = androidTop()
      const current = ++serial
      if (!active || !top) {
        setSpace(baseInset)
        return
      }
      anchor.current?.measureInWindow((_x, y, _w, h) => {
        if (current !== serial) return
        setSpace((previousHeight) =>
          computeSpacerTargetHeight({
            platform: 'android',
            baseInset,
            active,
            inModal,
            modalScopeDepth,
            previousHeight,
            keyboardOverlap: 0,
            androidBottom: y + h,
            androidTop: top,
          }),
        )
      })
    }
    const frame = requestAnimationFrame(() => update())
    const unsubscribe = subscribeFrame(update)
    return () => {
      serial++
      cancelAnimationFrame(frame)
      unsubscribe()
    }
  }, [baseInset, active, inModal, width, height])
  return (
    <View
      ref={anchor}
      collapsable={false}
      pointerEvents="none"
      style={{ height: active ? space : baseInset, backgroundColor }}
    />
  )
})

/**
 * Bottom keyboard & safe-area spacer.
 *
 * On iOS, delegates directly to native `KivioKeyboardSpacerView` which observes
 * `UIKeyboardWillChangeFrameNotification` on the UIKit main thread and commits a single
 * synchronous Fabric layout inside `UIView.animate` using Apple's exact keyboard curve (7)
 * at locked 120fps — eliminating all 30/250ms JS-driven per-frame Yoga layout passes.
 */
export const KeyboardBottomSpacer = memo(function KeyboardBottomSpacer({
  baseInset = 0,
  backgroundColor,
  active = true,
  inModal = false,
  reduceMotion = false,
}: KeyboardBottomSpacerProps) {
  const safeBase = Math.max(0, Math.round(baseInset))

  if (Platform.OS === 'android') {
    return (
      <AndroidKeyboardSpacer
        baseInset={safeBase}
        active={active}
        inModal={inModal}
        backgroundColor={backgroundColor}
      />
    )
  }
  if (Platform.OS !== 'ios') {
    if (safeBase === 0) return null
    return <View pointerEvents="none" style={{ height: safeBase, backgroundColor }} />
  }

  if (getNativeKeyboardSpacerView()) {
    return (
      <NativeIosKeyboardSpacer
        baseInset={safeBase}
        backgroundColor={backgroundColor}
        active={active}
        inModal={inModal}
        reduceMotion={reduceMotion}
      />
    )
  }

  return (
    <FallbackIosKeyboardSpacer
      baseInset={safeBase}
      backgroundColor={backgroundColor}
      active={active}
      inModal={inModal}
      reduceMotion={reduceMotion}
    />
  )
})

import { useCallback, useEffect, useRef, useSyncExternalStore } from 'react'
import {
  Animated,
  Dimensions,
  Easing,
  Keyboard,
  Platform,
  type KeyboardEvent,
} from 'react-native'
import { computeIosKeyboardOverlap, normalizeKeyboardDuration } from './keyboardMath'

/**
 * Matches iOS UIKit `UIViewAnimationCurve` 7 (`_UIKeyboardAnimationCurve`):
 * high initial velocity off the tap (~78% travel in the first 100ms, ~94% by 162ms)
 * instead of RN 0.88 Fabric `utils.cpp`'s unimplemented linear `AnimationType::Keyboard` fallback.
 */
export const IOS_KEYBOARD_EASING = Easing.bezier(0.2, 0.9, 0.2, 1.0)

export type KeyboardFrameSnapshot = {
  open: boolean
  /** Exact overlap height on iOS (`0` on Android where `softwareKeyboardLayoutMode: 'resize'` handles window height). */
  height: number
  duration: number
}

let currentFrame: KeyboardFrameSnapshot = {
  open: Keyboard.isVisible(),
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
  if (prevOpen === next.open && prevHeight === next.height) return
  currentFrame = next
  // Fire animated spacers FIRST synchronously inside the native event tick before any React re-render.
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
    Keyboard.addListener('keyboardDidShow', () => {
      publishFrame({ open: true, height: 0, duration: 0 })
    })
    Keyboard.addListener('keyboardDidHide', () => {
      publishFrame({ open: false, height: 0, duration: 0 })
    })
  }
}

export function enterKeyboardModalScope() {
  modalScopeDepth++
  return () => {
    modalScopeDepth = Math.max(0, modalScopeDepth - 1)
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

/**
 * Zero-re-render bottom keyboard & safe-area spacer.
 * Drives an `<Animated.View>` directly from native `keyboardWillChangeFrame` events on iOS
 * without waiting for React state commits or async `measureInWindow` microtasks.
 */
export function KeyboardBottomSpacer({
  baseInset = 0,
  backgroundColor,
  active = true,
  inModal = false,
  reduceMotion = false,
}: {
  baseInset?: number
  backgroundColor?: string
  active?: boolean
  inModal?: boolean
  reduceMotion?: boolean
}) {
  const safeBase = Math.max(0, Math.round(baseInset))
  const computeTarget = useCallback(
    (kbHeight: number, base: number) => (Platform.OS === 'ios' && kbHeight > 0 ? Math.max(base, kbHeight) : base),
    [],
  )

  const initialTarget = active ? computeTarget(getKeyboardFrame().height, safeBase) : safeBase
  const heightAnim = useRef(new Animated.Value(initialTarget)).current
  const targetRef = useRef(initialTarget)
  const propsRef = useRef({ safeBase, active, inModal, reduceMotion })
  propsRef.current = { safeBase, active, inModal, reduceMotion }

  // Sync baseline changes (e.g. device rotation or safe-area update) when idle.
  useEffect(() => {
    const kb = getKeyboardFrame()
    if (!inModal && modalScopeDepth > 0 && kb.height > 0) return
    const nextTarget = active ? computeTarget(kb.height, safeBase) : safeBase
    if (nextTarget === targetRef.current) return
    targetRef.current = nextTarget
    heightAnim.stopAnimation()
    heightAnim.setValue(nextTarget)
  }, [safeBase, active, inModal, computeTarget, heightAnim])

  useEffect(() => {
    ensureKeyboardListeners()
    const onFrame = (frame: KeyboardFrameSnapshot) => {
      const { safeBase: base, active: isActive, inModal: isModal, reduceMotion: reduced } = propsRef.current
      if (!isActive) return
      // Keep underlying screen steady when a modal Sheet opens the keyboard on top,
      // while always allowing collapse back to `base` when the keyboard dismisses.
      if (!isModal && modalScopeDepth > 0 && frame.height > 0) return
      const nextTarget = Platform.OS === 'ios' && frame.height > 0 ? Math.max(base, frame.height) : base
      if (nextTarget === targetRef.current) return
      targetRef.current = nextTarget
      if (reduced || frame.duration <= 0 || Platform.OS !== 'ios') {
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

  if (Platform.OS !== 'ios' && safeBase === 0) return null

  return (
    <Animated.View
      pointerEvents="none"
      style={{
        height: heightAnim,
        backgroundColor,
      }}
    />
  )
}

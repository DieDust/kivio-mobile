import { useCallback, useLayoutEffect, useRef } from 'react'
import { BackHandler, Platform } from 'react-native'
import { useFocusEffect } from '@react-navigation/native'

/**
 * A workspace can mount directly into an already-open project. Navigation
 * installs its own Android listener on that same commit, after the children.
 * Subscribe at the end of that commit, so the topmost page gets first refusal.
 * Programmatic transitions such as returning a quote to its chat stay untouched.
 */
export function usePageBack(enabled: boolean, back: () => boolean) {
  const live = useRef(back)
  useLayoutEffect(() => {
    live.current = back
  }, [back])
  useFocusEffect(
    useCallback(() => {
      if (!enabled || Platform.OS !== 'android') return
      let active = true
      let subscription: ReturnType<typeof BackHandler.addEventListener> | undefined
      queueMicrotask(() => {
        if (active)
          subscription = BackHandler.addEventListener('hardwareBackPress', () => active && live.current())
      })
      return () => {
        active = false
        subscription?.remove()
      }
    }, [enabled]),
  )
}

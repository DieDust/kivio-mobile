import React, { useEffect, useState } from 'react'
import { AppState, Linking, Platform } from 'react-native'
import { enableFreeze } from 'react-native-screens'
import { onPushUrl } from './modules/kivio-transport'

enableFreeze(true)
import { SafeAreaProvider, initialWindowMetrics } from 'react-native-safe-area-context'
import NetInfo from '@react-native-community/netinfo'
import UI from './src/ui'
import { parseWorkspaceUrl } from './src/ui/filters'
import type { LaunchTarget } from './src/ui'
import { mobile } from './src/core'
import { activityPublisher, observeActivityLanguage, resolveActivity } from './src/system'

// Android may attach the replacement root before detaching its predecessor on a
// configuration change. Keep one session until the last React root has left.
let roots = 0
let stopping: ReturnType<typeof setTimeout> | undefined

// Keep sockets warm across brief app switches (e.g. replying in chat or copying
// a code) while iOS background-task keepalive holds the network open.
const BACKGROUND_GRACE_MS = 25_000

export default function App() {
  const [target, setTarget] = useState<LaunchTarget>()
  const [launchReady, ready] = useState(false)
  useEffect(() => {
    ++roots
    clearTimeout(stopping)
    let live = true,
      foreground = AppState.currentState !== 'background',
      connected = true
    let suspendTimer: ReturnType<typeof setTimeout> | undefined
    let backgroundedAt: number | undefined
    const clearSuspendTimer = () => {
      if (suspendTimer !== undefined) {
        clearTimeout(suspendTimer)
        suspendTimer = undefined
      }
    }
    const publish = activityPublisher()
    let canPublish = false
    let incoming = 0
    const resolveUrl = async (url: string | null | undefined) => {
      if (!url || !live) return
      const request = ++incoming
      const workspace = parseWorkspaceUrl(url)
      if (workspace) return setTarget({ workspace })
      const next = await resolveActivity(url).catch(() => undefined)
      if (live && request === incoming && next) setTarget(next)
    }
    let resolving = Promise.resolve()
    const onUrl = (url: string | null | undefined) => (resolving = resolveUrl(url))
    const links = Linking.addEventListener('url', (e) => onUrl(e.url))
    const push = Platform.OS === 'ios' ? onPushUrl(onUrl) : undefined
    void Linking.getInitialURL()
      .then(async (url) => {
        if (!incoming) void onUrl(url)
        // A newer native intent may have overtaken getInitialURL or a slow push lookup.
        let request: Promise<void>
        do {
          request = resolving
          await request
        } while (live && request !== resolving)
      })
      .catch(() => {})
      .finally(() => {
        if (!live) return
        ready(true)
        canPublish = true
        publish(mobile.snapshot())
      })
    const lifecycle = AppState.addEventListener('change', (v) => {
      if (v === 'active') {
        const bgStart = backgroundedAt
        backgroundedAt = undefined
        const hadTimer = suspendTimer !== undefined
        clearSuspendTimer()
        if (!foreground) {
          foreground = true
          mobile.setActive(true, connected)
        } else if (hadTimer || bgStart !== undefined) {
          const elapsed = bgStart !== undefined ? Date.now() - bgStart : 0
          if (elapsed >= BACKGROUND_GRACE_MS) {
            // iOS froze the process before our JS grace timer could fire; force an
            // immediate clean reconnect instead of waiting on a dead socket timeout.
            mobile.setActive(false, connected)
            mobile.setActive(true, connected)
          } else {
            // Verify live sockets with a lightweight heartbeat without tearing down
            // healthy connections or flashing an offline state, and refresh the cloud
            // directory (debounced) so newly linked computers appear immediately.
            mobile.probe?.()
            void mobile.refreshDirectory?.().catch(() => {})
          }
        }
        if (canPublish) publish(mobile.snapshot(), true)
      } else if (v === 'background') {
        // Persist pending cache immediately in case the OS terminates us early,
        // then allow a short grace window before tearing down sockets.
        mobile.prepareBackground?.()
        if (backgroundedAt === undefined) backgroundedAt = Date.now()
        if (foreground && suspendTimer === undefined) {
          suspendTimer = setTimeout(() => {
            suspendTimer = undefined
            if (!live) return
            foreground = false
            mobile.setActive(false, connected)
          }, BACKGROUND_GRACE_MS)
        }
      }
      // Ignore transient iOS 'inactive' states (Control Center, Notification Center,
      // App Switcher, Face ID, Share Sheet) so connections stay uninterrupted.
    })
    const network = NetInfo.addEventListener((s) => {
      connected = s.isConnected !== false
      mobile.setActive(foreground, connected, s.type)
    })
    const off = mobile.subscribe(() => {
      if (canPublish) publish(mobile.snapshot())
    })
    const language = observeActivityLanguage(() => {
      if (canPublish) publish(mobile.snapshot(), true)
    })
    // Avoid opening sockets during a background launch before catalog restoration.
    mobile.setActive(foreground, connected)
    void mobile.start().catch(() => {})
    return () => {
      live = false
      clearSuspendTimer()
      links.remove()
      push?.()
      lifecycle.remove()
      network()
      off()
      language()
      roots -= 1
      if (!roots)
        stopping = setTimeout(() => {
          if (!roots) mobile.stop()
        }, 250)
    }
  }, [])
  return (
    <SafeAreaProvider initialMetrics={initialWindowMetrics}>
      <UI target={target} launchReady={launchReady} />
    </SafeAreaProvider>
  )
}

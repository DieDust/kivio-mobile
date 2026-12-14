import React, { useEffect, useState } from 'react'
import { AppState, Linking, Platform } from 'react-native'
import { onPushUrl } from './modules/kivio-transport'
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

export default function App() {
  const [target, setTarget] = useState<LaunchTarget>()
  const [launchReady, ready] = useState(false)
  useEffect(() => {
    ++roots
    clearTimeout(stopping)
    let live = true,
      foreground = AppState.currentState !== 'background',
      connected = true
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
      foreground = v === 'active'
      mobile.setActive(foreground, connected)
      if (foreground && !mobile.snapshot().ready) void mobile.refresh().catch(() => {})
      if (foreground && canPublish) publish(mobile.snapshot(), true)
    })
    const network = NetInfo.addEventListener((s) => {
      const online = s.isConnected !== false
      if (online !== connected) {
        connected = online
        mobile.setActive(foreground, connected)
      }
    })
    const off = mobile.subscribe(() => {
      if (canPublish) publish(mobile.snapshot())
    })
    const language = observeActivityLanguage(() => {
      if (canPublish) publish(mobile.snapshot(), true)
    })
    void mobile
      .start()
      .then(() => {
        if (live) mobile.setActive(foreground, connected)
      })
      .catch(() => {})
    return () => {
      live = false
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

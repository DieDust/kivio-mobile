import { useCallback, useEffect, useMemo, useReducer, useRef, useState, useSyncExternalStore } from 'react'
import { transport } from '../../modules/kivio-transport'
import { mobile, type Agent, type Chat, type Host } from '../core'
import { freshness, problem } from './flow'
import { useKit, type Translate } from './kit'
import {
  OFFLINE_BANNER_GRACE_MS,
  SYNC_BAR_DELAY_MS,
  applyOptimisticRuntimeToChat,
  clearOptimisticRuntime,
  evaluateHostConnectionDisplay,
  getOptimisticRuntime,
  isSwitchingRuntime,
  hydrateAgentCatalogFromJson,
  isTransientSyncError,
  projectHostWithLocalActivity,
  pruneAgentCatalogScopes,
  pruneOptimisticRuntimes,
  readCachedAgentCatalog,
  rememberAgentCatalog,
  serializeAgentCatalog,
  subscribeAgentCatalog,
  subscribeOptimisticRuntime,
  type HostConnectionDisplay,
} from './localStability'
import { localOutboxScope, subscribeLocalOutbox } from './optimisticTimeline'

const CATALOG_STORAGE_KEY = 'ui-agent-catalog-v1'

let catalogHydrated = false
let catalogDiskQueue = Promise.resolve()
const warmedHostKeys = new Set<string>()

function flushAgentCatalogToDisk() {
  const payload = serializeAgentCatalog()
  catalogDiskQueue = catalogDiskQueue
    .then(() => transport.write(CATALOG_STORAGE_KEY, payload))
    .catch(() => {})
}

export function hydratePersistedAgentCatalog() {
  if (catalogHydrated) return
  catalogHydrated = true
  catalogDiskQueue = catalogDiskQueue
    .then(() => transport.read(CATALOG_STORAGE_KEY))
    .catch(() => null)
    .then((raw) => {
      hydrateAgentCatalogFromJson(raw)
    })
}

export function pruneLocalStabilityCaches(validHostPairs: ReadonlySet<string>) {
  pruneOptimisticRuntimes(validHostPairs)
  if (pruneAgentCatalogScopes(validHostPairs)) {
    flushAgentCatalogToDisk()
  }
  for (const key of [...warmedHostKeys]) {
    if (!validHostPairs.has(key)) warmedHostKeys.delete(key)
  }
}

/**
 * Silently pre-warms a connected host's base agent/model catalog once per session so the very
 * first tap on New Chat (`+`) or the Model Picker renders in 0ms without a network wait.
 */
export function usePrewarmAgentCatalogs(hosts: readonly Host[]) {
  useEffect(() => {
    hydratePersistedAgentCatalog()
    for (const h of hosts) {
      if (h.status !== 'online') continue
      const pair = `${h.key}\u0000${h.environmentId}`
      if (warmedHostKeys.has(pair)) continue
      if (readCachedAgentCatalog(h.key, h.environmentId)) {
        warmedHostKeys.add(pair)
        continue
      }
      warmedHostKeys.add(pair)
      void mobile
        .agents(h.key)
        .then((agents) => {
          if (rememberAgentCatalog(h.key, h.environmentId, undefined, agents)) {
            flushAgentCatalogToDisk()
          }
        })
        .catch(() => {
          warmedHostKeys.delete(pair)
        })
    }
  }, [hosts])
}

/**
 * Stale-While-Revalidate (SWR) agent & model catalog loader:
 * - Returns cached `Agent[]` on Frame 1 (`0ms`, `busy: false`) whenever available, even offline.
 * - Silently revalidates via `mobile.agents(host.key, projectId)` when online and persists changes.
 */
export function useAgentCatalog(host: Host, projectId?: string) {
  const { t } = useKit()
  useEffect(() => {
    hydratePersistedAgentCatalog()
  }, [])

  const cached = useSyncExternalStore(
    subscribeAgentCatalog,
    useCallback(
      () => readCachedAgentCatalog(host.key, host.environmentId, projectId),
      [host.key, host.environmentId, projectId],
    ),
  )

  const online = host.status === 'online'
  const [fetching, setFetching] = useState(() => online && !cached)
  const [failure, setFailure] = useState('')
  const [seq, reload] = useReducer((n: number) => n + 1, 0)

  useEffect(() => {
    if (!online) {
      setFetching(false)
      return
    }
    let active = true
    setFetching(true)
    setFailure('')
    mobile
      .agents(host.key, projectId)
      .then((fresh) => {
        if (!active) return
        if (rememberAgentCatalog(host.key, host.environmentId, projectId, fresh)) {
          flushAgentCatalogToDisk()
        }
        setFetching(false)
        setFailure('')
      })
      .catch((err) => {
        if (!active) return
        setFetching(false)
        if (!isTransientSyncError(err) || !readCachedAgentCatalog(host.key, host.environmentId, projectId)) {
          setFailure(problem(err, t))
        }
      })
    return () => {
      active = false
    }
  }, [host.key, host.environmentId, projectId, online, seq, t])

  // The host already supplies its built-in models during connection. External
  // agent discovery can take seconds, especially on Windows. Do not persist
  // this partial list over a complete per-project catalog.
  const data = useMemo(() => {
    if (cached?.length) return cached as Agent[]
    if (!online || !host.full || !host.capabilities.mobileCatalog) return undefined
    const builtin = mobile.builtinAgents?.(host.key)
    return builtin?.length ? builtin : undefined
  }, [cached, online, host.key, host.environmentId, host.full, host.capabilities.mobileCatalog, host.tasks])
  const busy = !data && online && fetching
  const revalidating = Boolean(data) && online && fetching
  const resolvedFailure = data ? '' : online ? failure : ''
  return useMemo(
    () => ({
      data,
      busy,
      revalidating,
      failure: resolvedFailure,
      reload,
    }),
    [data, busy, revalidating, resolvedFailure],
  )
}

function sameDisplayMap(
  a: Map<string, HostConnectionDisplay>,
  b: Map<string, HostConnectionDisplay>,
): boolean {
  if (a.size !== b.size) return false
  for (const [k, v] of a) {
    const o = b.get(k)
    if (
      !o ||
      o.showSyncBar !== v.showSyncBar ||
      o.showOfflineBanner !== v.showOfflineBanner ||
      o.showRowStaleMeta !== v.showRowStaleMeta ||
      o.effectiveStatus !== v.effectiveStatus
    ) {
      return false
    }
  }
  return true
}

/**
 * Stabilizes transient foreground-return and Wi-Fi/cellular reconnect states across `Home` and
 * `Workspace` so sub-2.6s handoffs never pop offline banners or reflow list row subtitles.
 * Returns a referentially stable object unless a host's resolved connection display flags change.
 */
export function useStabilizedConnections(hosts: readonly Host[]) {
  const unhealthySinceRef = useRef(new Map<string, number>())
  const [tick, bump] = useReducer((n: number) => n + 1, 0)
  const hostsRef = useRef(hosts)
  hostsRef.current = hosts

  let statusSig = ''
  for (let i = 0; i < hosts.length; i++) {
    const h = hosts[i]!
    statusSig += `${h.key}\u0000${h.status}\u0000${h.lastSync ? 1 : 0}\n`
  }

  const prevStableRef = useRef<{
    displayByKey: Map<string, HostConnectionDisplay>
    result: {
      displayFor: (h: Host) => HostConnectionDisplay
      anySyncBar: boolean
      quietFreshness: (h: Host, t: Translate) => string
    }
  } | null>(null)

  const computed = useMemo(() => {
    const list = hostsRef.current
    const nowMs = Date.now()
    const activeKeys = new Set<string>()
    let nextWakeDelayMs: number | undefined

    for (const h of list) {
      activeKeys.add(h.key)
      if (h.status === 'online') {
        unhealthySinceRef.current.delete(h.key)
        continue
      }
      if ((h.status === 'connecting' || h.status === 'offline') && h.lastSync) {
        let since = unhealthySinceRef.current.get(h.key)
        if (since === undefined) {
          since = nowMs
          unhealthySinceRef.current.set(h.key, since)
        }
        const elapsed = Math.max(0, nowMs - since)
        if (h.status === 'connecting' && elapsed < SYNC_BAR_DELAY_MS) {
          const rem = SYNC_BAR_DELAY_MS - elapsed + 16
          nextWakeDelayMs = nextWakeDelayMs === undefined ? rem : Math.min(nextWakeDelayMs, rem)
        }
        if (elapsed < OFFLINE_BANNER_GRACE_MS) {
          const rem = OFFLINE_BANNER_GRACE_MS - elapsed + 16
          nextWakeDelayMs = nextWakeDelayMs === undefined ? rem : Math.min(nextWakeDelayMs, rem)
        }
      } else {
        unhealthySinceRef.current.delete(h.key)
      }
    }

    for (const k of [...unhealthySinceRef.current.keys()]) {
      if (!activeKeys.has(k)) unhealthySinceRef.current.delete(k)
    }

    const displayByKey = new Map<string, HostConnectionDisplay>()
    let anySyncBar = false
    for (const h of list) {
      const d = evaluateHostConnectionDisplay(h, unhealthySinceRef.current.get(h.key), nowMs)
      displayByKey.set(h.key, d)
      if (d.showSyncBar) anySyncBar = true
    }

    if (prevStableRef.current && sameDisplayMap(prevStableRef.current.displayByKey, displayByKey)) {
      return { nextWakeDelayMs, result: prevStableRef.current.result }
    }

    const displayFor = (h: Host): HostConnectionDisplay =>
      displayByKey.get(h.key) ?? evaluateHostConnectionDisplay(h, undefined, Date.now())
    const quietFreshness = (h: Host, t: Translate): string =>
      displayFor(h).showRowStaleMeta ? freshness(h, t) : ''
    const result = { displayFor, anySyncBar, quietFreshness }
    prevStableRef.current = { displayByKey, result }
    return { nextWakeDelayMs, result }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [statusSig, tick])

  useEffect(() => {
    if (computed.nextWakeDelayMs === undefined) return
    const timer = setTimeout(bump, computed.nextWakeDelayMs)
    return () => clearTimeout(timer)
  }, [computed.nextWakeDelayMs, statusSig, tick])

  return computed.result
}

/**
 * Projects active local sends and unmirrored deliveries onto `hosts` so `Home` and `Workspace`
 * immediately reflect newly sent messages and `running` state in 0ms.
 * Preserves the exact input array reference when no host has local activity so downstream
 * WeakMap caches (`directoryFeed`) hit without recomputing.
 */
export function useOptimisticHosts(hosts: readonly Host[]): Host[] {
  const [outboxTick, bumpOutbox] = useReducer((n: number) => n + 1, 0)
  useEffect(() => subscribeLocalOutbox(bumpOutbox), [])
  return useMemo(() => {
    let changed = false
    const next = hosts.map((h) => {
      const projected = projectHostWithLocalActivity(h)
      if (projected !== h) changed = true
      return projected
    })
    return changed ? next : (hosts as Host[])
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [hosts, outboxTick])
}

/**
 * Applies optimistic agent/model/reasoning changes immediately in `Conversation` & `Composer`
 * while `mobile.setRuntime` settles in the background.
 */
export function useOptimisticChatRuntime(
  host: Host,
  conversationId: string,
  chat: Chat | undefined,
): Chat | undefined {
  const scope = useMemo(
    () => localOutboxScope(host.key, host.environmentId, conversationId),
    [host.key, host.environmentId, conversationId],
  )
  const patch = useSyncExternalStore(
    subscribeOptimisticRuntime,
    useCallback(() => getOptimisticRuntime(scope), [scope]),
  )

  useEffect(() => {
    if (!patch || !chat || isSwitchingRuntime(scope)) return
    const agentMatched = chat.agentId === patch.agentId || chat.agent === patch.agentName
    const modelMatched = !patch.model || chat.model === patch.model
    const effortMatched = (chat.reasoningEffort || '') === (patch.reasoningEffort || '')
    const providerMatched = !patch.providerId || chat.providerId === patch.providerId
    if (agentMatched && modelMatched && effortMatched && providerMatched) {
      clearOptimisticRuntime(scope, patch)
    }
  }, [patch, chat, scope])

  return useMemo(() => applyOptimisticRuntimeToChat(chat, patch), [chat, patch])
}

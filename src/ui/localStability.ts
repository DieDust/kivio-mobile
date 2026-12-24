import { errorCode } from '../core/decode'
import type { Agent, Chat, Host, Thread } from '../core/types'
import { getLocalOutbox, localOutboxScope } from './optimisticTimeline'

/** Delay before showing thin top sync indicators on already-cached views (matches T3 Code Mobile). */
export const SYNC_BAR_DELAY_MS = 900

/**
 * Grace window on foreground wakeup / Wi-Fi-to-cellular handoffs when a host already has cached
 * local data (`Boolean(h.lastSync)`), preventing transient offline cards and row-subtitle jumps.
 */
export const OFFLINE_BANNER_GRACE_MS = 2600

export type HostConnectionDisplay = {
  showSyncBar: boolean
  showOfflineBanner: boolean
  showRowStaleMeta: boolean
  effectiveStatus: Host['status']
}

export function evaluateHostConnectionDisplay(
  host: Pick<Host, 'status' | 'lastSync'>,
  unhealthySinceMs: number | undefined,
  nowMs: number,
): HostConnectionDisplay {
  if (host.status === 'online') {
    return {
      showSyncBar: false,
      showOfflineBanner: false,
      showRowStaleMeta: false,
      effectiveStatus: 'online',
    }
  }
  if (
    host.status === 'upgrade' ||
    host.status === 'login' ||
    host.status === 'approval' ||
    host.status === 'mismatch' ||
    host.status === 'revoked'
  ) {
    return {
      showSyncBar: false,
      showOfflineBanner: host.status === 'upgrade',
      showRowStaleMeta: true,
      effectiveStatus: host.status,
    }
  }

  const hasCachedState = Boolean(host.lastSync)
  const elapsed = unhealthySinceMs !== undefined ? Math.max(0, nowMs - unhealthySinceMs) : 0
  const graceExpired = !hasCachedState || elapsed >= OFFLINE_BANNER_GRACE_MS

  if (host.status === 'connecting') {
    return {
      showSyncBar: !hasCachedState || elapsed >= SYNC_BAR_DELAY_MS,
      showOfflineBanner: false,
      showRowStaleMeta: graceExpired,
      effectiveStatus: graceExpired ? 'connecting' : 'online',
    }
  }

  // `offline`
  return {
    showSyncBar: false,
    showOfflineBanner: graceExpired,
    showRowStaleMeta: graceExpired,
    effectiveStatus: graceExpired ? 'offline' : 'online',
  }
}

/**
 * Errors caused by transient socket reconnects, background/foreground handoffs, or 30s RPC
 * receipt handoffs that `Session` automatically recovers from once connected.
 */
export function isTransientSyncError(err: unknown): boolean {
  const code =
    typeof err === 'string'
      ? err
      : errorCode(err) || (err instanceof Error ? err.message : '')
  return code === 'OFFLINE' || code === 'NETWORK' || code === 'STALE' || code === 'UNKNOWN'
}

// ============================================================================
// 1. Local SWR Agent & Model Catalog Cache (0ms New Chat & Model Picker)
// ============================================================================

const MAX_CATALOG_SCOPES = 24
const agentCatalogMap = new Map<string, readonly Agent[]>()
const catalogListeners = new Set<() => void>()

function emitCatalog() {
  for (const fn of catalogListeners) fn()
}

export function agentCatalogScopeKey(hostKey: string, environmentId: string, projectId?: string) {
  return `${hostKey}\u0000${environmentId}\u0000${projectId ?? ''}`
}

export function subscribeAgentCatalog(listener: () => void) {
  catalogListeners.add(listener)
  return () => {
    catalogListeners.delete(listener)
  }
}

function sanitizeAgentList(agents: readonly Agent[]): readonly Agent[] {
  return Object.freeze(
    agents.slice(0, 24).map((a) => ({
      id: a.id,
      name: a.name,
      ...(a.unavailable ? { unavailable: a.unavailable } : {}),
      models: a.models.slice(0, 120).map((m) => ({
        id: m.id,
        name: m.name,
        ...(m.providerName ? { providerName: m.providerName } : {}),
        ...(m.providerId ? { providerId: m.providerId } : {}),
        ...(Array.isArray(m.effortLevels) && m.effortLevels.length
          ? { effortLevels: m.effortLevels.slice(0, 32).filter((v) => typeof v === 'string' && v.length <= 64) }
          : {}),
      })),
    })),
  )
}

function sameAgents(a: readonly Agent[] | undefined, b: readonly Agent[]): boolean {
  if (!a || a.length !== b.length) return false
  return JSON.stringify(a) === JSON.stringify(b)
}

export function rememberAgentCatalog(
  hostKey: string,
  environmentId: string,
  projectId: string | undefined,
  agents: readonly Agent[],
): boolean {
  if (!agents.length) return false
  const clean = sanitizeAgentList(agents)
  const exactKey = agentCatalogScopeKey(hostKey, environmentId, projectId)
  const baseKey = agentCatalogScopeKey(hostKey, environmentId, undefined)
  let changed = false

  const writeKey = (k: string) => {
    const prev = agentCatalogMap.get(k)
    if (sameAgents(prev, clean)) return
    agentCatalogMap.delete(k)
    if (agentCatalogMap.size >= MAX_CATALOG_SCOPES) {
      const oldest = agentCatalogMap.keys().next().value
      if (oldest !== undefined) agentCatalogMap.delete(oldest)
    }
    agentCatalogMap.set(k, clean)
    changed = true
  }

  writeKey(exactKey)
  // Seed host-level fallback so opening a different project on the same computer is also 0ms instant
  if (projectId && !agentCatalogMap.has(baseKey)) {
    writeKey(baseKey)
  } else if (!projectId) {
    writeKey(baseKey)
  }

  if (changed) emitCatalog()
  return changed
}

export function readCachedAgentCatalog(
  hostKey: string,
  environmentId: string,
  projectId?: string,
): readonly Agent[] | undefined {
  const exact = agentCatalogMap.get(agentCatalogScopeKey(hostKey, environmentId, projectId))
  if (exact) return exact
  if (projectId) {
    return agentCatalogMap.get(agentCatalogScopeKey(hostKey, environmentId, undefined))
  }
  return undefined
}

export function serializeAgentCatalog(): string {
  return JSON.stringify({
    v: 1,
    entries: [...agentCatalogMap.entries()],
  })
}

export function hydrateAgentCatalogFromJson(raw: string | null | undefined) {
  if (!raw) return
  try {
    const parsed = JSON.parse(raw) as { v?: number; entries?: unknown }
    if (parsed?.v !== 1 || !Array.isArray(parsed.entries)) return
    let changed = false
    for (const pair of parsed.entries.slice(0, MAX_CATALOG_SCOPES)) {
      if (!Array.isArray(pair) || typeof pair[0] !== 'string' || !Array.isArray(pair[1])) continue
      const key = pair[0]
      if (agentCatalogMap.has(key)) continue
      const list = (pair[1] as Agent[]).filter(
        (a) =>
          a &&
          typeof a.id === 'string' &&
          typeof a.name === 'string' &&
          Array.isArray(a.models),
      )
      if (!list.length) continue
      agentCatalogMap.set(key, sanitizeAgentList(list))
      changed = true
    }
    if (changed) emitCatalog()
  } catch {
    // Ignore corrupt local catalog snapshot
  }
}

export function pruneAgentCatalogScopes(validHostPairs: ReadonlySet<string>): boolean {
  let changed = false
  for (const key of [...agentCatalogMap.keys()]) {
    const parts = key.split('\u0000')
    const pair = parts.length >= 2 ? `${parts[0]}\u0000${parts[1]}` : ''
    if (!validHostPairs.has(pair)) {
      agentCatalogMap.delete(key)
      changed = true
    }
  }
  if (changed) emitCatalog()
  return changed
}

export function clearAllAgentCatalogs() {
  if (!agentCatalogMap.size) return
  agentCatalogMap.clear()
  emitCatalog()
}

// ============================================================================
// 2. Optimistic Runtime Override (0ms Model / Agent / Reasoning Effort Switch)
// ============================================================================

export type OptimisticRuntimePatch = {
  agentId: string
  agentName: string
  model?: string
  providerId?: string
  reasoningEffort?: string
  appliedAt: number
}

const optimisticRuntimes = new Map<string, OptimisticRuntimePatch>()
const runtimeListeners = new Set<() => void>()

function emitRuntime() {
  for (const fn of runtimeListeners) fn()
}

export function subscribeOptimisticRuntime(listener: () => void) {
  runtimeListeners.add(listener)
  return () => {
    runtimeListeners.delete(listener)
  }
}

export function getOptimisticRuntime(scope: string): OptimisticRuntimePatch | undefined {
  return optimisticRuntimes.get(scope)
}

export function setOptimisticRuntime(scope: string, patch: OptimisticRuntimePatch) {
  optimisticRuntimes.set(scope, patch)
  emitRuntime()
}

export function clearOptimisticRuntime(scope: string, expected?: OptimisticRuntimePatch) {
  if (!optimisticRuntimes.has(scope) || (expected && optimisticRuntimes.get(scope) !== expected)) return
  optimisticRuntimes.delete(scope)
  emitRuntime()
}

// A tap updates the label immediately. The desktop serializes runtime
// requests per conversation, so coalesce intervening taps while awaiting its
// read-back. The reply to a slower earlier request must not reset a newer one.
const runtimeWrites = new Map<string, Promise<void>>()

export function isSwitchingRuntime(scope: string) {
  return runtimeWrites.has(scope)
}

export function chooseRuntime(
  scope: string,
  patch: OptimisticRuntimePatch,
  save: () => Promise<void>,
  failed: (error: unknown) => void,
) {
  const previous = runtimeWrites.get(scope)
  const write = (previous ?? Promise.resolve()).then(async () => {
    if (getOptimisticRuntime(scope) !== patch) return
    try {
      await save()
    } catch (error) {
      if (getOptimisticRuntime(scope) === patch) failed(error)
    }
  }).finally(() => {
    if (runtimeWrites.get(scope) !== write) return
    runtimeWrites.delete(scope)
    if (getOptimisticRuntime(scope) === patch) clearOptimisticRuntime(scope, patch)
    else emitRuntime()
  })
  runtimeWrites.set(scope, write)
  setOptimisticRuntime(scope, patch)
  return write
}

export function pruneOptimisticRuntimes(validHostPairs: ReadonlySet<string>) {
  let changed = false
  for (const key of [...optimisticRuntimes.keys()]) {
    try {
      const [hostKey, envId] = JSON.parse(key) as [string, string, string]
      if (!validHostPairs.has(`${hostKey}\u0000${envId}`)) {
        optimisticRuntimes.delete(key)
        changed = true
      }
    } catch {
      optimisticRuntimes.delete(key)
      changed = true
    }
  }
  if (changed) emitRuntime()
}

export function applyOptimisticRuntimeToChat(
  chat: Chat | undefined,
  patch: OptimisticRuntimePatch | undefined,
): Chat | undefined {
  if (!chat || !patch) return chat
  return {
    ...chat,
    agentId: patch.agentId,
    agent: patch.agentName,
    model: patch.model,
    providerId: patch.providerId ?? chat.providerId,
    reasoningEffort: patch.reasoningEffort,
  }
}

// ============================================================================
// 3. Optimistic Thread List Projection (0ms Home & Workspace List Updates)
// ============================================================================

function summarizePreview(text: string): string {
  return text.replace(/\s+/g, ' ').trim().slice(0, 140)
}

/**
 * Projects active local sends and unmirrored `sending`/`queued` deliveries directly onto
 * `host.threads` so navigating back to `Home` or `Workspace` immediately after sending a message
 * shows the updated preview, timestamp, and `running` status without waiting for a remote `shell_event`.
 */
export function projectHostWithLocalActivity(host: Host): Host {
  if (!host.threads.length) return host

  const updates = new Map<
    string,
    { preview?: string; updatedAt: number; markRunning: boolean }
  >()

  for (const d of host.deliveries) {
    if (d.command !== 'chat_send_message') continue
    if (d.state !== 'sending' && d.state !== 'queued') continue
    const chat = host.chats[d.conversationId]
    const alreadyMirrored = Boolean(
      d.messageId && chat?.messages.some((m) => m.id === d.messageId),
    )
    if (alreadyMirrored && d.state !== 'sending') continue
    const prev = updates.get(d.conversationId)
    const preview = d.text ? summarizePreview(d.text) : prev?.preview
    updates.set(d.conversationId, {
      preview: preview || prev?.preview,
      updatedAt: Math.max(prev?.updatedAt ?? 0, d.createdAt),
      markRunning: Boolean(prev?.markRunning) || (d.state === 'sending' && host.status === 'online'),
    })
  }

  for (const thread of host.threads) {
    const scope = localOutboxScope(host.key, host.environmentId, thread.id)
    const localItems = getLocalOutbox(scope)
    if (!localItems.length) continue
    const chat = host.chats[thread.id]
    for (const loc of localItems) {
      const mirrored = Boolean(chat?.messages.some((m) => m.id === loc.messageId))
      if (mirrored && loc.settling) continue
      const prev = updates.get(thread.id)
      const preview = summarizePreview(loc.text)
      updates.set(thread.id, {
        preview: preview || prev?.preview,
        updatedAt: Math.max(prev?.updatedAt ?? 0, loc.createdAt),
        markRunning:
          Boolean(prev?.markRunning) || (!loc.settling && host.status === 'online'),
      })
    }
  }

  if (!updates.size) return host

  let mutated = false
  const nextThreads: Thread[] = host.threads.map((thread) => {
    const patch = updates.get(thread.id)
    if (!patch) return thread
    const nextUpdatedAt = Math.max(thread.updatedAt, patch.updatedAt)
    const nextStatus = patch.markRunning ? 'running' : thread.status
    const nextPreview =
      patch.preview && patch.updatedAt >= thread.updatedAt ? patch.preview : thread.preview
    if (
      nextUpdatedAt === thread.updatedAt &&
      nextStatus === thread.status &&
      nextPreview === thread.preview &&
      !thread.unread
    ) {
      return thread
    }
    mutated = true
    return {
      ...thread,
      updatedAt: nextUpdatedAt,
      status: nextStatus,
      ...(nextPreview ? { preview: nextPreview } : {}),
      unread: false,
    }
  })

  if (!mutated) return host
  nextThreads.sort((a, b) => Number(Boolean(b.pinned)) - Number(Boolean(a.pinned)) || b.updatedAt - a.updatedAt)
  return {
    ...host,
    threads: nextThreads,
  }
}

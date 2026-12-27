import type { Host, State } from './types'

/** Route IDs are opaque authorization handles. Never derive one from a resource ID. */
export const routesOf = (state: State) => state.routes ?? state.hosts
export function linkExpired({ account, error }: Pick<State, 'account' | 'error'>) {
  return !!account && (error === 'LOGIN' || error === 'REVOKED')
}
export const routeFor = (state: State, key: string) =>
  state.hosts.find((h) => h.key === key) ?? state.routes?.find((h) => h.key === key)

export function isCloudManagedHost(host: Partial<Pick<Host, 'kind' | 'learned'>>) {
  return host.kind === 'link' || host.learned === true
}

export function deviceIdentityKey(
  host: Pick<Host, 'key' | 'environmentId' | 'hostKeyId' | 'status'> & Partial<Pick<Host, 'kind' | 'learned'>>,
) {
  if (host.status === 'mismatch') return JSON.stringify([host.key])
  if (host.hostKeyId) return JSON.stringify([host.environmentId, host.hostKeyId])
  if (isCloudManagedHost(host) && host.environmentId) return 'cloud:' + host.environmentId
  return JSON.stringify([host.key])
}

export function matchesDeviceFilter(
  host: Pick<Host, 'key' | 'environmentId' | 'hostKeyId' | 'status'> & Partial<Pick<Host, 'kind' | 'learned'>>,
  filter: string | null,
) {
  if (!filter) return false
  if (deviceIdentityKey(host) === filter) return true
  if (host.status !== 'mismatch' && isCloudManagedHost(host) && !!host.environmentId) {
    if (filter === 'cloud:' + host.environmentId) return true
    if (!host.hostKeyId && filter.startsWith('[')) {
      try {
        const parsed: unknown = JSON.parse(filter)
        if (
          Array.isArray(parsed) &&
          parsed.length === 2 &&
          parsed[0] === host.environmentId &&
          typeof parsed[1] === 'string'
        ) {
          return true
        }
      } catch {
        // Ignore malformed filter strings
      }
    }
  }
  return false
}

export function activeRouteFor(state: State, key: string, exactOnly = false): Host | undefined {
  const exact = routeFor(state, key)
  if (!exact || exactOnly || exact.status === 'online' || exact.status === 'mismatch') return exact
  const failover = state.hosts.find(
    (peer) =>
      peer.key !== exact.key &&
      sameDevice(exact, peer) &&
      peer.status === 'online' &&
      peer.directoryReady !== false,
  )
  return failover ?? exact
}

export function resourceKey(host: Host, type: string, id: string) {
  // A pre-upgrade route has no authenticated identity until the first reconnect.
  return JSON.stringify([host.hostKeyId ? host.environmentId : [host.environmentId, host.key], type, id])
}

export function sameDevice(a: Host, b: Host) {
  if (a.key === b.key) return true
  if (a.status === 'mismatch' || b.status === 'mismatch') return false
  if (!a.environmentId || a.environmentId !== b.environmentId) return false
  if (a.hostKeyId && b.hostKeyId) return a.hostKeyId === b.hostKeyId
  return isCloudManagedHost(a) && isCloudManagedHost(b)
}

// Between verified routes prefer a live, caught-up view. Keep the selected route on
// ties so a late handshake cannot replace a live directory with an older snapshot.
// Never union fields, capabilities, unread counts, drafts or cursors.
function rank(h: Host) {
  if (h.status === 'online') return h.directoryReady === false ? 5 : 6
  if (h.status === 'approval') return 4
  if (h.lastSync) return 3
  return h.status === 'connecting' ? 2 : 1
}

export interface DeviceSelectionOptions {
  readonly preferredByDevice?: ReadonlyMap<string, string>
  readonly flapCooldownUntilByRoute?: ReadonlyMap<string, number>
  readonly now?: number
}

export function devices(routes: Host[], previous: Host[] = [], options?: DeviceSelectionOptions) {
  if (routes.length < 2) return routes
  const cloudPinByEnv = new Map<string, string>()
  for (const h of routes) {
    if (isCloudManagedHost(h) && h.environmentId && h.hostKeyId && h.status !== 'mismatch') {
      if (!cloudPinByEnv.has(h.environmentId)) cloudPinByEnv.set(h.environmentId, h.hostKeyId)
    }
  }
  const effectiveDeviceId = (h: Host) => {
    if (h.status !== 'mismatch' && !h.hostKeyId && isCloudManagedHost(h) && h.environmentId) {
      const pin = cloudPinByEnv.get(h.environmentId)
      if (pin) return JSON.stringify([h.environmentId, pin])
    }
    return deviceIdentityKey(h)
  }
  const selected = new Map<string, Host>()
  const active = new Set(previous.map((h) => h.key))
  const now = options?.now ?? Date.now()
  const cooling = (key: string) => (options?.flapCooldownUntilByRoute?.get(key) ?? 0) > now
  for (const h of routes) {
    const id = effectiveDeviceId(h)
    const old = selected.get(id)
    if (!old) {
      selected.set(id, h)
      continue
    }
    const nextRank = rank(h)
    const oldRank = rank(old)
    if (nextRank > oldRank) {
      selected.set(id, h)
      continue
    }
    if (nextRank < oldRank) continue
    const hCooling = cooling(h.key)
    const oldCooling = cooling(old.key)
    if (hCooling !== oldCooling) {
      if (!hCooling) selected.set(id, h)
      continue
    }
    const preferred = options?.preferredByDevice?.get(id)
    if (preferred && (preferred === h.key || preferred === old.key)) {
      if (preferred === h.key) selected.set(id, h)
      continue
    }
    if (active.has(h.key) || (!active.has(old.key) && h.kind === 'link' && old.kind !== 'link')) {
      selected.set(id, h)
    }
  }
  return selected.size === routes.length ? routes : [...selected.values()]
}

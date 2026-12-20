import type { Host, State } from './types'

/** Route IDs are opaque authorization handles. Never derive one from a resource ID. */
export const routesOf = (state: State) => state.routes ?? state.hosts
export const routeFor = (state: State, key: string) =>
  state.hosts.find((h) => h.key === key) ?? state.routes?.find((h) => h.key === key)

export function deviceIdentityKey(host: Pick<Host, 'key' | 'environmentId' | 'hostKeyId' | 'status'>) {
  return host.hostKeyId && host.status !== 'mismatch'
    ? JSON.stringify([host.environmentId, host.hostKeyId])
    : JSON.stringify([host.key])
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
  return (
    a.key === b.key ||
    (!!a.hostKeyId &&
      a.hostKeyId === b.hostKeyId &&
      a.environmentId === b.environmentId &&
      a.status !== 'mismatch' &&
      b.status !== 'mismatch')
  )
}

// Between verified routes prefer a live, caught-up view. Keep the selected route on
// ties so a late handshake cannot replace a live directory with an older snapshot.
// Never union fields, capabilities, unread counts, drafts or cursors.
function rank(h: Host) {
  if (h.status === 'online') return h.directoryReady === false ? 4 : 5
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
  const selected = new Map<string, Host>()
  const active = new Set(previous.map((h) => h.key))
  const now = options?.now ?? Date.now()
  const cooling = (key: string) => (options?.flapCooldownUntilByRoute?.get(key) ?? 0) > now
  for (const h of routes) {
    const id = deviceIdentityKey(h)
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

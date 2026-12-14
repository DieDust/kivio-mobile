import type { Host, State } from '../core/types'
import type { Host as Registration } from '../../modules/kivio-transport'

type Device = Pick<Host, 'key' | 'environmentId' | 'kind' | 'status'>
type Catalog = { account: State['account']; hosts: Device[]; routes?: Device[] }
export type PairTarget = Pick<Registration, 'id' | 'environmentId'>
type Attempt = {
  candidates: Pick<Device, 'key' | 'environmentId'>[]
  account: State['account']
}

// Only an explicit sign-in, pairing or first discovery arms a success message.
// Never treat hydration, a matching computer name or a later reconnect as a new pairing.
export function newConnection(before: Catalog, after: Catalog, paired?: PairTarget): Attempt | undefined {
  if (!paired && !after.account) return
  const candidates = (after.routes ?? after.hosts)
    .filter((h) =>
      paired
        ? h.kind === 'direct' && h.key === paired.id && h.environmentId === paired.environmentId
        : h.kind === 'link' &&
          !(before.routes ?? before.hosts).some((old) => old.key === h.key && old.environmentId === h.environmentId),
    )
    .map(({ key, environmentId }) => ({ key, environmentId }))
  if (candidates.length) return { candidates, account: paired ? null : after.account }
}

export function connectionResult(attempt: Attempt | undefined, state: Catalog) {
  if (!attempt) return
  const { account, candidates } = attempt
  if (account && (account.email !== state.account?.email || account.relay !== state.account?.relay)) return
  const matches = (state.routes ?? state.hosts).filter(
    (h) =>
      h.kind === (account ? 'link' : 'direct') &&
      candidates.some((row) => row.key === h.key && row.environmentId === h.environmentId),
  )
  const connected = matches.find((h) => h.status === 'online')
  if (connected) return { connected }
  if (matches.some((h) => h.status === 'connecting' || h.status === 'approval')) return { connected: null }
}

// Cached work stays available while reconnecting. A new phone sees only the
// relevant steps until a computer authorizes access.
export function setupOnly(hosts: Pick<Host, 'status' | 'lastSync'>[]) {
  return hosts.every((h) => h.status === 'approval' || (h.status === 'connecting' && !h.lastSync))
}

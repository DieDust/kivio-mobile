import type { NearbyComputer } from '../../modules/kivio-transport/nearby'

type Discovery = {
  browse?: () => Promise<NearbyComputer[]>
  link?: () => Promise<void>
  reload: () => Promise<void>
  current: () => boolean
  onNearby: (rows: NearbyComputer[]) => void
}

/**
 * The local network and the account are independent sources. Show unpaired
 * computers as soon as NSD returns. Wait for both before declaring no results.
 * A refresh of the local catalog invalidates in-flight Link snapshots, so it
 * must follow discovery when an authenticated peer has changed address.
 */
export async function discoverComputers({ browse, link, reload, current, onNearby }: Discovery) {
  const [lan, cloud] = await Promise.allSettled([
    (async () => {
      const rows = browse ? await browse() : []
      if (current()) onNearby(rows)
      return rows
    })(),
    (async () => link?.())(),
  ])
  if (!current()) return
  const rows = lan.status === 'fulfilled' ? lan.value : []
  const moved = rows.some((row) => row.relocated)
  if (moved) await reload()
  if (!current()) return
  return {
    rows,
    moved,
    lanError: lan.status === 'rejected' ? lan.reason ?? new Error('LAN_DISCOVERY') : undefined,
    linkError: cloud.status === 'rejected' ? cloud.reason ?? new Error('NETWORK') : undefined,
  }
}

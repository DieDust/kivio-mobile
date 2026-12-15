import type { Host } from '../core/types'
import { isPlain } from '../core/journal'
import type { Page, TabName } from './flow'
import { needsAuth } from './feed'

export const tabs: TabName[] = ['Home', 'Bots', 'Workspace', 'Tasks', 'Settings']
export type Place = {
  tab: TabName
  detail?: {
    key: string
    environment: string
    kind: 'chat' | 'bot' | 'automation' | 'schedule'
    id: string
  }
}

function safe(value: unknown): value is string {
  return typeof value === 'string' && value.length > 0 && value.length <= 512 && isPlain(value)
}

export function readPlace(raw: string | null): Place {
  const fallback: Place = { tab: 'Home' }
  if (!raw || raw.length > 4096) return fallback
  try {
    const saved = JSON.parse(raw)
    if (!tabs.includes(saved?.tab)) return fallback
    const tab = saved.tab,
      d = saved.detail
    if (
      !d ||
      !safe(d.key) ||
      !safe(d.environment) ||
      !safe(d.id) ||
      !['chat', 'bot', 'automation', 'schedule'].includes(d.kind)
    )
      return { tab }
    return { tab, detail: { key: d.key, environment: d.environment, id: d.id, kind: d.kind } }
  } catch {
    return fallback
  }
}

// No arbitrary routes, typed content, approvals, run IDs, or executable actions.
export function rememberPlace(tab: TabName, page: Page | undefined, hosts: Host[]): Place {
  if (!page || !(page.name === 'chat' || page.name === 'bot' || page.name === 'task')) return { tab }
  if (page.name === 'chat' && (page.fromEvent || page.notificationId || page.interactionId)) return { tab }
  const host = hosts.find((h) => h.key === page.hostId)
  const id = page.name === 'chat' ? page.conversationId : page.id
  if (!host || needsAuth(host) || ![id, host.key, host.environmentId].every(safe)) return { tab }
  return {
    tab,
    detail: {
      key: host.key,
      environment: host.environmentId,
      id,
      kind: page.name === 'task' ? page.kind : page.name,
    },
  }
}

export function resumePage(place: Place, hosts: Host[]): Page | undefined {
  const d = place.detail
  if (!d) return
  const h = hosts.find((h) => h.key === d.key && h.environmentId === d.environment)
  if (!h || needsAuth(h) || h.status === 'upgrade') return
  const hostId = h.key,
    id = d.id
  if (d.kind === 'chat') {
    if (h.threads.some((x) => x.id === id && !x.archived))
      return { name: 'chat', hostId, conversationId: id }
  } else if (d.kind === 'bot') {
    if (h.bots.some((b) => b.id === id)) return { name: 'bot', hostId, id }
  } else if (h.tasks.some((t) => t.id === id && t.kind === d.kind)) {
    return { name: 'task', hostId, id, kind: d.kind }
  }
}

import type { Host } from '../core/types'
import type { Page, TabName } from './flow'
import { matchesTerms, searchTerms, type WorkspaceFilter } from './filters'
import { resolveComposePage, type ComposeMemory } from './newConversation'
import { setupOnly } from './connectionState'
import { resolveTarget } from './routes'
import type { DesktopTool } from './phoneRemote'

// Keep app links and launcher shortcuts free of machine identifiers, paths, text,
// commands and grants. A public URL can take you only to a first-party screen.
const shortcuts = [
  'new',
  'projects',
  'sets',
  'tasks',
  'bots',
  'computers',
  'pending',
  'terminal',
  'files',
  'diff',
] as const
export type QuickAction = (typeof shortcuts)[number]

export function parseQuickUrl(input: string, local: boolean): QuickAction | undefined {
  const prefix = local ? 'kiviolocal://quick/' : 'kiviomobile://quick/'
  if (input.length > 48 || !input.startsWith(prefix)) return
  return shortcuts.find((s) => input === prefix + s)
}

type Route = { tab: TabName; filter?: WorkspaceFilter } | { page: Page }

export function quickRoute(action: QuickAction, hosts: Host[], memory: ComposeMemory, stage: number): Route {
  const shortcut = action === 'terminal' || action === 'files' || action === 'diff'
  // The directory can hydrate before the first successful sync. Keep the
  // destination while a paired computer connects. Its rows still require a
  // live directory with sufficient rights.
  if (setupOnly(hosts) && !(shortcut && hosts.some((h) => h.status === 'connecting'))) return { tab: 'Home' }
  if (action === 'computers') return { tab: 'Settings' }
  switch (action) {
    case 'new':
      return { page: resolveComposePage(hosts, memory) }
    case 'projects':
    case 'sets':
      return { tab: 'Workspace', filter: { index: action === 'sets' ? 2 : 1, status: 'all', query: '' } }
    case 'tasks':
      return { tab: 'Tasks' }
    case 'bots':
      return { tab: 'Bots' }
    case 'pending':
      return { page: { name: 'feed', section: 'pending' } }
    case 'terminal':
    case 'files':
    case 'diff':
      return stage >= (action === 'terminal' ? 3 : 2)
        ? { page: { name: 'quickTools', tool: action } }
        : { tab: 'Workspace' }
  }
}

export type ToolRow = {
  key: string
  hostId: string
  environment: string
  peer?: string
  title: string
  device: string
  id: string
  project?: string
  detail?: string
  updated: number
}
export function toolAvailability(host: Host, tool: DesktopTool) {
  if (host.status === 'offline') return 'offline'
  if (host.status === 'connecting' || (host.status === 'online' && host.directoryReady === false))
    return 'connecting'
  if (host.status !== 'online') return 'authorization'
  if (tool === 'terminal' && !(host.full && host.writable)) return 'readOnly'
  return 'available'
}

export function toolsAvailable(host: Host, tool: DesktopTool) {
  return toolAvailability(host, tool) === 'available'
}

export function toolHostId(h: Host) {
  return JSON.stringify([h.key, h.environmentId, h.hostKeyId])
}

// The retry button must not move under a finger when a computer comes
// online. Preserve the order by route identity, independent of reachability.
export function toolHosts(hosts: Host[]) {
  return hosts
    .map((host) => ({ host, id: toolHostId(host) }))
    .sort((a, b) => (a.id === b.id ? 0 : a.id < b.id ? -1 : 1))
}

export function retryToolHost(current: Host[], old: Host) {
  const host = current.find((h) => toolHostId(h) === toolHostId(old))
  return host?.status === 'offline' && old.status === 'offline' ? host.key : undefined
}

export function toolRows(hosts: Host[], tool: DesktopTool, query: string) {
  const terms = searchTerms(query)
  const rows: ToolRow[] = []
  for (const h of hosts) {
    if (!toolsAvailable(h, tool)) continue
    const device = h.label || h.machine
    const projects = new Map(h.projects.map((p) => [p.id, p.name]))
    for (const chat of h.threads) {
      if (chat.archived) continue
      const detail = chat.projectId ? projects.get(chat.projectId) : undefined
      if (!matchesTerms(terms, device, chat.title, detail)) continue
      rows.push({
        key: JSON.stringify([h.key, h.environmentId, h.hostKeyId, chat.id]),
        hostId: h.key,
        environment: h.environmentId,
        peer: h.hostKeyId,
        device,
        id: chat.id,
        title: chat.title,
        project: chat.projectId,
        detail,
        updated: chat.updatedAt,
      })
    }
  }
  return rows.sort((a, b) => b.updated - a.updated || a.key.localeCompare(b.key))
}

// Re-check the live directory on a tap. The same row can be stale after a
// re-pair, archive, project move, host switch or authorization downgrade.
export function openToolRow(hosts: Host[], row: ToolRow, tool: DesktopTool) {
  const host = hosts.find((h) => h.key === row.hostId)
  if (!host || !toolsAvailable(host, tool)) return
  const chat = host.threads.find((t) => t.id === row.id)
  if (!chat || chat.projectId !== row.project || chat.title !== row.title) return
  return resolveTarget(host, {
    hostId: row.hostId,
    phoneEnvironment: row.environment,
    phonePeer: row.peer,
    conversationId: row.id,
    phoneDock: tool,
  })
}

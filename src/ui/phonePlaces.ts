import type { Group, Host, Thread, Pending } from '../core/types'
import type { SavedWork } from './savedWork'
import type { PhonePage } from './phoneSelection'
import type { Target } from './flow'
import { matchesTerms, searchTerms } from './filters'

export const roots = ['chat', 'bots', 'computers', 'settings'] as const
export type PhoneRoot = (typeof roots)[number]
export type DirectoryTab = 'recent' | 'project' | 'set'
export function readDirectory(value: unknown): DirectoryTab {
  return value === 'project' || value === 'set' ? value : 'recent'
}
export function isPhoneRoot(page: unknown): page is PhoneRoot {
  return roots.some((name) => name === page)
}
export function launchPhone(resume: boolean, last: unknown): PhoneRoot {
  return resume && isPhoneRoot(last) ? last : 'chat'
}

export const homeFor: Record<PhonePage, PhoneRoot> = {
  Home: 'chat',
  Workspace: 'computers',
  Bots: 'bots',
  Settings: 'settings',
}
export function rootTab(from: PhoneRoot): PhonePage {
  return (Object.keys(homeFor) as PhonePage[]).find((id) => homeFor[id] === from) ?? 'Home'
}

export type Place = {
  host: string
  environment: string
  peer?: string
  kind: 'all' | 'project' | 'set'
  id: string
}

// Saved navigation is an inert reference, not a connection, command, prompt or path.
export function readPlace(value: unknown): Place | undefined {
  if (!value || typeof value !== 'object') return
  const { host, environment, peer, kind, id } = value as Partial<Place>
  const valid = (v: unknown): v is string =>
    typeof v === 'string' && !!v.trim() && v.length <= 400 && !/[\u0000-\u001f]/.test(v)
  if (!valid(host) || !valid(environment) || (peer !== undefined && !valid(peer))) return
  if (kind !== 'all' && kind !== 'project' && kind !== 'set') return
  if (typeof id !== 'string' || (kind === 'all' ? id !== '' : !valid(id))) return
  return { host, environment, peer, kind, id }
}

export function place(host: Host, kind: Place['kind'] = 'all', id = ''): Place {
  return { host: host.key, environment: host.environmentId, peer: host.hostKeyId || undefined, kind, id }
}

export function samePlace(a?: Place, b?: Place) {
  return (
    !!a &&
    !!b &&
    a.host === b.host &&
    a.environment === b.environment &&
    a.peer === b.peer &&
    a.kind === b.kind &&
    a.id === b.id
  )
}

// Project and set tabs both retain the root workspace. An explicit "All chats"
// selection must therefore also switch the right pane back to the recent list.
export function workspaceIndexChange(at: Place, selected?: Place, tab: DirectoryTab = 'recent') {
  if (samePlace(at, selected) && (at.kind !== 'all' || tab === 'recent')) return
  const computerDirectory: DirectoryTab = at.kind === 'all' ? 'recent' : at.kind
  return { workspace: at, computerDirectory }
}

export function hostFor(hosts: readonly Host[], at: Place) {
  const same = hosts.filter((h) => h.environmentId === at.environment && (!at.peer || h.hostKeyId === at.peer))
  // Only transfer across connection routes when the device's authenticated
  // identity and its environment are both the same. Never match by name.
  return same.find((h) => h.key === at.host) ?? (at.peer && same.length === 1 ? same[0] : undefined)
}

/** Only an explicit removal may forget a vanished peer. Transient disconnects keep their bookmark. */
export function afterRemovingRoute(saved: Place | undefined, removed: Host, remaining: readonly Host[]) {
  if (!saved || !hostFor([removed], saved)) return saved
  const other = hostFor(remaining, saved)
  return other ? place(other, saved.kind, saved.id) : undefined
}

export function matchesPlace(p: Place, t: Thread) {
  if (t.archived) return false
  if (p.kind === 'project') return t.projectId === p.id
  if (p.kind === 'set') return t.setId === p.id
  return true
}

const hasDirectory = (host: Host) => host.status === 'online' && host.directoryReady !== false

export function defaultPlace(hosts: readonly Host[]) {
  const h = hosts.find(hasDirectory) ?? hosts[0]
  return h && place(h)
}

// The directory resolves routes to the same authenticated computer. The
// device menu must never contain a project, set or conversation reference.
export function deviceChoices(hosts: readonly Host[], status: (host: Host) => string) {
  return hosts.map(host => ({
    at: place(host),
    name: host.label || host.machine,
    detail: [host.label && host.machine !== host.label && host.machine, status(host)].filter(Boolean).join(' · '),
  }))
}

export function switchedDevice(hosts: readonly Host[], current: Place, next: Place) {
  if (next.kind !== 'all') return
  const target = hosts.find(host => samePlace(place(host), next))
  if (!target) return
  // Selecting this computer again keeps its current folder in view.
  return target === hostFor(hosts, current) ? current : place(target)
}

export type Choice = { at: Place; name: string; machine: string; status: Host['status'] }
export function workspaceChoices(hosts: readonly Host[], all: string) {
  const choices: Choice[] = []
  for (const host of hosts) {
    const machine = host.label || host.machine
    const add = (at: Place, name: string) => choices.push({ at, name, machine, status: host.status })
    add(place(host), all)
    if (isPrivate(host)) continue
    for (const p of host.sets) add(place(host, 'set', p.id), p.name)
    for (const p of host.projects) add(place(host, 'project', p.id), p.name)
  }
  return choices
}
const isPrivate = (host: Host) => ['login', 'revoked', 'approval', 'mismatch', 'upgrade'].includes(host.status)
// A search must never reveal the old directory of a locked or offline host.
export function workspaceSections(hosts: readonly Host[], all: string, query = '') {
  const terms = searchTerms(query)
  return hosts.flatMap((host) => {
    const online = hasDirectory(host)
    const options = online ? workspaceChoices([host], all) : [{ at: place(host), name: all }]
    const items = options.filter(({ name }) => matchesTerms(terms, host.label, host.machine, name))
    return items.length ? [{ host, online, items }] : []
  })
}

/** Desktop-generated titles sometimes repeat the preview, truncated to fit.
 * Keep one readable line per fact, including on small tablet sidebars. */
export function sessionPreview(name: string, preview?: string) {
  const note = preview?.trim()
  if (!note) return undefined
  const title = name.trim()
  const start = title.replace(/(?:…+|\.{3})$/, '').trim()
  return note === title || (start.length >= 12 && start !== title && note.startsWith(start))
    ? undefined : note
}

// Match Desktop's Sidebar. A bot's home conversation can lack its own botId.
function visibleConversation(host: Host, at = place(host)) {
  const homes = new Set(host.bots?.flatMap(bot => bot.homeConversationId ? [bot.homeConversationId] : []))
  return (thread: Thread) => !thread.botId && !homes.has(thread.id) && matchesPlace(at, thread)
}

// Count each ordinary chat once in recent and once in each applicable category.
// Counts cover the full loaded directory, independent of folding or preview size.
export function workspaceCounts(host: Host): (at: Place) => number {
  if (!hasDirectory(host)) return () => 0
  const visible = visibleConversation(host)
  const totals = new Map<string, number>()
  const add = (key: string) => totals.set(key, (totals.get(key) ?? 0) + 1)
  for (const thread of host.threads) {
    if (!visible(thread)) continue
    add('all:')
    if (thread.projectId) add('project:' + thread.projectId)
    if (thread.setId) add('set:' + thread.setId)
  }
  return (at) => totals.get(at.kind + ':' + at.id) ?? 0
}

export type DesktopSession = { thread: Thread; request?: Pending }
export function agentSessions(host: Host, chats: Thread[], work?: SavedWork) {
  const pending = new Map<string, Pending>()
  if (host.status === 'online' && host.inboxReady !== false)
    for (const p of host.pending) {
      if (p.ownerKey && p.ownerKey !== host.key) continue
      const first = pending.get(p.conversationId)
      if (!first || first.createdAt > p.createdAt) pending.set(p.conversationId, p)
    }
  const rank = ({ request, thread }: DesktopSession) =>
    request ? 0 : work?.get(thread.id) === 'review' ? 1 : thread.status === 'running' ? 2 :
    work?.has(thread.id) ? 3 : thread.pinned ? 4 : 5
  return chats
    .map((thread) => ({ thread, request: pending.get(thread.id) }))
    .sort(
      (a, b) =>
        rank(a) - rank(b) ||
        (a.request && b.request
          ? a.request.createdAt - b.request.createdAt
          : b.thread.updatedAt - a.thread.updatedAt),
    )
}

export type ComputerRow =
  | { key: string; type: 'folder'; at: Place; group: Group; count: number; expandable: boolean; expanded: boolean }
  | { key: string; type: 'more'; count: number; expanded: boolean }
  | ({ key: string; type: 'chat'; nested: boolean; context?: string } & DesktopSession)

// A category only changes presentation. It never selects a workspace for
// opening a terminal or creating a chat. Limit the index to the current host.
export function computerRows(
  host: Host,
  at: Place,
  sessions: readonly DesktopSession[],
  query: string,
  toggled: ReadonlySet<string>,
  selected?: string,
  tab: DirectoryTab = 'recent',
): ComputerRow[] {
  if (!hasDirectory(host) || !hostFor([host], at)) return []
  const terms = searchTerms(query)
  const rows: ComputerRow[] = []
  const keyFor = (type: string, id: string) =>
    JSON.stringify([host.key, host.environmentId, host.hostKeyId, type, id])
  type Chat = Extract<ComputerRow, { type: 'chat' }>
  const folders = (groups: Group[]) =>
    new Map(groups.map((group) => [group.id, { group, chats: [] as Chat[] }]))
  const index = { project: folders(host.projects), set: folders(host.sets) }
  if (at.kind !== 'all' && !index[at.kind].has(at.id)) return []
  const view = at.kind === 'all' ? tab : 'recent'
  const visible = visibleConversation(host, at)
  for (const session of sessions) {
    const { thread, request } = session
    if (!visible(thread)) continue
    const p = thread.projectId ? index.project.get(thread.projectId) : undefined
    const s = thread.setId ? index.set.get(thread.setId) : undefined
    if (!matchesTerms(terms, thread.title, thread.preview, thread.agent, p?.group.name, s?.group.name,
      request?.title, request?.questions?.[0]?.prompt)) continue
    const item: Chat = {
      key: keyFor('chat', thread.id),
      type: 'chat',
      nested: view !== 'recent',
      context: at.kind === 'all' && view === 'recent'
        ? [p?.group.name, s?.group.name].filter(Boolean).join(' · ')
        : undefined,
      ...session,
    }
    if (view === 'recent') rows.push(item)
    else (view === 'project' ? p : s)?.chats.push(item)
  }
  if (view === 'recent') return rows

  // A chat that belongs to both groups appears exactly once in each tab.
  // Search opens matching folders temporarily, preserving manual choices.
  for (const { group, chats } of index[view].values()) {
    const count = chats.length
    if (!count && !matchesTerms(terms, group.name)) continue
    const key = keyFor(view, group.id)
    const expanded = count > 0 && (!!terms.length || !toggled.has(key))
    rows.push({ key, type: 'folder', at: place(host, view, group.id), group, count, expandable: count > 0, expanded })
    if (!expanded) continue
    const preview = 5
    const more = keyFor(view + '-more', group.id)
    const revealSelected = !!selected && chats.some((c, i) => i >= preview && c.thread.id === selected)
    const full = !!terms.length || toggled.has(more) || revealSelected
    for (let i = 0; i < count && (full || i < preview); i++) rows.push(chats[i])
    if (!terms.length && !revealSelected && count > preview)
      rows.push({ key: more, type: 'more', count: count - preview, expanded: full })
  }
  return rows
}

export function folderToggles(rows: readonly ComputerRow[]) {
  const groups = rows.filter((r): r is Extract<ComputerRow, { type: 'folder' }> =>
    r.type === 'folder' && r.expandable)
  const collapse = groups.some(r => r.expanded)
  return {
    collapse,
    available: groups.length > 0,
    apply(previous: ReadonlySet<string>) {
      const next = new Set(previous)
      for (const item of groups) {
        if (collapse) next.add(item.key)
        else next.delete(item.key)
      }
      return next
    },
  }
}

export function writableDirectory(host: Host | undefined, at: Place) {
  return !!host?.hostKeyId && host.status === 'online' && host.directoryReady === true && host.writable &&
    samePlace(place(host), at)
}

export function newDesktopChat(host: Host, at: Place): Target | undefined {
  if (host.status !== 'online' || !host.writable || host.directoryReady === false || !hostFor([host], at))
    return
  const route = { hostId: host.key, phoneEnvironment: host.environmentId, phonePeer: host.hostKeyId }
  if (at.kind === 'all') return { ...route, phoneNew: true }
  if (at.kind === 'project' && host.projects.some((p) => p.id === at.id))
    return { ...route, phoneProjectId: at.id }
  if (at.kind === 'set' && host.sets.some((p) => p.id === at.id)) return { ...route, phoneSetId: at.id }
}

// A route may be online before its first directory arrives. Do not show
// "workspace removed" or offer the old machine's tools during that gap.
export function workspacePhase(host: Host | undefined, missing: boolean, refreshing = false) {
  if (!host) return 'removed'
  if (host.status === 'connecting' || (host.status === 'offline' && refreshing)) return 'connecting'
  if (host.status === 'offline') return 'offline'
  if (host.status !== 'online') return 'attention'
  if (host.directoryReady === false) return 'syncing'
  return missing ? 'missing' : 'ready'
}

export function workspaces(hosts: readonly Host[], saved?: Place) {
  const at = saved ?? defaultPlace(hosts)
  if (!at) return
  const host = hostFor(hosts, at)
  // A removed folder is not permission to pick the next similarly named project.
  const group =
    at.kind === 'all'
      ? undefined
      : (host && !isPrivate(host) ? (at.kind === 'project' ? host.projects : host.sets) : undefined)?.find(
          (g) => g.id === at.id,
        )
  const missing = !host || (at.kind !== 'all' && !group)
  const ready = workspacePhase(host, missing) === 'ready'
  const chats =
    !host || missing || isPrivate(host)
      ? []
      : host.threads
          .filter((t) => matchesPlace(at, t))
          .sort((a, b) => Number(!!b.pinned) - Number(!!a.pinned) || b.updatedAt - a.updatedAt)
  return { host, at, group, missing, ready, chats }
}

// Offline recovery uses the same membership as the online directory. Bot
// drafts remain accessible from the device root, separate from normal chats.
export function savedWorkspaceSections(workspace: ReturnType<typeof workspaces>, work: SavedWork) {
  const host = workspace?.host
  if (!workspace || !host || (host.status !== 'offline' && host.status !== 'connecting')) return []
  const ordinary = visibleConversation(host)
  const chats: Thread[] = []
  const bots: Thread[] = []
  for (const thread of workspace.chats) {
    if (!work.has(thread.id)) continue
    if (ordinary(thread)) chats.push(thread)
    else if (workspace.at.kind === 'all') bots.push(thread)
  }
  return [{ key: 'chats', data: chats }, { key: 'bots', data: bots }].filter((section) => section.data.length)
}

import type { Group, Host, Thread } from '../core/types'

export type FirstTarget = { group: Group; set: boolean }

export function starterTarget(
  host: Pick<Host, 'key' | 'environmentId' | 'hostKeyId' | 'status' | 'writable' | 'directoryReady'>,
  id: string, agent?: string, bot?: string, project?: string, set?: string,
) {
  if (!host.writable || host.status !== 'online' || host.directoryReady === false) return ''
  return JSON.stringify([host.key, host.environmentId, host.hostKeyId, id, agent, bot, project, set])
}

type Directory = Pick<Host, 'threads'> & Partial<Pick<Host, 'bots' | 'chats'>>

// Desktop can identify a bot conversation by its home ID alone. A directory
// change and the corresponding loaded chat can arrive in either order. Don't
// share even a title or preview until both agree on its owner and workspace.
export function desktopThreadFilter(host: Directory, bot = '') {
  const otherHomes = new Set<string>()
  let ownHome: string | undefined
  for (const entry of host.bots ?? []) {
    if (!entry.homeConversationId) continue
    if (bot && entry.id === bot) ownHome = entry.homeConversationId
    else otherHomes.add(entry.homeConversationId)
  }
  return (row: Thread) => {
    if (row.archived || otherHomes.has(row.id)) return false
    const homeOwner = row.id === ownHome ? bot : ''
    if ((row.botId || homeOwner) !== bot) return false
    const chat = host.chats?.[row.id]
    return !chat || (chat.id === row.id && !chat.archived && (chat.botId || homeOwner) === bot &&
      (chat.projectId || '') === (row.projectId || '') && (chat.setId || '') === (row.setId || ''))
  }
}

export function firstTargets(host: Directory & Pick<Host, 'projects' | 'sets'>): FirstTarget[] {
  const last = new Map<string, number>()
  const visible = desktopThreadFilter(host)
  for (const item of host.threads) {
    if (!visible(item)) continue
    const key = item.setId ? 's:' + item.setId : 'p:' + item.projectId
    last.set(key, Math.max(last.get(key) || 0, item.updatedAt))
  }
  const rank = (item: FirstTarget) => last.get((item.set ? 's:' : 'p:') + item.group.id) || 0
  return [
    ...host.projects.map((group) => ({ group, set: false })),
    ...host.sets.map((group) => ({ group, set: true })),
  ]
    .sort((a, b) => rank(b) - rank(a))
    .slice(0, 5)
}

export function projectRecents(host: Directory, groupId?: string, set = false, limit = 2) {
  if (!groupId) return []
  const visible = desktopThreadFilter(host)
  return host.threads
    .filter(
      (row) =>
        visible(row) && (set ? row.setId === groupId : !row.setId && row.projectId === groupId),
    )
    .sort((a, b) => b.updatedAt - a.updatedAt)
    .slice(0, limit)
}

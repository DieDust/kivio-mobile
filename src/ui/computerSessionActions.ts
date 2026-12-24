import type { Host, Mobile, State, Thread } from '../core/types'

type Commands = Pick<Mobile, 'renameConversation' | 'pinConversation' | 'archiveConversation' | 'deleteConversation'>
type Client = Commands & Pick<Mobile, 'snapshot'>

// Keep the selected grant, not just a conversation ID. A directory refresh can
// switch between Link and Direct, including while a confirmation is visible.
export function computerSessionTarget(host: Host, thread: Thread) {
  const { key, kind, environmentId, hostKeyId } = host
  const { id, createdAt, projectId, setId, botId, title } = thread
  return { key, kind, environmentId, hostKeyId, id, createdAt, projectId, setId, botId, title, pinned: !!thread.pinned }
}

export type ComputerSessionTarget = ReturnType<typeof computerSessionTarget>
export type ComputerSessionAction =
  | { type: 'rename'; title: string }
  | { type: 'pin' }
  | { type: 'archive' | 'delete'; confirmed: boolean }

export function computerSession(state: State, target: ComputerSessionTarget, api: Commands) {
  if (!state.ready || !target.key || !target.environmentId || !target.id) return
  const host = state.hosts.find((h) => h.key === target.key)
  if (
    !host || host.status !== 'online' || host.directoryReady === false ||
    host.kind !== target.kind || host.environmentId !== target.environmentId || host.hostKeyId !== target.hostKeyId
  ) return
  const thread = host.threads.find((x) => x.id === target.id)
  if (
    !thread || thread.archived || thread.createdAt !== target.createdAt ||
    thread.projectId !== target.projectId || thread.setId !== target.setId || thread.botId !== target.botId ||
    thread.title !== target.title || !!thread.pinned !== target.pinned
  ) return

  const { id } = thread
  const writable = host.writable && host.capabilities.commandReceipts === true &&
    host.capabilities.commandStatusLookup === true
  const protectedHome = host.bots.some((b) => b.homeConversationId === id)
  // Use the full snapshot here: directory projections omit drafts and outbox.
  const working = thread.status === 'running' || !!host.chats[id]?.runId ||
    host.pending.some((p) => p.conversationId === id) ||
    !!host.drafts[id]?.trim() || !!host.uploads[id]?.length ||
    host.deliveries.some((d) => d.conversationId === id &&
      ['queued', 'sending', 'paused', 'unknown'].includes(d.state))
  return {
    terminal: host.full && writable,
    copy: !!thread.title.trim(),
    rename: writable && !!api.renameConversation,
    pin: writable && !!(thread.projectId || thread.setId) && !!api.pinConversation,
    archive: writable && !protectedHome && !!api.archiveConversation,
    delete: writable && !protectedHome && !!api.deleteConversation,
    working,
  }
}

// Revalidate just before the RPC, even if the onPress handler came from a
// previous render. No await between reading the grant and dispatching.
export async function applyComputerSessionAction(api: Client, target: ComputerSessionTarget, action: ComputerSessionAction) {
  const current = computerSession(api.snapshot(), target, api)
  if (!current || !current[action.type]) return false
  const { key, id } = target
  switch (action.type) {
    case 'rename': {
      const clean = action.title.trim()
      if (!clean || clean.length > 240 || clean === target.title.trim()) return false
      await api.renameConversation!(key, id, clean)
      break
    }
    case 'pin':
      await api.pinConversation!(key, id, !target.pinned)
      break
    case 'archive':
      if (!action.confirmed || current.working) return false
      await api.archiveConversation!(key, id, true)
      break
    case 'delete':
      if (!action.confirmed || current.working) return false
      await api.deleteConversation!(key, id)
      break
  }
  return true
}

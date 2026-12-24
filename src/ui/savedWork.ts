import type { Host } from '../core/types'
import type { Page, Target } from './flow'
import { isPausedDraft } from './optimisticTimeline'

// Project only workflow state. Never put a draft, an attachment or a pending
// command's payload into a desktop directory, search row or navigation target.
export type SavedKind = 'review' | 'queued' | 'draft'
export type SavedWork = ReadonlyMap<string, SavedKind>
const empty: SavedWork = new Map()

function eligible(h: Host | undefined) {
  return (
    h?.environmentId &&
    h.hostKeyId &&
    (h.status === 'offline' || h.status === 'connecting' || h.status === 'online')
  )
}
function hasChat(h: Host, id: string) {
  const chat = h.chats?.[id]
  return !!chat && chat.id === id && !chat.archived
}

export function localWork(h?: Host): SavedWork {
  if (!h || !eligible(h)) return empty
  const work = new Map<string, SavedKind>()
  for (const [id, value] of Object.entries(h.drafts ?? {})) if (value.trim()) work.set(id, 'draft')
  for (const [id, files] of Object.entries(h.uploads ?? {})) if (files.length) work.set(id, 'draft')
  for (const d of h.deliveries ?? []) {
    if (isPausedDraft(d)) work.set(d.conversationId, 'review')
    else if (
      d.command === 'chat_send_message' &&
      d.state === 'queued' &&
      work.get(d.conversationId) !== 'review'
    )
      work.set(d.conversationId, 'queued')
  }
  // Offline navigation requires a still-bound local copy. Never open a
  // pending send, an empty shell, or a grant from another connection.
  if (h.status !== 'online' || h.directoryReady === false)
    for (const id of work.keys()) if (!hasChat(h, id)) work.delete(id)
  return work.size ? work : empty
}

// While a tablet also displays the editor this keeps each keystroke and each
// streamed token out of the conversation list render path.
export function makeWorkSnapshot() {
  let last: SavedWork = empty
  let previous: Host | undefined
  return (h: Host | undefined): SavedWork => {
    if (previous === h) return last
    if (
      previous &&
      h &&
      previous.key === h.key &&
      previous.environmentId === h.environmentId &&
      previous.hostKeyId === h.hostKeyId &&
      previous.status === h.status &&
      previous.directoryReady === h.directoryReady &&
      previous.deliveries === h.deliveries &&
      previous.drafts === h.drafts &&
      previous.uploads === h.uploads &&
      ((h.status === 'online' && h.directoryReady !== false) || previous.chats === h.chats)
    ) {
      previous = h
      return last
    }
    previous = h
    const next = localWork(h)
    if (next.size !== last.size || Array.from(next).some(([id, value]) => last.get(id) !== value)) last = next
    return last
  }
}

export function savedTarget(h: Host, id: string): Target {
  return {
    hostId: h.key,
    phoneEnvironment: h.environmentId,
    phonePeer: h.hostKeyId,
    conversationId: id,
    phoneSaved: true,
  }
}

// Only the in-app recovery row calls this. This branch cannot open a tool,
// initiate a send, approve anything, or retarget an external notification.
export function openSavedWork(h: Host | undefined, target: Target): Page | undefined {
  const id = target.conversationId
  if (
    !h ||
    !target.phoneSaved ||
    !eligible(h) ||
    !id ||
    h.key !== target.hostId ||
    h.hostKeyId !== target.phonePeer ||
    h.environmentId !== target.phoneEnvironment ||
    Object.keys(target).some(
      (key) => !['hostId', 'phoneEnvironment', 'phonePeer', 'conversationId', 'phoneSaved'].includes(key),
    ) ||
    !h.threads.some((t) => t.id === id && !t.archived) ||
    !hasChat(h, id) ||
    !localWork(h).has(id)
  )
    return
  return {
    name: 'chat',
    hostId: h.key,
    phonePeer: h.hostKeyId,
    phoneEnvironment: h.environmentId,
    conversationId: id,
  }
}

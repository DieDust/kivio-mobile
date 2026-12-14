import type { Host, Message } from '../core/types'
import { blocksSend, isPlain } from '../core/journal'

// Informational only. The host session rechecks authorization and conversation
// revision at submission and once more before releasing queued messages.
export function composeState(
  h: Host,
  id: string,
  stage: number,
  skill?: string,
  text = h.drafts[id] || '',
) {
  const chat = h.chats[id]
  const attached = !!h.uploads[id]?.length
  const offline = h.status !== 'online'
  const waiting = h.pending.some((p) => p.conversationId === id)
  const uploads = stage >= 2 && h.capabilities.attachmentUploads === true
  const hasConflict = h.deliveries.some((d) => blocksSend(d, id, offline))
  const plain = isPlain(text)
  const queued = offline && stage >= 2 && !!h.canQueue && !skill && !attached && plain
  const eligible =
    (offline ? queued : h.writable) &&
    !waiting &&
    !hasConflict &&
    !!chat &&
    !chat.archived &&
    !chat.runId &&
    (!attached || uploads)
  return { offline, queued, uploads, waiting, hasConflict, eligible, plain }
}

// Only complete an exact prefix from this conversation. Never fetch, persist
// or send a suggestion. Exclude commands, system envelopes and private values.
export function localCompletion(text: string, messages?: Message[]) {
  if (!messages || text.length > 96 || text.trim().length < 3 || !/^[a-zA-Z\u3400-\u9fff]/.test(text))
    return
  for (let i = messages.length - 1; i >= Math.max(0, messages.length - 32); --i) {
    const m = messages[i]
    if (m.role !== 'user' || m.attachments?.length || m.error) continue
    const full = m.content
    if (full.length <= text.length || full.length > 96 || !full.startsWith(text)) continue
    if (/[\r\n\t]|https?:|@|\d{5}|[a-z0-9_-]{24}/i.test(full) || !isPlain(full)) continue
    return full
  }
}

// The message timeline, unlike the delivery log, may already show the user's
// message while its command receipt is still being checked. Keep the receipt
// itself intact. Work only in the current host and loaded conversation window.
export function conversationTickets(host: Pick<Host, 'deliveries' | 'chats'>, id: string) {
  const tickets = host.deliveries.filter(
    (d) => d.command === 'chat_send_message' && d.conversationId === id,
  )
  if (!tickets.length) return []
  const unresolved = new Set<string>()
  for (const d of tickets) {
    if ((d.state === 'sending' || d.state === 'unknown') && d.messageId) unresolved.add(d.messageId)
  }
  const last = tickets[tickets.length - 1]
  let newestUser: string | undefined
  const chat = host.chats[id]
  const messages = chat?.id === id ? chat.messages : []
  // Read backwards once. Most active conversations need only the newest user row.
  for (
    let i = messages.length - 1;
    i >= 0 && (unresolved.size || (!newestUser && last.state === 'accepted'));
    i--
  ) {
    const message = messages[i]
    if (message.role !== 'user') continue
    newestUser ??= message.id
    unresolved.delete(message.id)
  }
  return tickets.flatMap((d) => {
    if (d.state === 'accepted' && (d !== last || (newestUser && d.messageId !== newestUser))) return []
    const mirrored =
      (d.state === 'sending' || d.state === 'unknown') && !!d.messageId && !unresolved.has(d.messageId)
    return [{ delivery: d, mirrored }]
  })
}

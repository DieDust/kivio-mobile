import type { Host, Pending, Notice } from '../core/types'
import { sameRequest } from '../core/chat'

type Inbox = Pick<Host, 'key' | 'environmentId' | 'status' | 'inboxReady' | 'notices' | 'pending'>

// An inbox row is only a pointer. A delayed tap must not open a replacement
// request, even if the Host reused an interaction or notification ID.
export function currentInboxEntry(
  host: Inbox | undefined,
  source: Pick<Host, 'key' | 'environmentId'>,
  event?: Notice,
  request?: Pending,
) {
  if (
    !host ||
    host.status !== 'online' ||
    host.key !== source.key ||
    host.environmentId !== source.environmentId
  )
    return false
  if (request && !host.pending.some((p) => sameRequest(p, request))) return false
  if (!event) return !!request
  if (
    !host.inboxReady ||
    !host.notices.some(
      (n) =>
        n.id === event.id &&
        n.kind === event.kind &&
        n.conversationId === event.conversationId &&
        n.messageId === event.messageId &&
        n.runId === event.runId &&
        n.interactionId === event.interactionId,
    )
  )
    return false
  if (event.kind !== 'question' && event.kind !== 'approval') return true
  return host.pending.some(
    (p) =>
      p.conversationId === event.conversationId &&
      p.interactionId === event.interactionId &&
      p.runId === event.runId &&
      (p.kind === 'input') === (event.kind === 'question'),
  )
}

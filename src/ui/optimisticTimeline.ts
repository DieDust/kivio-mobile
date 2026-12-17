import type { Delivery, Message, Upload } from '../core/types'

export type LocalOptimisticSend = {
  messageId: string
  text: string
  uploads: Upload[]
  createdAt: number
  /** ID of the newest message already in `chat.messages` when the user tapped send (immune to PC/phone clock skew). */
  afterMessageId?: string
  /** Set once `mobile.send` settles while waiting briefly for `s.open` to mirror `messageId` into `chat.messages`. */
  settling?: boolean
}

export type MessageDeliveryIssue =
  | { kind: 'queued'; delivery: Delivery }
  | { kind: 'failed'; delivery: Delivery }

export type OptimisticTimelineProjection = {
  /** Newest-first messages ready for the inverted FlatList, with optimistic user messages in chronological order. */
  invertedMessages: Message[]
  /** Only actionable delivery states (offline-queued or genuinely failed/paused), never normal sending/unknown/accepted noise. */
  issuesByMessageId: ReadonlyMap<string, MessageDeliveryIssue>
  /** Message IDs synthesized locally. */
  optimisticIds: Set<string>
}

export function localOutboxScope(hostKey: string, environmentId: string, conversationId: string) {
  return JSON.stringify([hostKey, environmentId, conversationId])
}

let msgCounter = 0
export function createClientMessageId(): string {
  const rand = Math.random().toString(36).slice(2, 10)
  return `msg_${Date.now().toString(36)}_${(++msgCounter).toString(36)}_${rand}`
}

const EMPTY_OUTBOX: readonly LocalOptimisticSend[] = Object.freeze([])
const EMPTY_ISSUES_MAP: ReadonlyMap<string, MessageDeliveryIssue> = new Map()

const outboxes = new Map<string, readonly LocalOptimisticSend[]>()
const settleTimers = new Map<string, ReturnType<typeof setTimeout>>()
const rememberedAnchors = new Map<string, string>()
const listeners = new Set<() => void>()

function emit() {
  for (const fn of listeners) fn()
}

function rememberAnchor(messageId: string, afterMessageId?: string) {
  if (!afterMessageId) return
  rememberedAnchors.delete(messageId)
  if (rememberedAnchors.size >= 64) {
    const oldest = rememberedAnchors.keys().next().value
    if (oldest !== undefined) rememberedAnchors.delete(oldest)
  }
  rememberedAnchors.set(messageId, afterMessageId)
}

function clearSettleTimer(scope: string, messageId: string) {
  const key = `${scope}\u0000${messageId}`
  const timer = settleTimers.get(key)
  if (timer) {
    clearTimeout(timer)
    settleTimers.delete(key)
  }
}

export function subscribeLocalOutbox(listener: () => void) {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

export function getLocalOutbox(scope: string): readonly LocalOptimisticSend[] {
  return outboxes.get(scope) ?? EMPTY_OUTBOX
}

export function hasActiveLocalSend(entries: readonly LocalOptimisticSend[]): boolean {
  return entries.some((e) => !e.settling)
}

export function beginLocalSend(scope: string, entry: LocalOptimisticSend) {
  clearSettleTimer(scope, entry.messageId)
  rememberAnchor(entry.messageId, entry.afterMessageId)
  const prev = getLocalOutbox(scope).filter((x) => x.messageId !== entry.messageId)
  outboxes.set(scope, Object.freeze([...prev, entry]))
  emit()
}

export function endLocalSend(scope: string, messageId: string) {
  clearSettleTimer(scope, messageId)
  const prev = outboxes.get(scope)
  if (!prev || !prev.some((x) => x.messageId === messageId)) return
  const next = prev.filter((x) => x.messageId !== messageId)
  if (next.length) outboxes.set(scope, Object.freeze(next))
  else outboxes.delete(scope)
  emit()
}

/**
 * Releases active-send busy state immediately while retaining the optimistic bubble/attachments
 * briefly so `!isPlain` sends and attachment tiles never blink during the ~150ms `s.open` refresh.
 */
export function settleLocalSend(scope: string, messageId: string, graceMs = 1500) {
  const prev = outboxes.get(scope)
  if (!prev || !prev.some((x) => x.messageId === messageId)) return
  clearSettleTimer(scope, messageId)
  const next = prev.map((x) => (x.messageId === messageId ? { ...x, settling: true } : x))
  outboxes.set(scope, Object.freeze(next))
  emit()
  const key = `${scope}\u0000${messageId}`
  const timer = setTimeout(() => {
    settleTimers.delete(key)
    endLocalSend(scope, messageId)
  }, graceMs)
  settleTimers.set(key, timer)
}

export function clearLocalOutbox(scope: string) {
  const prev = outboxes.get(scope)
  if (prev) {
    for (const item of prev) clearSettleTimer(scope, item.messageId)
  }
  if (!outboxes.has(scope)) return
  outboxes.delete(scope)
  emit()
}

export function pruneLocalOutboxScopes(validHostPairs: ReadonlySet<string>) {
  let changed = false
  for (const key of [...outboxes.keys()]) {
    let keep = false
    try {
      const [hostKey, envId] = JSON.parse(key) as [string, string, string]
      keep = validHostPairs.has(`${hostKey}\u0000${envId}`)
    } catch {
      keep = false
    }
    if (!keep) {
      const entries = outboxes.get(key) ?? EMPTY_OUTBOX
      for (const item of entries) clearSettleTimer(key, item.messageId)
      outboxes.delete(key)
      changed = true
    }
  }
  if (changed) emit()
}

export function extractDeliveryIssues(
  deliveries: readonly Delivery[] = [],
  conversationId: string,
): ReadonlyMap<string, MessageDeliveryIssue> {
  let issues: Map<string, MessageDeliveryIssue> | undefined
  for (const d of deliveries) {
    if (d.command !== 'chat_send_message' || d.conversationId !== conversationId) continue
    const msgId = d.messageId || `delivery_${d.id}`
    if (d.state === 'queued') {
      issues ??= new Map()
      issues.set(msgId, { kind: 'queued', delivery: d })
    } else if (d.state === 'paused' || d.state === 'rejected') {
      issues ??= new Map()
      issues.set(msgId, { kind: 'failed', delivery: d })
    }
  }
  return issues ?? EMPTY_ISSUES_MAP
}

// Chronologically inserts an unmirrored optimistic user message into `chronological` (oldest -> newest):
// 1. If `afterMessageId` is known (captured at send tap time), places `optimistic` right after that anchor
//    (and after any earlier optimistic sends anchored to the same message), making ordering 100% immune to
//    PC/phone clock skew AND to the post-`run_completed` window where `streaming` flips to `false`.
// 2. For in-flight sends without an anchor (`sending` / `unknown` after restart), places `optimistic`
//    immediately before any trailing live `streaming` assistant reply.
// 3. For historical `queued` / `paused` / `rejected` deliveries without an anchor, inserts by `createdAt`
//    across both user and assistant messages.
function insertOptimisticChronologically(
  chronological: Message[],
  optimistic: Message,
  opts: { afterMessageId?: string; inFlight: boolean; optimisticIds: ReadonlySet<string> },
) {
  if (opts.afterMessageId) {
    const anchorIdx = chronological.findIndex((m) => m.id === opts.afterMessageId)
    if (anchorIdx >= 0) {
      let insertAt = anchorIdx + 1
      while (insertAt < chronological.length && opts.optimisticIds.has(chronological[insertAt]!.id)) {
        insertAt++
      }
      chronological.splice(insertAt, 0, optimistic)
      return
    }
  }

  let idx = chronological.length
  if (opts.inFlight) {
    while (idx > 0) {
      const prev = chronological[idx - 1]!
      if (prev.role === 'assistant' && prev.streaming) {
        idx--
        continue
      }
      break
    }
    chronological.splice(idx, 0, optimistic)
    return
  }

  while (idx > 0) {
    const prev = chronological[idx - 1]!
    if (prev.createdAt > optimistic.createdAt || (prev.role === 'assistant' && prev.streaming)) {
      idx--
      continue
    }
    break
  }
  chronological.splice(idx, 0, optimistic)
}

export function projectOptimisticTimeline({
  serverMessages = [],
  deliveries = [],
  localSends = EMPTY_OUTBOX,
  conversationId,
  chatLoaded = true,
  hasMore = false,
}: {
  serverMessages?: readonly Message[]
  deliveries?: readonly Delivery[]
  localSends?: readonly LocalOptimisticSend[]
  conversationId: string
  chatLoaded?: boolean
  hasMore?: boolean
}): OptimisticTimelineProjection {
  const chronological = serverMessages.slice()
  const oldestLoadedTs = chronological[0]?.createdAt
  const presentIds = new Set(chronological.map((m) => m.id))
  const issuesByMessageId = extractDeliveryIssues(deliveries, conversationId)
  const optimisticIds = new Set<string>()
  const deliveryMessageIds = new Set<string>()

  const sendDeliveries = deliveries.filter(
    (d) => d.command === 'chat_send_message' && d.conversationId === conversationId,
  )

  for (const d of sendDeliveries) {
    const msgId = d.messageId || `delivery_${d.id}`
    if (d.messageId) deliveryMessageIds.add(d.messageId)

    if (presentIds.has(msgId)) continue
    if (d.state === 'accepted' && !d.text) continue
    const content = d.text ?? ''
    if (!content.trim() && d.state !== 'sending' && d.state !== 'unknown') continue

    const localMatch = d.messageId ? localSends.find((l) => l.messageId === d.messageId) : undefined
    const isActivelySending = d.state === 'sending' || Boolean(localMatch)
    // On cold-open before `chat` loads, do not float stale historical paused/rejected/unknown bubbles above skeleton
    if (!chatLoaded && !isActivelySending) continue
    // If history is paginated and a historical paused/rejected delivery predates the loaded window, wait until paged
    if (
      hasMore &&
      oldestLoadedTs !== undefined &&
      !isActivelySending &&
      d.state !== 'queued' &&
      d.createdAt < oldestLoadedTs
    ) {
      continue
    }

    const afterMessageId =
      localMatch?.afterMessageId ?? (d.messageId ? rememberedAnchors.get(d.messageId) : undefined)
    const synthetic: Message = {
      id: msgId,
      role: 'user',
      content,
      createdAt: d.createdAt,
      ...(localMatch?.uploads.length
        ? {
            attachments: localMatch.uploads.map((u) => ({
              name: u.name,
              mimeType: u.mimeType,
            })),
          }
        : {}),
    }
    insertOptimisticChronologically(chronological, synthetic, {
      afterMessageId,
      inFlight: d.state === 'sending' || d.state === 'unknown',
      optimisticIds,
    })
    presentIds.add(msgId)
    optimisticIds.add(msgId)
  }

  for (const loc of localSends) {
    if (presentIds.has(loc.messageId) || deliveryMessageIds.has(loc.messageId)) continue
    const synthetic: Message = {
      id: loc.messageId,
      role: 'user',
      content: loc.text,
      createdAt: loc.createdAt,
      ...(loc.uploads.length
        ? {
            attachments: loc.uploads.map((u) => ({
              name: u.name,
              mimeType: u.mimeType,
            })),
          }
        : {}),
    }
    insertOptimisticChronologically(chronological, synthetic, {
      afterMessageId: loc.afterMessageId ?? rememberedAnchors.get(loc.messageId),
      inFlight: true,
      optimisticIds,
    })
    presentIds.add(loc.messageId)
    optimisticIds.add(loc.messageId)
  }

  return {
    invertedMessages: chronological.reverse(),
    issuesByMessageId,
    optimisticIds,
  }
}

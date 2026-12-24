import type { Delivery, Message, Subagent, Upload } from '../core/types'
import { isSystemOrSubagentNotice } from './subagentNotice'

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

// Paused text has a single recovery control in the composer. Other failures
// and attachment-only messages keep their actions next to the message.
export function isPausedDraft(delivery: Delivery) {
  return delivery.command === 'chat_send_message' && delivery.state === 'paused' && !!delivery.text
}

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

export const CLIENT_MESSAGE_ID_RE =
  /^msg_[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

let customUuidGenerator: (() => string) | undefined

export function configureClientMessageUuid(generator: () => string) {
  customUuidGenerator = generator
}

function fallbackUuidV4(): string {
  const bytes = new Uint8Array(16)
  const gCrypto = (globalThis as { crypto?: { getRandomValues?: (arr: Uint8Array) => Uint8Array } }).crypto
  if (typeof gCrypto?.getRandomValues === 'function') {
    gCrypto.getRandomValues(bytes)
  } else {
    let now = Date.now()
    for (let i = 0; i < 16; i++) {
      bytes[i] = (now + Math.floor(Math.random() * 256)) & 0xff
      now = Math.floor(now / 2)
    }
  }
  bytes[6] = (bytes[6]! & 0x0f) | 0x40
  bytes[8] = (bytes[8]! & 0x3f) | 0x80
  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('')
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`
}

/**
 * Generates an RFC-4122 UUID `msg_<uuid>` matching Desktop Kivio's strict
 * `receipts.rs` / `send.rs` `s.strip_prefix("msg_").and_then(Uuid::parse_str)` check.
 */
export function createClientMessageId(): string {
  if (customUuidGenerator) {
    const candidate = `msg_${customUuidGenerator().toLowerCase()}`
    if (CLIENT_MESSAGE_ID_RE.test(candidate)) return candidate
  }
  const gCrypto = (globalThis as { crypto?: { randomUUID?: () => string } }).crypto
  if (typeof gCrypto?.randomUUID === 'function') {
    const candidate = `msg_${gCrypto.randomUUID().toLowerCase()}`
    if (CLIENT_MESSAGE_ID_RE.test(candidate)) return candidate
  }
  return `msg_${fallbackUuidV4()}`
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

const EMPTY_SUBAGENTS_MAP: ReadonlyMap<string, readonly Subagent[]> = new Map()
const EMPTY_SUBAGENTS: readonly Subagent[] = Object.freeze([])

export function isLiveSubagent(agent: Subagent, activeRunId?: string, online = true): boolean {
  if (!online) return false
  if (agent.currentTaskId) {
    return Boolean(agent.cancellable || agent.waitingForInput)
  }
  if (agent.cancellable || agent.waitingForInput) return true
  if (
    ['queued', 'running', 'steering', 'waiting_for_children', 'pending', 'started'].includes(
      agent.status.trim().toLowerCase(),
    ) &&
    Boolean(activeRunId)
  ) {
    return true
  }
  return false
}

function findOwningAssistantByToolOrTime(
  agent: Subagent,
  chronological: readonly Message[],
): string | undefined {
  // 1. Match tool call output/arguments referencing `taskId` or `threadId` (mirrors Desktop `delegation.ts`)
  const needleIds = [agent.id, agent.currentTaskId, agent.threadId].filter((v): v is string => Boolean(v))
  if (needleIds.length > 0) {
    for (let i = chronological.length - 1; i >= 0; i--) {
      const m = chronological[i]!
      if (m.role !== 'assistant' || !m.tools?.length) continue
      const hit = m.tools.some((tool) => {
        const hay = `${tool.output ?? ''}\n${tool.arguments ?? ''}`
        return needleIds.some((id) => hay.includes(id))
      })
      if (hit) return m.id
    }
  }

  // 2. If `createdAt` is known, bind to the latest real assistant turn before any subsequent user turn
  if (agent.createdAt !== undefined) {
    let candidate: string | undefined
    for (const m of chronological) {
      if (m.role === 'user' && m.createdAt > agent.createdAt + 1000 && candidate) {
        return candidate
      }
      if (m.role === 'assistant' && !isSystemOrSubagentNotice(m)) {
        candidate = m.id
      }
    }
    if (candidate) return candidate
    return undefined
  }

  // 3. Pre-upgrade cached settled subagent without `parentMessageId` or `createdAt`:
  //    attach to the latest real assistant message rather than floating in `ListHeaderComponent` below newer user sends.
  for (let i = chronological.length - 1; i >= 0; i--) {
    const m = chronological[i]!
    if (m.role === 'assistant' && !isSystemOrSubagentNotice(m)) return m.id
  }
  return undefined
}

/**
 * Anchors delegated subagent cards (`chat.subagents`) to their owning assistant message in chronological order
 * instead of dumping settled historical delegations into the inverted FlatList's `ListHeaderComponent`
 * (which renders at the visual bottom, below newly sent user messages).
 */
export function partitionTimelineSubagents({
  subagents = [],
  invertedMessages = [],
  activeRunId,
  online = true,
}: {
  subagents?: readonly Subagent[]
  invertedMessages?: readonly Message[]
  activeRunId?: string
  online?: boolean
}): {
  byMessageId: ReadonlyMap<string, readonly Subagent[]>
  headerSubagents: readonly Subagent[]
} {
  if (!subagents.length) {
    return { byMessageId: EMPTY_SUBAGENTS_MAP, headerSubagents: EMPTY_SUBAGENTS }
  }

  const presentIds = new Set(invertedMessages.map((m) => m.id))
  const chronological = invertedMessages.slice().reverse()
  const streamingAssistantId = invertedMessages.find((m) => m.role === 'assistant' && m.streaming)?.id
  let byMsg: Map<string, Subagent[]> | undefined
  let header: Subagent[] | undefined

  const attach = (msgId: string, agent: Subagent) => {
    byMsg ??= new Map()
    const list = byMsg.get(msgId)
    if (list) list.push(agent)
    else byMsg.set(msgId, [agent])
  }

  for (const agent of subagents) {
    const live = isLiveSubagent(agent, activeRunId, online)
    if (agent.parentMessageId) {
      if (presentIds.has(agent.parentMessageId)) {
        attach(agent.parentMessageId, agent)
      } else if (live) {
        header ??= []
        header.push(agent)
      }
      // Settled historical delegations whose `parentMessageId` is on an older unloaded page stay hidden
      // until that older history page is loaded, never floating below newer messages.
      continue
    }

    if (!agent.currentTaskId && streamingAssistantId) {
      attach(streamingAssistantId, agent)
      continue
    }

    if (live) {
      header ??= []
      header.push(agent)
      continue
    }

    const fallbackMsgId = findOwningAssistantByToolOrTime(agent, chronological)
    if (fallbackMsgId) {
      attach(fallbackMsgId, agent)
    }
  }

  return {
    byMessageId: byMsg ?? EMPTY_SUBAGENTS_MAP,
    headerSubagents: header ?? EMPTY_SUBAGENTS,
  }
}

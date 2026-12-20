import type { Upload } from '../core'

export type QueuedFollowUp = {
  id: string
  text: string
  uploads: Upload[]
  skillId?: string
  skillName?: string
  createdAt: number
}

export type ActiveTurnSendMode = 'queue' | 'interrupt'

export type SendButtonPresentation = {
  role: 'stop' | 'send' | 'queue'
  enabled: boolean
  canInterruptAndSend: boolean
}

// T3 Code mobile sendPresentation: while a turn is active, typing a follow-up keeps the
// primary button actionable (queue for next turn by default, with one-gesture interrupt-and-send
// when stopping is permitted) instead of stranding the user on a disabled send button.
export function resolveSendPresentation(input: {
  running: boolean
  canStop: boolean
  canQueueWhileRunning: boolean
  hasContent: boolean
  eligibleWhenIdle: boolean
  busy: boolean
  recording: boolean
  editingFiles: boolean
}): SendButtonPresentation {
  if (input.running && !input.hasContent && !input.recording && !input.busy) {
    return {
      role: 'stop',
      enabled: input.canStop,
      canInterruptAndSend: false,
    }
  }
  if (input.running && input.hasContent) {
    const actionable = input.canQueueWhileRunning && !input.busy && !input.recording && !input.editingFiles
    return {
      role: 'queue',
      enabled: actionable,
      canInterruptAndSend: actionable && input.canStop,
    }
  }
  return {
    role: 'send',
    enabled:
      input.eligibleWhenIdle &&
      input.hasContent &&
      !input.busy &&
      !input.recording &&
      !input.editingFiles,
    canInterruptAndSend: false,
  }
}

export function followUpScope(hostKey: string, environmentId: string, conversationId: string) {
  return JSON.stringify([hostKey, environmentId, conversationId])
}

export function deviceFollowUpHostKey(host: {
  key: string
  hostKeyId?: string
  status?: string
}): string {
  return host.hostKeyId && host.status !== 'mismatch' ? `device:${host.hostKeyId}` : host.key
}

export function deviceFollowUpScope(
  host: { key: string; environmentId: string; hostKeyId?: string; status?: string },
  conversationId: string,
) {
  return followUpScope(deviceFollowUpHostKey(host), host.environmentId, conversationId)
}

const MAX_SCOPES = 24
const MAX_ITEMS_PER_SCOPE = 12
const EMPTY_QUEUE: readonly QueuedFollowUp[] = Object.freeze([])

const queues = new Map<string, readonly QueuedFollowUp[]>()
const listeners = new Set<() => void>()
let seq = 0

function emit() {
  for (const fn of listeners) fn()
}

export function subscribeFollowUpQueue(listener: () => void) {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

export function getQueuedFollowUps(scope: string): readonly QueuedFollowUp[] {
  return queues.get(scope) ?? EMPTY_QUEUE
}

function setQueue(scope: string, items: readonly QueuedFollowUp[]) {
  if (!items.length) {
    if (!queues.has(scope)) return
    queues.delete(scope)
    emit()
    return
  }
  queues.delete(scope)
  if (queues.size >= MAX_SCOPES) {
    const oldest = queues.keys().next().value
    if (oldest !== undefined) queues.delete(oldest)
  }
  queues.set(scope, Object.freeze(items.slice(0, MAX_ITEMS_PER_SCOPE)))
  emit()
}

export function enqueueFollowUp(
  scope: string,
  input: {
    id?: string
    text: string
    uploads?: Upload[]
    skillId?: string
    skillName?: string
    createdAt?: number
  },
): QueuedFollowUp {
  const item: QueuedFollowUp = {
    id: input.id ?? `q_${Date.now().toString(36)}_${(++seq).toString(36)}`,
    text: input.text,
    uploads: input.uploads ? input.uploads.slice() : [],
    ...(input.skillId ? { skillId: input.skillId } : {}),
    ...(input.skillName ? { skillName: input.skillName } : {}),
    createdAt: input.createdAt ?? Date.now(),
  }
  const prev = getQueuedFollowUps(scope)
  setQueue(scope, [...prev, item])
  return item
}

export function requeueFrontFollowUp(scope: string, item: QueuedFollowUp) {
  const prev = getQueuedFollowUps(scope)
  if (prev.some((x) => x.id === item.id)) return
  setQueue(scope, [item, ...prev])
}

export function removeQueuedFollowUp(scope: string, itemId: string): QueuedFollowUp | undefined {
  const prev = getQueuedFollowUps(scope)
  const found = prev.find((x) => x.id === itemId)
  if (!found) return undefined
  setQueue(
    scope,
    prev.filter((x) => x.id !== itemId),
  )
  return found
}

export function moveQueuedFollowUp(scope: string, itemId: string, direction: 'up' | 'down') {
  const prev = getQueuedFollowUps(scope)
  const index = prev.findIndex((x) => x.id === itemId)
  if (index < 0) return
  const target = direction === 'up' ? index - 1 : index + 1
  if (target < 0 || target >= prev.length) return
  const next = prev.slice()
  const [picked] = next.splice(index, 1)
  next.splice(target, 0, picked!)
  setQueue(scope, next)
}

export function clearFollowUpScope(scope: string) {
  setQueue(scope, EMPTY_QUEUE)
}

export function pruneFollowUpScopes(validHostPairs: ReadonlySet<string>) {
  let changed = false
  for (const key of [...queues.keys()]) {
    try {
      const [hostKey, envId] = JSON.parse(key) as [string, string, string]
      if (!validHostPairs.has(`${hostKey}\u0000${envId}`)) {
        queues.delete(key)
        changed = true
      }
    } catch {
      queues.delete(key)
      changed = true
    }
  }
  if (changed) emit()
}

export type QuotablePassage = {
  id: string
  kind: 'paragraph' | 'code'
  label?: string
  text: string
}

// Extracts clean paragraphs and fenced code blocks so mobile users can 1-tap quote or copy
// specific sections of a long assistant reply (matching T3 Code's AssistantCitationSheet).
export function extractQuotablePassages(markdown: string): QuotablePassage[] {
  const normalized = markdown.replace(/\r\n?/g, '\n').trim()
  if (!normalized) return []
  const result: QuotablePassage[] = []
  const fenceRegex = /^```([\w.+-]*)\n([\s\S]*?)^```/gm
  let cursor = 0
  let match: RegExpExecArray | null

  const pushTextPassages = (chunk: string) => {
    const blocks = chunk
      .split(/\n{2,}/)
      .map((b) => b.trim())
      .filter(Boolean)
    for (const block of blocks) {
      const cleaned = block.replace(/^#{1,6}\s+/, '').trim()
      if (!cleaned) continue
      result.push({
        id: `p_${result.length}`,
        kind: 'paragraph',
        text: cleaned,
      })
    }
  }

  while ((match = fenceRegex.exec(normalized)) !== null) {
    if (match.index > cursor) {
      pushTextPassages(normalized.slice(cursor, match.index))
    }
    const lang = match[1]?.trim()
    const body = match[2]?.replace(/\n$/, '') ?? ''
    if (body.trim()) {
      result.push({
        id: `c_${result.length}`,
        kind: 'code',
        ...(lang ? { label: lang } : {}),
        text: lang ? `\`\`\`${lang}\n${body}\n\`\`\`` : `\`\`\`\n${body}\n\`\`\``,
      })
    }
    cursor = match.index + match[0].length
  }
  if (cursor < normalized.length) {
    pushTextPassages(normalized.slice(cursor))
  }
  return result.slice(0, 24)
}

export function formatQuotedMarkdown(passage: string): string {
  const trimmed = passage.trim()
  if (!trimmed) return ''
  return trimmed
    .split(/\r?\n/)
    .map((line) => `> ${line}`)
    .join('\n')
}

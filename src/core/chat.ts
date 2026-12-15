import type {
  ChatPendingInteractionSnapshot,
  ChatProtocolEvent,
  ChatRunEventEnvelope,
  ChatRunSnapshot,
  ChatSubagentSnapshot,
  ChatSyncResult,
} from '../generated/chatProtocol'
import { validateEvent, validateSync } from '../generated/validators'
import type { Chat, Message, Pending, Notice, Subagent } from './types'
import { agent, check, id, integer, object, record, rows, str, time, unique, type Row } from './decode'

type Tool = NonNullable<Message['tools']>[number]
type Run = { messageId: string; seq: number; terminal: boolean }
export interface Window {
  chat: Chat
  runs: Map<string, Run>
  source?: string
  // Displayed metadata can advance over WS before the Host provides the
  // matching history source. Keep that source bound to its original revision.
  historyRevision: number
  start: number
  gap?: { start: number; end: number }
}
function tool(raw: unknown): Tool {
  const t = object(raw)
  const sensitive = !!t.sensitive || /ask_user|credential|login|password/i.test(String(t.name))
  return {
    id: id(t.id),
    name: id(t.name),
    status: id(t.status),
    ...(!sensitive
      ? {
          output: str(t.result_preview ?? t.resultPreview)?.slice(0, 16384),
          error: str(t.error)?.slice(0, 1024),
          arguments: str(t.argumentsPreview ?? t.arguments)?.slice(0, 1024),
        }
      : {}),
  }
}

function isCompactingPhase(phase?: string | null): boolean {
  return Boolean(phase && !/^(completed|done|failed|idle|cancelled)$/i.test(phase.trim()))
}

function messages(raw: unknown) {
  return unique(
    rows(raw).map((m): Message => {
      check(typeof m.content === 'string')
      const reasoning = str(m.reasoning ?? m.thinking)
      return {
        id: id(m.id),
        role: m.role === 'assistant' || m.role === 'user' ? m.role : 'system',
        content: m.content,
        ...(reasoning ? { reasoning } : {}),
        createdAt: time(m.timestamp),
        tools: rows(m.tool_calls ?? []).map(tool),
        attachments: rows(m.attachments ?? []).map((a) => ({ name: str(a.name ?? a.filename) ?? 'File' })),
        diffId: record(m.turn_diff) ? str(m.turn_diff.diffId) : undefined,
        error: m.stream_outcome === 'error' ? (str(m.error) ?? 'Failed') : undefined,
      }
    }),
  )
}

export function readWindow(raw: unknown, conversationId: string): Window {
  const result = object(raw)
  const c = object(result.conversation)
  check(result.success === true && c.id === conversationId)
  const runtime = record(c.agent_runtime) ? c.agent_runtime : {}
  const revision = integer(c.revision)
  const start = integer(result.history_start)
  const gap = record(result.history_gap)
    ? { start: integer(result.history_gap.start), end: integer(result.history_gap.end) }
    : undefined
  const list = messages(c.messages)
  check(!gap || (start <= gap.start && gap.start < gap.end && gap.start - start <= list.length))
  check(start + list.length + (gap ? gap.end - gap.start : 0) === integer(result.history_total))
  return {
    runs: new Map(),
    source: str(result.history_source),
    historyRevision: revision,
    start,
    gap,
    chat: {
      id: conversationId,
      title: str(c.title) ?? '',
      revision,
      messages: list,
      agent: agent(runtime),
      model: str(runtime.externalModel ?? c.model),
      botId: str(c.bot_id),
      projectId: str(c.project_id),
      setId: str(c.set_id),
      providerId: str(c.provider_id),
      archived: c.archived === true,
      cwd: str(c.external_cwd ?? (record(c.worktree) ? c.worktree.path : undefined)),
      warning: str(result.warning),
      hasMore: start > 0 || !!gap,
      subagents: [],
      updatedAt: time(c.updated_at),
    },
  }
}
export function appendHistory(window: Window, raw: unknown): Window {
  const r = object(raw)
  check(
    r.success === true && r.revision === window.chat.revision && r.history_source === window.source,
    '对话已变化，请刷新后重新加载',
  )
  const start = integer(r.start)
  const page = messages(r.messages)
  const before = window.gap?.end ?? window.start
  check(start < before && r.end === before && page.length === before - start)
  const insert = window.gap ? window.gap.start - window.start : 0
  const all = window.chat.messages.slice()
  const missing = window.gap?.start ?? 0
  all.splice(insert, 0, ...page.slice(Math.max(0, missing - start)))
  const gap = window.gap && start > missing ? { ...window.gap, end: start } : undefined
  const nextStart = window.gap ? window.start : start
  return {
    ...window,
    start: nextStart,
    gap,
    chat: { ...window.chat, messages: unique(all), hasMore: nextStart > 0 || !!gap },
  }
}

export function sameRequest(a: Pending, b: Pending) {
  return (
    a.conversationId === b.conversationId &&
    a.runId === b.runId &&
    a.interactionId === b.interactionId &&
    a.kind === b.kind
  )
}
export function sameApproval(a: Pending, b: Pending) {
  return (
    a.kind !== 'input' &&
    sameRequest(a, b) &&
    a.toolCallId === b.toolCallId &&
    a.title === b.title &&
    a.source === b.source &&
    a.serverId === b.serverId &&
    a.sensitivity === b.sensitivity &&
    a.target === b.target &&
    a.details === b.details
  )
}
export function pendingRows(
  raw: unknown,
  previous: Pending[],
  now: number,
  environmentId?: string,
): Pending[] {
  const next = new Map<string, Pending>()
  for (const r of rows(raw)) {
    if (environmentId && r.environmentId != null) check(r.environmentId === environmentId, 'MISMATCH')
    const kind = r.kind
    check(kind === 'consent' || kind === 'approval' || kind === 'input')
    const request = {
      interactionId: id(r.interactionId),
      conversationId: id(r.conversationId),
      runId: id(r.runId),
      kind,
    }
    const old = previous.find(
      (p) =>
        p.interactionId === r.interactionId &&
        p.runId === r.runId &&
        p.conversationId === r.conversationId &&
        p.kind === kind,
    )
    next.set(
      JSON.stringify([request.conversationId, request.runId, request.interactionId]),
      old ?? { ...request, kind, createdAt: now },
    )
  }
  return [...next.values()].sort((a, b) => a.createdAt - b.createdAt)
}
export function noticeRows(raw: unknown, environmentId?: string) {
  const feed = object(raw)
  if (environmentId && feed.environmentId != null) check(feed.environmentId === environmentId, 'MISMATCH')
  const notices = unique(
    rows(feed.items).map((n): Notice => {
      if (environmentId && n.environmentId != null) check(n.environmentId === environmentId, 'MISMATCH')
      const kind = n.kind
      check(
        kind === 'completed' ||
          kind === 'failed' ||
          kind === 'interrupted' ||
          kind === 'approval' ||
          kind === 'question',
      )
      return {
        id: id(n.id),
        conversationId: id(n.conversationId),
        kind,
        read: n.read === true,
        title: str(n.title),
        createdAt: time(n.createdAt),
        messageId: str(n.messageId),
        interactionId: str(n.interactionId),
        runId: str(n.runId),
      }
    }),
  )
  return { notices, unread: integer(feed.unread), notificationsEnabled: feed.notificationsEnabled === true }
}

function request(conversationId: string, runId: string, item: ChatPendingInteractionSnapshot): Pending {
  const base = { conversationId, runId, createdAt: Date.now() }
  switch (item.type) {
    case 'session_consent_requested':
      return { ...base, kind: 'consent', interactionId: runId }
    case 'user_prompt_requested':
      return {
        ...base,
        kind: 'input',
        interactionId: item.interactionId,
        title: item.prompt.title ?? undefined,
        questions: item.prompt.questions.map((q) => (q.isSecret ? { ...q, defaultValue: undefined } : q)),
      }
    case 'tool_approval_requested':
      return {
        ...base,
        kind: 'approval',
        interactionId: item.interactionId,
        title: item.name,
        target: item.target ?? undefined,
        details: item.argumentsPreview,
        toolCallId: item.toolCallId,
        source: item.source,
        serverId: item.serverId ?? undefined,
        sensitivity: item.sensitivity,
      }
  }
}

export function eventValue(raw: unknown): ChatProtocolEvent {
  check(validateEvent(raw))
  return raw
}
export function syncValue(raw: unknown, cid: string): ChatSyncResult {
  check(validateSync(raw))
  for (const run of raw.runs) {
    if (run.kind === 'snapshot') {
      const s = run.snapshot
      check(s.conversationId === cid && s.protocolVersion === 1)
      check(s.status === 'running' ? !s.terminal : s.terminal?.type === 'run_' + s.status)
    } else {
      check(run.events.every((e) => e.runId === run.runId && e.conversationId === cid))
    }
  }
  return raw
}
export function requests(sync: ChatSyncResult) {
  return sync.runs.flatMap((r) =>
    r.kind === 'snapshot' && r.snapshot.status === 'running'
      ? r.snapshot.pendingInteractions.map((p) => request(r.snapshot.conversationId, r.snapshot.runId, p))
      : [],
  )
}
function subagent(event: ChatSubagentSnapshot) {
  return {
    id: event.taskId,
    name: event.name,
    status: event.status,
    activity: event.preview ?? event.steps.at(-1),
  }
}
function update<T extends { id: string }>(items: T[], item: T) {
  const i = items.findIndex((t) => t.id === item.id)
  if (i < 0) return [...items, item]
  const next = items.slice()
  next[i] = item
  return next
}
function restore(window: Window, s: ChatRunSnapshot) {
  const old = window.runs.get(s.runId)
  if (old && old.seq >= s.lastSeq) return
  const terminal = s.status !== 'running'
  window.runs.set(s.runId, { messageId: s.messageId, seq: s.lastSeq, terminal })
  const chat = window.chat
  if (terminal && !chat.messages.some((m) => m.id === s.messageId && m.streaming)) return
  const existing = chat.messages.find((m) => m.id === s.messageId)
  const reasoning = s.reasoning || existing?.reasoning
  const message: Message = {
    id: s.messageId,
    role: 'assistant',
    streaming: !terminal,
    createdAt: existing?.createdAt ?? chat.updatedAt,
    content: s.terminal?.full ?? s.content,
    ...(reasoning ? { reasoning } : {}),
    error: s.terminal?.type === 'run_failed' ? s.terminal.error : undefined,
    tools: s.tools.map(tool),
  }
  const messages =
    s.terminal?.type === 'run_completed' && s.terminal.withdrawn
      ? chat.messages.filter((m) => m.id !== message.id)
      : update(chat.messages, message)
  const runId = terminal ? Array.from(window.runs).find(([, run]) => !run.terminal)?.[0] : s.runId
  window.chat = {
    ...chat,
    messages,
    runId,
    subagents: s.subagents.map(subagent),
    statusNote: !terminal ? (s.statusNote ?? undefined) : runId ? chat.statusNote : undefined,
    retryStatus: !terminal ? s.retryStatus : runId ? chat.retryStatus : undefined,
    compacting: !terminal ? isCompactingPhase(s.compaction?.phase) : runId ? chat.compacting : false,
    cliConnectingAgent: !terminal
      ? (s.cliConnectingAgent ?? undefined)
      : runId
        ? chat.cliConnectingAgent
        : undefined,
  }
}
export function syncRequest(cid: string, w?: Window) {
  return {
    request: {
      conversationId: cid,
      protocolVersion: 1,
      cursors: w ? Array.from(w.runs, ([runId, run]) => ({ runId, lastSeq: run.seq })) : [],
      ...(w?.source ? { after: { revision: w.historyRevision, source: w.source } } : {}),
    },
  }
}

/** A gap never advances state. The caller must catch up from the last committed sequence. */
export function applyEvent(w: Window, event: ChatProtocolEvent): 'gap' | 'changed' | 'settled' | 'ignored' {
  const chat = w.chat
  check(event.conversationId === chat.id && event.protocolVersion === 1)
  if (event.scope === 'conversation') {
    if (event.revision < chat.revision) return 'ignored'
    if (event.revision > chat.revision + 1) return 'gap'
    w.chat = {
      ...chat,
      revision: event.revision,
      title: event.type === 'title_updated' ? event.title : chat.title,
    }
    return 'changed'
  }
  const run = w.runs.get(event.runId)
  if (run && (run.terminal || run.seq >= event.seq)) return 'ignored'
  if (
    (!run && (event.type !== 'run_started' || event.seq !== 1 || event.baseRevision > chat.revision)) ||
    (run && (run.seq + 1 !== event.seq || event.messageId !== run.messageId))
  )
    return 'gap'
  let message = chat.messages.find((m) => m.id === event.messageId)
  if (!message)
    message = { id: event.messageId, content: '', role: 'assistant', streaming: true, createdAt: Date.now() }
  let next: Message = message
  let terminal = false,
    subagents = chat.subagents,
    revision = chat.revision,
    statusNote = chat.statusNote,
    retryStatus = chat.retryStatus,
    compacting = chat.compacting,
    cliConnectingAgent = chat.cliConnectingAgent
  switch (event.type) {
    case 'run_started':
      next = { ...message, streaming: true }
      statusNote = undefined
      retryStatus = undefined
      compacting = false
      cliConnectingAgent = undefined
      break
    case 'text_delta':
      next = { ...message, content: message.content + event.delta }
      cliConnectingAgent = undefined
      break
    case 'text_segment_replaced':
      next = { ...message, content: event.content }
      break
    case 'reasoning_delta':
      next = { ...message, reasoning: (message.reasoning ?? '') + event.delta }
      cliConnectingAgent = undefined
      break
    case 'tool_updated':
      next = { ...message, tools: update(message.tools ?? [], tool(event.tool)) }
      cliConnectingAgent = undefined
      break
    case 'stream_attempt_discarded':
      return 'gap'
    case 'subagent_updated':
      subagents = update(subagents, subagent(event))
      break
    case 'status_note_updated':
      statusNote = event.note ?? undefined
      retryStatus = event.retry
      break
    case 'compaction_updated':
      compacting = isCompactingPhase(event.phase)
      break
    case 'cli_connection_updated':
      cliConnectingAgent = event.agent ?? undefined
      break
    case 'run_completed':
    case 'run_cancelled':
    case 'run_failed':
      terminal = true
      next = {
        ...message,
        content: event.full,
        streaming: false,
        error: event.type === 'run_failed' ? event.error : undefined,
      }
      revision = Math.max(revision, event.conversationRevision)
      break
  }
  w.runs.set(event.runId, { messageId: event.messageId, seq: event.seq, terminal })
  const runId = terminal ? Array.from(w.runs).find(([, r]) => !r.terminal)?.[0] : event.runId
  if (!runId) {
    statusNote = undefined
    retryStatus = undefined
    compacting = false
    cliConnectingAgent = undefined
  }
  if (
    next === message &&
    chat.runId === runId &&
    chat.subagents === subagents &&
    chat.statusNote === statusNote &&
    chat.retryStatus === retryStatus &&
    chat.compacting === compacting &&
    chat.cliConnectingAgent === cliConnectingAgent
  )
    return 'ignored'
  const withdrawn = event.type === 'run_completed' && event.withdrawn
  w.chat = {
    ...chat,
    revision,
    subagents,
    runId,
    statusNote,
    retryStatus,
    compacting,
    cliConnectingAgent,
    messages: withdrawn ? chat.messages.filter((m) => m.id !== message.id) : update(chat.messages, next),
  }
  return terminal ? 'settled' : 'changed'
}

export function recover(current: Window, result: ChatSyncResult) {
  if (result.missingRunIds.length || result.conversationRevision === null) return false
  // Recovery can discover a gap in its final event. Commit the revision,
  // messages and run cursors together only after validating the whole batch.
  const w = { ...current, runs: new Map(current.runs) }
  const history = result.historyReplay
  if (history) {
    if (history.after.revision !== w.historyRevision || history.after.source !== w.source) return false
    for (const patch of history.patches) {
      if (patch.revision !== w.historyRevision + 1) return false
      w.historyRevision = patch.revision
      if (patch.revision < w.chat.revision) continue
      let title = w.chat.title
      for (const e of patch.events) if (e.type === 'title_updated') title = e.title
      w.chat = { ...w.chat, title, revision: patch.revision, updatedAt: time(patch.updatedAt) }
    }
    if (
      history.through.revision !== w.historyRevision ||
      history.through.revision !== result.conversationRevision
    )
      return false
    w.source = history.through.source
  }
  for (const r of result.runs) {
    if (r.kind === 'snapshot') restore(w, r.snapshot)
    else {
      for (const e of r.events) if (applyEvent(w, e) === 'gap') return false
      if ((w.runs.get(r.runId)?.seq ?? -1) < r.throughSeq) return false
    }
  }
  if (result.conversationRevision !== w.chat.revision || (w.source && w.historyRevision !== w.chat.revision))
    return false
  Object.assign(current, w)
  return true
}

export function delegationRows(value: unknown, parent: string): Subagent[] {
  return unique(
    rows(object(value).children).map((r) => {
      const threadId = id(r.threadId)
      check(threadId !== parent)
      const status = id(r.status)
      return {
        id: id(r.taskId),
        currentTaskId: id(r.currentTaskId),
        threadId,
        name: str(r.title) ?? threadId,
        runtime: str(r.runtime),
        model: str(r.model),
        status,
        waitingForInput: r.waitingForInput === true,
        activity: str(r.activity ?? r.error ?? r.result)?.slice(0, 2048),
        cancellable: ['queued', 'running', 'steering', 'waiting_for_children'].includes(status),
      }
    }),
  )
}

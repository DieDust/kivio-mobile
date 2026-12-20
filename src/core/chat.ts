import type {
  ChatPendingInteractionSnapshot,
  ChatProtocolEvent,
  ChatRunEventEnvelope,
  ChatRunSnapshot,
  ChatSubagentSnapshot,
  ChatSyncResult,
} from '../generated/chatProtocol'
import { validateEvent, validateSync } from '../generated/validators'
import type {
  Artifact,
  Chat,
  CompactionMarker,
  ContextUsage,
  GoalState,
  HtmlRenderRef,
  Message,
  MessageSegment,
  Notice,
  Pending,
  PlanState,
  Subagent,
  TodoItem,
} from './types'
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
function parseArtifact(raw: unknown): Artifact | undefined {
  if (!record(raw)) return undefined
  const name = str(raw.name)
  const mimeType = str(raw.mimeType ?? raw.mime_type) ?? 'application/octet-stream'
  if (!name) return undefined
  const dataUrlRaw = str(raw.dataUrl ?? raw.data_url)
  const dataUrl = dataUrlRaw && dataUrlRaw.startsWith('data:') && dataUrlRaw.length <= 2 * 1024 * 1024 ? dataUrlRaw : undefined
  const sizeBytes = typeof raw.sizeBytes === 'number' ? raw.sizeBytes : typeof raw.size_bytes === 'number' ? raw.size_bytes : undefined
  const path = str(raw.path ?? raw.filePath ?? raw.localPath)
  return {
    id: str(raw.id),
    name,
    mimeType,
    ...(dataUrl ? { dataUrl } : {}),
    ...(sizeBytes !== undefined ? { sizeBytes } : {}),
    ...(path ? { path } : {}),
  }
}

function parseArtifacts(raw: unknown): Artifact[] | undefined {
  if (!Array.isArray(raw) || !raw.length) return undefined
  const list = raw.map(parseArtifact).filter((item): item is Artifact => !!item)
  return list.length ? list : undefined
}

function parseHtmlRender(raw: unknown, status: string): HtmlRenderRef | undefined {
  if (!/^(?:completed|done|success)$/i.test(status)) return undefined
  if (!record(raw) || raw.type !== 'html_render') return undefined
  const attachmentId = str(raw.attachmentId ?? raw.attachment_id)
  if (!attachmentId || !/^htmlrender-[0-9a-fA-F-]{8,64}$/.test(attachmentId)) return undefined
  const title = str(raw.title)?.trim() || 'HTML'
  const height = typeof raw.height === 'number' && Number.isFinite(raw.height) ? Math.min(2000, Math.max(80, Math.round(raw.height))) : 360
  return { attachmentId, title, height }
}

function safeTokenId(raw: unknown): string | undefined {
  const s = str(raw)?.trim()
  if (!s || Object.hasOwn(Object.prototype, s)) return undefined
  return s
}

function parseTodos(raw: unknown): TodoItem[] | undefined {
  if (!record(raw) || !Array.isArray(raw.items)) return undefined
  const list: TodoItem[] = []
  for (const item of raw.items) {
    if (!record(item)) continue
    const itemId = safeTokenId(item.id)
    const content = str(item.content)?.trim()
    const st = str(item.status)
    if (!itemId || !content) continue
    const status =
      st === 'in_progress' || st === 'completed' || st === 'cancelled' || st === 'pending'
        ? st
        : 'pending'
    list.push({ id: itemId, content, description: str(item.description), status })
  }
  return list
}

function parsePlan(raw: unknown): PlanState | undefined {
  if (!record(raw)) return undefined
  const mode = raw.mode === 'plan' ? 'plan' : 'act'
  const status = raw.status === 'draft' || raw.status === 'approved' ? raw.status : 'empty'
  const doc = record(raw.document) ? raw.document : undefined
  const plan = str(raw.plan)
  if (mode === 'act' && status === 'empty' && !plan) return undefined
  const rawUpdated = raw.updatedAt ?? raw.updated_at
  return {
    mode,
    status,
    plan,
    title: doc ? str(doc.title) : undefined,
    path: doc ? str(doc.path) : undefined,
    updatedAt: typeof rawUpdated === 'number' ? time(rawUpdated) : Date.now(),
  }
}

function parseGoal(raw: unknown): GoalState | undefined {
  if (!record(raw)) return undefined
  const goalId = safeTokenId(raw.id)
  const objective = str(raw.objective)?.trim()
  const status = str(raw.status)?.trim()
  if (!goalId || !objective || !status) return undefined
  const criteria = Array.isArray(raw.criteria)
    ? raw.criteria
        .filter((c): c is Row => record(c))
        .map((c, idx) => ({
          id: safeTokenId(c.id) ?? `criterion_${idx}`,
          text: str(c.text)?.trim() ?? '',
          verified: c.verified === true,
          evidence: str(c.evidence),
        }))
        .filter((c) => !!c.text)
    : []
  const rawUpdated = raw.updatedAt ?? raw.updated_at
  return {
    id: goalId,
    objective,
    status,
    criteria,
    progressSummary: str(raw.progressSummary ?? raw.progress_summary),
    statusReason: str(raw.statusReason ?? raw.status_reason),
    updatedAt: typeof rawUpdated === 'number' && Number.isFinite(rawUpdated) ? time(rawUpdated) : Date.now(),
  }
}

function parseContextUsage(raw: unknown): ContextUsage | undefined {
  if (!record(raw)) return undefined
  const rawUsed =
    raw.usedTokens ??
    raw.reportedContextTokens ??
    raw.reported_context_tokens ??
    raw.estimatedInputTokens ??
    raw.estimated_input_tokens
  const used = typeof rawUsed === 'number' ? rawUsed : undefined
  if (used === undefined || !Number.isFinite(used) || used < 0) return undefined
  const rawWindow = raw.contextWindowTokens ?? raw.context_window_tokens
  const windowTokens = typeof rawWindow === 'number' && Number.isFinite(rawWindow) && rawWindow > 0 ? rawWindow : undefined
  const rawCache = raw.cacheReadTokens ?? raw.cache_read_tokens
  const cacheRead = typeof rawCache === 'number' && Number.isFinite(rawCache) && rawCache > 0 ? rawCache : undefined
  if (used === 0 && !windowTokens) return undefined
  return {
    usedTokens: Math.round(used),
    ...(windowTokens ? { contextWindowTokens: Math.round(windowTokens) } : {}),
    ...(cacheRead ? { cacheReadTokens: Math.round(cacheRead) } : {}),
  }
}

function parseCompactionMarker(raw: unknown): CompactionMarker | undefined {
  if (!record(raw)) return undefined
  const markerId = safeTokenId(raw.id)
  if (!markerId) return undefined
  const before = raw.tokenEstimateBefore ?? raw.token_estimate_before
  const after = raw.tokenEstimateAfter ?? raw.token_estimate_after
  const created = raw.createdAt ?? raw.created_at
  return {
    id: markerId,
    kind: 'compaction',
    afterMessageId: str(
      raw.displayAfterMessageId ??
        raw.display_after_message_id ??
        raw.sourceUntilMessageId ??
        raw.source_until_message_id,
    ),
    beforeTokens: typeof before === 'number' && Number.isFinite(before) ? Math.round(before) : 0,
    afterTokens: typeof after === 'number' && Number.isFinite(after) ? Math.round(after) : 0,
    summary: str(raw.summaryContent ?? raw.summary_content)?.slice(0, 600),
    createdAt: typeof created === 'number' && Number.isFinite(created) ? time(created) : Date.now(),
  }
}

function parseClearMarker(raw: unknown): CompactionMarker | undefined {
  if (!record(raw)) return undefined
  const markerId = safeTokenId(raw.id)
  if (!markerId) return undefined
  const created = raw.createdAt ?? raw.created_at
  return {
    id: markerId,
    kind: 'clear',
    afterMessageId: str(raw.sourceUntilMessageId ?? raw.source_until_message_id),
    beforeTokens: 0,
    afterTokens: 0,
    createdAt: typeof created === 'number' && Number.isFinite(created) ? time(created) : Date.now(),
  }
}

function parseTimelineBoundaries(ctxState: Row | undefined): CompactionMarker[] | undefined {
  if (!ctxState) return undefined
  const rawCompactions = ctxState.compactionBoundaries ?? ctxState.compaction_boundaries
  const rawClears = ctxState.clearBoundaries ?? ctxState.clear_boundaries
  const list: CompactionMarker[] = []
  if (Array.isArray(rawCompactions)) {
    for (const item of rawCompactions) {
      const m = parseCompactionMarker(item)
      if (m) list.push(m)
    }
  }
  if (Array.isArray(rawClears)) {
    for (const item of rawClears) {
      const m = parseClearMarker(item)
      if (m) list.push(m)
    }
  }
  return list.length ? list : undefined
}

function tool(raw: unknown): Tool {
  const t = object(raw)
  const status = id(t.status)
  const sensitive = !!t.sensitive || /ask_user|credential|login|password/i.test(String(t.name))
  const artifacts = !sensitive ? parseArtifacts(t.artifacts) : undefined
  const htmlRender = !sensitive ? parseHtmlRender(t.structured_content ?? t.structuredContent, status) : undefined
  return {
    id: id(t.id),
    name: id(t.name),
    status,
    ...(!sensitive
      ? {
          output: str(t.result_preview ?? t.resultPreview)?.slice(0, 16384),
          error: str(t.error)?.slice(0, 1024),
          arguments: str(t.argumentsPreview ?? t.arguments)?.slice(0, 1024),
          ...(artifacts ? { artifacts } : {}),
          ...(htmlRender ? { htmlRender } : {}),
        }
      : {}),
  }
}

function isCompactingPhase(phase?: string | null): boolean {
  return Boolean(phase && !/^(completed|done|failed|idle|cancelled)$/i.test(phase.trim()))
}

function parseTurnModelLabel(raw: unknown): string | undefined {
  if (typeof raw === 'string') return raw.trim() || undefined
  if (!record(raw)) return undefined
  const cur = record(raw.current) ? raw.current : raw
  const name = str(cur.model_name ?? cur.modelName ?? cur.model ?? cur.provider_name ?? cur.providerName)?.trim()
  if (!name) return undefined
  const effort = str(cur.effort)?.trim()
  return effort ? `${name} (${effort})` : name
}

function parseSegment(raw: unknown): MessageSegment | undefined {
  if (!record(raw)) return undefined
  const segId = safeTokenId(raw.id)
  const kind = raw.kind
  if (!segId || (kind !== 'text' && kind !== 'reasoning' && kind !== 'tool')) return undefined
  const phase = str(raw.phase) ?? 'plain'
  const order = typeof raw.order === 'number' && Number.isFinite(raw.order) ? raw.order : 0
  const rawStep = raw.stepNumber ?? raw.step_number
  const stepNumber = typeof rawStep === 'number' && Number.isFinite(rawStep) ? rawStep : undefined
  const round = typeof raw.round === 'number' && Number.isFinite(raw.round) ? raw.round : undefined
  const text = typeof raw.text === 'string' ? raw.text : undefined
  const toolCallId = str(raw.toolCallId ?? raw.tool_call_id)
  return {
    id: segId,
    kind,
    phase,
    order,
    ...(stepNumber !== undefined ? { stepNumber } : {}),
    ...(round !== undefined ? { round } : {}),
    ...(text !== undefined ? { text } : {}),
    ...(toolCallId ? { toolCallId } : {}),
  }
}

function parseSegments(raw: unknown): MessageSegment[] | undefined {
  if (!Array.isArray(raw) || !raw.length) return undefined
  const list = raw.map(parseSegment).filter((item): item is MessageSegment => !!item)
  if (!list.length) return undefined
  return list.sort((a, b) => a.order - b.order)
}

function nextSegmentOrder(segments: MessageSegment[] | undefined): number {
  if (!segments?.length) return 1
  return segments.reduce((max, seg) => Math.max(max, seg.order), 0) + 1
}

function upsertSegment(
  segments: MessageSegment[] | undefined,
  incoming: MessageSegment,
  delta = '',
): MessageSegment[] {
  const list = segments ? segments.slice() : []
  let idx = -1
  for (let i = list.length - 1; i >= 0; i -= 1) {
    const s = list[i]!
    if (
      s.id === incoming.id ||
      (incoming.kind === 'tool' && s.kind === 'tool' && !!incoming.toolCallId && s.toolCallId === incoming.toolCallId)
    ) {
      idx = i
      break
    }
  }
  const existing = idx >= 0 ? list[idx] : undefined
  const nextText =
    incoming.kind === 'tool'
      ? incoming.text ?? existing?.text
      : (() => {
          const base = existing?.text ?? incoming.text ?? ''
          const append = !existing && incoming.text && incoming.text === delta ? '' : delta
          return `${base}${append}`
        })()
  const merged: MessageSegment = {
    ...existing,
    ...incoming,
    ...(nextText !== undefined ? { text: nextText } : {}),
  }
  if (idx >= 0) {
    list[idx] = merged
  } else {
    list.push(merged)
  }
  return list.sort((a, b) => a.order - b.order)
}

function upsertToolSegment(segments: MessageSegment[] | undefined, toolId: string, round?: number): MessageSegment[] {
  if (segments?.some((s) => s.kind === 'tool' && s.toolCallId === toolId)) return segments
  return upsertSegment(segments, {
    id: `seg_tool_${toolId}`,
    kind: 'tool',
    phase: 'tool_loop',
    order: nextSegmentOrder(segments),
    ...(round !== undefined ? { round } : {}),
    toolCallId: toolId,
  })
}

function messages(raw: unknown) {
  return unique(
    rows(raw).map((m): Message => {
      check(typeof m.content === 'string')
      const reasoning = str(m.reasoning ?? m.thinking)
      const turnModel = parseTurnModelLabel(m.turn_model ?? m.turnModel)
      const segments = parseSegments(m.segments)
      const artifacts = parseArtifacts(m.artifacts)
      const delegationTaskId = str(m.delegation_task_id ?? m.delegationTaskId)
      const rawIrc = m.irc_message ?? m.ircMessage
      const ircMessage =
        record(rawIrc) && str(rawIrc.fromAgent ?? rawIrc.from_agent)
          ? {
              fromAgent: str(rawIrc.fromAgent ?? rawIrc.from_agent)!,
              toAgent: str(rawIrc.toAgent ?? rawIrc.to_agent) ?? 'main',
              content: str(rawIrc.content) ?? '',
              ...(rawIrc.progress === true ? { progress: true } : {}),
            }
          : undefined
      return {
        id: id(m.id),
        role: m.role === 'assistant' || m.role === 'user' ? m.role : 'system',
        content: m.content,
        ...(reasoning ? { reasoning } : {}),
        ...(turnModel ? { turnModel } : {}),
        ...(segments ? { segments } : {}),
        createdAt: time(m.timestamp),
        tools: rows(m.tool_calls ?? []).map(tool),
        attachments: rows(m.attachments ?? []).map((a) => ({
          name: str(a.name ?? a.filename) ?? 'File',
          ...(str(a.path) ? { path: str(a.path) } : {}),
          ...(str(a.mimeType ?? a.mime_type ?? a.type) ? { mimeType: str(a.mimeType ?? a.mime_type ?? a.type) } : {}),
          ...(typeof a.content === 'string' && a.content.length > 0 ? { content: a.content.slice(0, 65536) } : {}),
        })),
        ...(artifacts ? { artifacts } : {}),
        diffId: record(m.turn_diff) ? str(m.turn_diff.diffId) : undefined,
        error: m.stream_outcome === 'error' ? (str(m.error) ?? 'Failed') : undefined,
        ...(delegationTaskId ? { delegationTaskId } : {}),
        ...(ircMessage ? { ircMessage } : {}),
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
  const ctxState = record(c.context_state ?? c.contextState) ? (c.context_state ?? c.contextState) as Row : undefined
  const compactions = parseTimelineBoundaries(ctxState)
  const todos = parseTodos(c.agent_todo_state ?? c.todo_state ?? c.todoState)
  const plan = parsePlan(c.agent_plan_state ?? c.plan_state ?? c.planState)
  const goal = parseGoal(c.goal_state ?? c.goalState)
  const contextUsage = parseContextUsage(ctxState)
  const runtimeAgentId =
    runtime.kind === 'external'
      ? str(runtime.externalAgentId ?? runtime.external_agent_id)
      : str(runtime.kind)
  const reasoningEffort =
    runtime.kind === 'external'
      ? str(runtime.externalReasoning ?? runtime.external_reasoning)
      : str(c.thinking_level ?? c.thinkingLevel)
  const runtimeLocked = c.runtime_locked === true || c.runtimeLocked === true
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
      ...(runtimeAgentId ? { agentId: runtimeAgentId } : {}),
      model: str(runtime.externalModel ?? runtime.external_model ?? c.model),
      ...(reasoningEffort ? { reasoningEffort } : {}),
      ...(runtimeLocked ? { runtimeLocked: true } : {}),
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
      ...(todos?.length ? { todos } : {}),
      ...(plan ? { plan } : {}),
      ...(goal ? { goal } : {}),
      ...(contextUsage ? { contextUsage } : {}),
      ...(compactions?.length ? { compactions } : {}),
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
function subagent(event: ChatSubagentSnapshot): Subagent {
  return {
    id: event.taskId,
    name: event.name,
    status: event.status,
    ...(event.model ? { model: event.model } : {}),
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
  const segments = parseSegments(s.segments) ?? existing?.segments
  const lastWarning = s.warnings.at(-1)
  const hookWarning = lastWarning ? `${lastWarning.hookName}: ${lastWarning.message}` : chat.hookWarning
  const message: Message = {
    id: s.messageId,
    role: 'assistant',
    streaming: !terminal,
    createdAt: existing?.createdAt ?? chat.updatedAt,
    content: s.terminal?.full ?? s.content,
    ...(reasoning ? { reasoning } : {}),
    ...(existing?.turnModel ? { turnModel: existing.turnModel } : {}),
    ...(segments ? { segments } : {}),
    ...(existing?.attachments ? { attachments: existing.attachments } : {}),
    ...(existing?.artifacts ? { artifacts: existing.artifacts } : {}),
    error: s.terminal?.type === 'run_failed' ? s.terminal.error : undefined,
    tools: s.tools.map(tool),
  }
  const messages =
    s.terminal?.type === 'run_completed' && s.terminal.withdrawn
      ? chat.messages.filter((m) => m.id !== message.id)
      : update(chat.messages, message)
  const runId = terminal ? Array.from(window.runs).find(([, run]) => !run.terminal)?.[0] : s.runId
  const todos = parseTodos(s.todoState) ?? chat.todos
  const plan = parsePlan(s.planState) ?? chat.plan
  const contextUsage = parseContextUsage(s.contextUsage) ?? chat.contextUsage
  const compactionMarker = parseCompactionMarker(s.compaction?.boundary)
  const compactions = compactionMarker ? update(chat.compactions ?? [], compactionMarker) : chat.compactions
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
    ...(hookWarning ? { hookWarning } : {}),
    ...(todos ? { todos } : {}),
    ...(plan ? { plan } : {}),
    ...(contextUsage ? { contextUsage } : {}),
    ...(compactions ? { compactions } : {}),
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
    if (event.type === 'conversation_updated') {
      if (event.revision === chat.revision && Boolean(chat.archived) === event.archived) return 'ignored'
      w.chat = { ...chat, archived: event.archived }
      return 'gap'
    }
    if (event.revision > chat.revision + 1) return 'gap'
    let nextChat: Chat = { ...chat, revision: event.revision }
    if (event.type === 'title_updated') nextChat = { ...nextChat, title: event.title }
    else if (event.type === 'turn_model_updated') {
      const label = parseTurnModelLabel(event.turnModel)
      if (label && nextChat.messages.some((m) => m.id === event.messageId)) {
        nextChat = {
          ...nextChat,
          messages: nextChat.messages.map((m) => (m.id === event.messageId ? { ...m, turnModel: label } : m)),
        }
      }
    } else if (event.type === 'todo_updated') nextChat = { ...nextChat, todos: parseTodos(event.todoState) }
    else if (event.type === 'plan_updated') nextChat = { ...nextChat, plan: parsePlan(event.planState) }
    else if (event.type === 'goal_updated') nextChat = { ...nextChat, goal: parseGoal(event.goalState) }
    else if (event.type === 'context_updated') {
      const ctxUsage = parseContextUsage(event.contextState) ?? nextChat.contextUsage
      const bounds =
        (record(event.contextState) ? parseTimelineBoundaries(event.contextState as Row) : undefined) ??
        nextChat.compactions
      nextChat = { ...nextChat, contextUsage: ctxUsage, compactions: bounds }
    }
    w.chat = nextChat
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
    cliConnectingAgent = chat.cliConnectingAgent,
    hookWarning = chat.hookWarning,
    restoredQueuedTexts = chat.restoredQueuedTexts,
    todos = chat.todos,
    plan = chat.plan,
    contextUsage = chat.contextUsage,
    compactions = chat.compactions
  switch (event.type) {
    case 'run_started':
      next = { ...message, streaming: true }
      statusNote = undefined
      retryStatus = undefined
      compacting = false
      cliConnectingAgent = undefined
      hookWarning = undefined
      break
    case 'text_delta': {
      const seg = parseSegment(event.segment)
      let nextSegments = message.segments
      if (seg) {
        nextSegments = upsertSegment(nextSegments, seg, event.delta)
      } else if (event.delta) {
        const tail = nextSegments?.at(-1)
        if (tail?.kind === 'text') {
          nextSegments = upsertSegment(nextSegments, { ...tail, text: tail.text ?? '' }, event.delta)
        } else {
          const order = nextSegmentOrder(nextSegments)
          nextSegments = upsertSegment(
            nextSegments,
            { id: `seg_text_${order}`, kind: 'text', phase: 'answer', order, text: '' },
            event.delta,
          )
        }
      }
      next = {
        ...message,
        content: message.content + event.delta,
        ...(nextSegments ? { segments: nextSegments } : {}),
      }
      cliConnectingAgent = undefined
      break
    }
    case 'text_segment_replaced': {
      const nextSegments = message.segments?.some((s) => s.id === event.segmentId)
        ? message.segments.map((s) => (s.id === event.segmentId ? { ...s, text: event.text } : s))
        : message.segments
      next = {
        ...message,
        content: event.content,
        ...(nextSegments ? { segments: nextSegments } : {}),
      }
      break
    }
    case 'reasoning_delta': {
      const seg = parseSegment(event.segment)
      const nextSegments = seg ? upsertSegment(message.segments, seg, event.delta) : message.segments
      next = {
        ...message,
        reasoning: (message.reasoning ?? '') + event.delta,
        ...(nextSegments ? { segments: nextSegments } : {}),
      }
      cliConnectingAgent = undefined
      break
    }
    case 'tool_updated': {
      const parsedTool = tool(event.tool)
      const seededSegments =
        !message.segments?.length && message.content
          ? [{ id: 'seg_text_1', kind: 'text' as const, phase: 'tool_loop', order: 1, text: message.content }]
          : message.segments
      const nextSegments = upsertToolSegment(seededSegments, parsedTool.id, event.tool.round)
      next = { ...message, tools: update(message.tools ?? [], parsedTool), segments: nextSegments }
      cliConnectingAgent = undefined
      break
    }
    case 'stream_attempt_discarded':
      return 'gap'
    case 'subagent_updated':
      subagents = update(subagents, subagent(event))
      break
    case 'status_note_updated':
      statusNote = event.note ?? undefined
      retryStatus = event.retry
      break
    case 'compaction_updated': {
      compacting = isCompactingPhase(event.phase)
      const marker = parseCompactionMarker(event.boundary)
      if (marker) compactions = update(compactions ?? [], marker)
      break
    }
    case 'todo_updated':
      todos = parseTodos(event.todoState)
      break
    case 'plan_updated':
      plan = parsePlan(event.planState)
      break
    case 'context_usage_updated':
      contextUsage = parseContextUsage(event.usage) ?? contextUsage
      break
    case 'cli_connection_updated':
      cliConnectingAgent = event.agent ?? undefined
      break
    case 'hook_failed':
      hookWarning = `${event.hookName}: ${event.message}`
      break
    case 'queued_texts_restored': {
      const clean = event.texts.filter((s) => typeof s === 'string' && s.trim().length > 0)
      if (clean.length) {
        restoredQueuedTexts = [...(restoredQueuedTexts ?? []), ...clean]
      }
      break
    }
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
    chat.cliConnectingAgent === cliConnectingAgent &&
    chat.hookWarning === hookWarning &&
    chat.restoredQueuedTexts === restoredQueuedTexts &&
    chat.todos === todos &&
    chat.plan === plan &&
    chat.contextUsage === contextUsage &&
    chat.compactions === compactions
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
    ...(hookWarning ? { hookWarning } : { hookWarning: undefined }),
    ...(restoredQueuedTexts?.length ? { restoredQueuedTexts } : {}),
    todos,
    plan,
    contextUsage,
    compactions,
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
      let nextChat: Chat = { ...w.chat, revision: patch.revision, updatedAt: time(patch.updatedAt) }
      for (const e of patch.events) {
        if (e.type === 'conversation_updated') return false
        if (e.type === 'title_updated') nextChat = { ...nextChat, title: e.title }
        else if (e.type === 'turn_model_updated') {
          const label = parseTurnModelLabel(e.turnModel)
          if (label && nextChat.messages.some((m) => m.id === e.messageId)) {
            nextChat = {
              ...nextChat,
              messages: nextChat.messages.map((m) => (m.id === e.messageId ? { ...m, turnModel: label } : m)),
            }
          }
        } else if (e.type === 'todo_updated') nextChat = { ...nextChat, todos: parseTodos(e.todoState) }
        else if (e.type === 'plan_updated') nextChat = { ...nextChat, plan: parsePlan(e.planState) }
        else if (e.type === 'goal_updated') nextChat = { ...nextChat, goal: parseGoal(e.goalState) }
        else if (e.type === 'context_updated') {
          const ctxUsage = parseContextUsage(e.contextState) ?? nextChat.contextUsage
          const bounds =
            (record(e.contextState) ? parseTimelineBoundaries(e.contextState as Row) : undefined) ??
            nextChat.compactions
          nextChat = { ...nextChat, contextUsage: ctxUsage, compactions: bounds }
        }
      }
      w.chat = nextChat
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

function optionalEpochMs(value: unknown): number | undefined {
  if (typeof value !== 'number' || !Number.isFinite(value) || value <= 0) return undefined
  return value < 1e12 ? value * 1000 : value
}

export function delegationRows(value: unknown, parent: string): Subagent[] {
  return unique(
    rows(object(value).children).map((r) => {
      const threadId = id(r.threadId)
      check(threadId !== parent)
      const status = id(r.status)
      const parentMessageId = str(r.parentMessageId)
      const rawCreatedAt = optionalEpochMs(r.createdAt)
      const startedAt = optionalEpochMs(r.startedAt)
      const finishedAt = optionalEpochMs(r.finishedAt)
      const result = str(r.result)?.slice(0, 8192)
      const error = str(r.error)?.slice(0, 2048)
      return {
        id: id(r.taskId),
        currentTaskId: id(r.currentTaskId),
        threadId,
        ...(parentMessageId ? { parentMessageId } : {}),
        ...(rawCreatedAt !== undefined ? { createdAt: rawCreatedAt } : {}),
        ...(startedAt !== undefined ? { startedAt } : {}),
        ...(finishedAt !== undefined ? { finishedAt } : {}),
        ...(result ? { result } : {}),
        ...(error ? { error } : {}),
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

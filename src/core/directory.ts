import type { Host, Bot, Thread } from './types'
import { agent, check, id, integer, object, record, rows, str, time, unique, type Row } from './decode'
import { applyConversationPins, type ConversationPin } from './shared/conversationPins'
import {
  applyShellStreamEventsWithStatus,
  normalizeShellResolvedChangeRow,
  normalizeShellSnapshot,
  normalizeShellStoredEvent,
  normalizeShellThreadRow,
  type ShellSnapshot,
  type ShellStreamDeltaEvent,
  type ShellThreadRow,
} from './shared/shellReducer'

export type Directory = Pick<Host, 'projects' | 'sets' | 'bots' | 'threads'>
export type Pins = Record<string, ConversationPin[]>

export function pins(value: unknown): Pins {
  const input = object(object(value).pins)
  return Object.fromEntries(
    Object.entries(input).map(([key, list]) => [
      id(key),
      rows(list).map((entry) => ({ id: id(entry.id), row: integer(entry.row) })),
    ]),
  )
}

function decodeBot(value: unknown): Bot {
  const raw = object(value)
  const r = record(raw.bot) ? { ...raw, ...raw.bot } : raw
  const avatar = record(r.avatar) ? r.avatar : {}
  const runtime = record(r.runtime) ? r.runtime : {}
  const data = str(avatar.dataUrl)
  return {
    id: id(r.id),
    name: id(r.name),
    updatedAt: time(r.updatedAt),
    homeConversationId: str(r.homeConversationId),
    paused: r.paused === true,
    needsYouCount: integer(r.needsYouCount ?? r.needs_you_count ?? 0),
    runningCount: integer(r.runningCount ?? r.running_count ?? 0),
    agent: agent(runtime.agentRuntime) ?? str(r.agent),
    color: str(r.color),
    avatar:
      data && /^data:image\/(png|jpeg|webp);base64,/i.test(data)
        ? data
        : str(avatar.emoji ?? avatar.id ?? r.avatar),
  }
}

function decodeThread(value: unknown): Thread {
  const r = object(value)
  const extra = record(r.extra) ? r.extra : {}
  const rawStatus = str(r.status)
  const runningFlag =
    typeof r.isRunning === 'boolean'
      ? r.isRunning
      : typeof r.is_running === 'boolean'
        ? r.is_running
        : undefined
  const statusRunning =
    rawStatus === 'running' ||
    rawStatus === 'preparing' ||
    (rawStatus !== undefined && rawStatus.startsWith('waiting_for_'))
  const isRunning = runningFlag !== undefined ? runningFlag : statusRunning
  return {
    id: id(r.id),
    title: str(r.title) ?? '',
    projectId: str(r.projectId ?? r.project_id),
    setId: str(r.setId ?? r.set_id),
    botId: str(r.botId ?? r.bot_id),
    preview: str(r.preview ?? extra.preview),
    agent: agent(r.agent_runtime ?? extra.agent_runtime) ?? str(r.model ?? r.agent),
    status: isRunning ? 'running' : 'idle',
    updatedAt: time(r.updatedAt ?? r.updated_at),
    createdAt: time(r.createdAt ?? r.created_at),
    pinned: (r.pinned ?? r.isPinned) === true,
    unread: r.unread === true,
  }
}

function recentBots(bots: Bot[], threads: Thread[]) {
  if (!bots.length) return bots
  const latest = new Map<string, Thread>()
  for (const t of threads)
    if (t.botId && (latest.get(t.botId)?.updatedAt ?? -1) < t.updatedAt) latest.set(t.botId, t)
  return bots.map((b) => {
    const t = latest.get(b.id)
    if (!t) return b.preview ? { ...b, preview: undefined } : b
    if (t.preview === b.preview && t.updatedAt <= b.updatedAt) return b
    return { ...b, updatedAt: Math.max(b.updatedAt, t.updatedAt), preview: t.preview }
  })
}

function project(s: ShellSnapshot): Directory {
  const threads = unique(s.threads.filter((t) => !t.archived && !t.lineage?.parentThreadId).map(decodeThread))
  const bots = recentBots(unique(s.bots.map(decodeBot)), threads)
  return {
    threads,
    bots,
    projects: unique(
      s.projects.map((p) => ({ id: id(p.id), name: id(p.name), workspaceRoot: str(p.workspaceRoot) })),
    ),
    sets: unique(s.sets.map((p) => ({ id: id(p.id), name: id(p.name) }))),
  }
}

export function orderThreads(threads: Thread[], positions: Pins): Thread[] {
  const grouped = new Map<string, Thread[]>()
  for (const t of threads) {
    const group = t.projectId ?? t.setId ?? ''
    const list = grouped.get(group) ?? []
    list.push(t)
    grouped.set(group, list)
  }
  return Array.from(grouped, ([group, items]) =>
    applyConversationPins(
      items.sort((a, b) => b.updatedAt - a.updatedAt),
      positions[group] ?? [],
    ),
  ).flat()
}

export interface Shell extends Directory {
  sequence: number
  hasOlder?: boolean
  hiddenThreads?: ShellThreadRow[]
}
function isHiddenThread(t: ShellThreadRow): boolean {
  return Boolean(t.archived || t.lineage?.parentThreadId)
}
function collectHiddenThreads(s: ShellSnapshot): ShellThreadRow[] {
  return unique([...s.threads.filter(isHiddenThread), ...s.archivedThreads.map((t) => (t.archived ? t : { ...t, archived: true }))])
}
function baseSnapshot(value: Shell): ShellSnapshot {
  return {
    ...value,
    threads: value.hiddenThreads?.length ? [...value.threads, ...value.hiddenThreads] : value.threads,
    snapshotSequence: value.sequence,
    archivedThreads: [],
    projects: value.projects.map((p) => ({ ...p, workspaceRoot: p.workspaceRoot ?? '' })),
  }
}
function fromDelta(base: Shell, events: ShellStreamDeltaEvent[], through?: number): Shell {
  const result = applyShellStreamEventsWithStatus(baseSnapshot(base), events)
  check(!result.missingPatchTarget && !result.sequenceGap)
  const sequence = result.snapshot.snapshotSequence
  check(through === undefined || sequence >= through)
  const prevThreads = new Map(base.threads.map((t) => [t.id, t]))
  const prevBots = new Map(base.bots.map((b) => [b.id, b]))
  const threads = result.snapshot.threads
    .filter((t) => !isHiddenThread(t))
    .map((t) => (prevThreads.get(t.id) === t ? (t as Thread) : decodeThread(t)))
  const hiddenThreads = collectHiddenThreads(result.snapshot)
  const bots = result.snapshot.bots.map((b) => (prevBots.get(b.id) === b ? (b as Bot) : decodeBot(b)))
  const groups = project({ ...result.snapshot, threads: [], bots: [] })
  return {
    ...groups,
    sequence,
    hasOlder: base.hasOlder,
    ...(hiddenThreads.length ? { hiddenThreads } : {}),
    threads: unique(threads),
    bots: recentBots(unique(bots), threads),
  }
}

const NEWEST_SETTLED_PER_GROUP = 25

function threadGroupKey(t: Pick<Thread, 'botId' | 'projectId' | 'setId'>): string {
  if (t.botId) return 'bot:' + t.botId
  if (t.projectId) return 'project:' + t.projectId
  if (t.setId) return 'set:' + t.setId
  return 'unassigned'
}

function countRowGroupKey(r: Row): string | undefined {
  const explicit = str(r.groupKey ?? r.group_key)
  if (explicit) return explicit
  const botId = str(r.botId ?? r.bot_id)
  if (botId) return 'bot:' + botId
  const projectId = str(r.projectId ?? r.project_id)
  if (projectId) return 'project:' + projectId
  const setId = str(r.setId ?? r.set_id)
  if (setId) return 'set:' + setId
  return undefined
}

/** Only gap-free, normalized projections may advance the cursor. HTTP and WS use the same reducer. */
export function applyDirectory(base: Shell | undefined, input: unknown): Shell {
  const frame = object(input)
  const type = frame.type ?? 'shell_' + String(frame.mode)
  if (type === 'shell_snapshot') {
    const raw = object(frame.snapshot ?? frame)
    const sequence = integer(raw.snapshotSequence)
    for (const k of ['projects', 'sets', 'threads', 'bots']) rows(raw[k])
    const normalized = normalizeShellSnapshot(raw)
    const decoded = project(normalized)
    const hiddenThreads = collectHiddenThreads(normalized)
    const countRows = record(raw.olderSettled) ? rows(raw.olderSettled.counts ?? []) : []
    const positiveCounts = countRows.filter((r) => integer(r.count) > 0)
    const hasOlder = positiveCounts.length > 0
    if (base && hasOlder) {
      const trimmedGroups = new Set<string>()
      for (const r of positiveCounts) {
        const gkey = countRowGroupKey(r)
        if (gkey) trimmedGroups.add(gkey)
      }
      const hasScopedGroups = trimmedGroups.size > 0
      const settledByGroup = new Map<string, { count: number; minUpdatedAt: number }>()
      for (const t of decoded.threads) {
        if (t.status === 'running' || t.pinned || t.unread) continue
        const gkey = threadGroupKey(t)
        const cur = settledByGroup.get(gkey)
        if (cur) {
          cur.count += 1
          if (t.updatedAt < cur.minUpdatedAt) cur.minUpdatedAt = t.updatedAt
        } else {
          settledByGroup.set(gkey, { count: 1, minUpdatedAt: t.updatedAt })
        }
      }
      const present = new Set(decoded.threads.map((t) => t.id))
      const excluded = new Set(hiddenThreads.map((t) => t.id))
      const projectIds = new Set(decoded.projects.map((p) => p.id))
      const setIds = new Set(decoded.sets.map((s) => s.id))
      for (const t of base.threads) {
        if (present.has(t.id) || excluded.has(t.id)) continue
        if (t.projectId && !projectIds.has(t.projectId)) continue
        if (t.setId && !setIds.has(t.setId)) continue
        const gkey = threadGroupKey(t)
        if (hasScopedGroups && !trimmedGroups.has(gkey)) continue
        const kept = settledByGroup.get(gkey)
        if (kept && kept.count >= NEWEST_SETTLED_PER_GROUP && t.updatedAt > kept.minUpdatedAt) continue
        // Active running conversations are always included in snapshot.threads;
        // any retained olderSettled row from a prior snapshot has already settled.
        decoded.threads.push(t.status === 'running' ? { ...t, status: 'idle' } : t)
      }
    }
    return {
      ...decoded,
      ...(hiddenThreads.length ? { hiddenThreads } : {}),
      bots: recentBots(decoded.bots, decoded.threads),
      sequence,
      hasOlder,
    }
  }
  check(base)
  const through = frame.throughSequence == null ? undefined : integer(frame.throughSequence)
  if (type === 'shell_changes') {
    const changes = rows(frame.rows).map((r) => {
      const change = normalizeShellResolvedChangeRow(r)
      check(change && (!change.row || change.id === change.row.id))
      return change
    })
    if (frame.changes !== undefined) check(rows(frame.changes).length === changes.length)
    return fromDelta(
      base,
      [{ kind: 'changes', changes, sequence: through ?? integer(frame.sequence) }],
      through,
    )
  }
  if (type === 'shell_ancestor_backfill') {
    return fromDelta(base, [
      {
        kind: 'thread.ancestors',
        sequence: integer(frame.sequence),
        threads: rows(frame.ancestors).map(normalizeShellThreadRow),
      },
    ])
  }
  check(type === 'shell_events' || type === 'shell_event')
  const events = (type === 'shell_event' ? [object(frame.event)] : rows(frame.events ?? frame.items)).map(
    (r) => {
      const event = normalizeShellStoredEvent(r)
      check(event)
      if (event.kind === 'thread.updated' && r.aggregateId !== undefined)
        check(event.thread.id === r.aggregateId)
      return event
    },
  )
  return fromDelta(base, events, through)
}

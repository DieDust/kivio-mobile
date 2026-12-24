import type { Host, Thread } from '../core/types'
import type { Target } from '../ui/flow'
import { isToolActive } from '../ui/streamMotion'

export type ActivityPhase =
  | 'waiting_for_approval'
  | 'waiting_for_input'
  | 'failed'
  | 'starting'
  | 'running'
  | 'completed'
  | 'stale'

export interface ActivityRow {
  title: string
  context: string
  phase: ActivityPhase
  status: string
}

export interface ActivityPayload {
  summary: string
  attention: string
  compactLabel: string
  staleLabel: string
  activeCount: number
  startedAt?: number
  rows: ActivityRow[]
}

export interface ActivitySnapshot {
  target?: Target
  label: string
  stamp: string
  active: boolean
  payload: ActivityPayload
}

// Repainting a widget, changing language or restarting the app does not
// establish a fresh sync. A combined count is as old as its oldest source.
export function shortcutSyncTime(hosts: readonly Host[]) {
  const sources = hosts.filter((h) => !['login', 'revoked', 'approval', 'mismatch'].includes(h.status))
  if (
    !sources.length ||
    sources.some((h) => h.status !== 'online' || !h.inboxReady || !h.lastSync || !Number.isFinite(h.lastSync))
  )
    return
  return Math.min(...sources.map((h) => h.lastSync!))
}

function clampText(value: string | undefined, maxChars: number): string {
  const clean = (value ?? '').replace(/\s+/g, ' ').trim()
  if (!clean) return ''
  const chars = Array.from(clean)
  return chars.length > maxChars ? chars.slice(0, maxChars - 1).join('') + '…' : chars.join('')
}

function phasePriority(phase: ActivityPhase): number {
  if (phase === 'waiting_for_approval' || phase === 'waiting_for_input') return 0
  if (phase === 'failed') return 1
  if (phase === 'running' || phase === 'starting') return 2
  return 3
}

function threadContext(host: Host, thread?: Thread): string {
  if (thread?.projectId) {
    const project = host.projects.find((p) => p.id === thread.projectId)
    if (project?.name) return clampText(project.name, 26)
  }
  if (thread?.setId) {
    const set = host.sets.find((s) => s.id === thread.setId)
    if (set?.name) return clampText(set.name, 26)
  }
  return clampText(host.label, 26)
}

function threadDisplayTitle(host: Host, conversationId: string, fallback?: string): string {
  const thread = host.threads.find((t) => t.id === conversationId)
  const botId = thread?.botId || host.chats[conversationId]?.botId
  const bot = botId ? host.bots.find((b) => b.id === botId) : undefined
  return clampText(thread?.title || bot?.name || fallback || host.label, 48) || 'Kivio'
}

function runningThreadPhase(
  host: Host,
  conversationId: string,
  zh: boolean,
): { phase: ActivityPhase; status: string } {
  const chat = host.chats[conversationId]
  if (chat?.cliConnectingAgent) {
    return { phase: 'starting', status: zh ? '启动中' : 'Starting' }
  }
  if (chat?.retryStatus) {
    return { phase: 'running', status: zh ? '重试中' : 'Retrying' }
  }
  if (chat?.compacting) {
    return { phase: 'running', status: zh ? '压缩中' : 'Compacting' }
  }
  const streaming = chat?.messages.find((m) => m.streaming)
  if (streaming?.tools?.some(isToolActive)) {
    return { phase: 'running', status: zh ? '执行工具' : 'Tool' }
  }
  return { phase: 'running', status: zh ? '工作中' : 'Working' }
}

export function runningChatPhaseSignature(host: Host): string {
  let sig = ''
  for (const x of host.threads) {
    if (x.archived || x.status !== 'running') continue
    const chat = host.chats[x.id]
    if (!chat) continue
    const toolActive = chat.messages.some((m) => m.streaming && m.tools?.some(isToolActive))
    sig += `${x.id}:${chat.cliConnectingAgent ?? ''}:${chat.compacting ? 1 : 0}:${chat.retryStatus ? 1 : 0}:${toolActive ? 1 : 0};`
  }
  return sig
}

interface RankedItem {
  key: string
  target: Target
  row: ActivityRow
  startedMs?: number
}

/**
 * Builds a privacy-safe, T3 Code Mobile-style priority Live Activity & Widget
 * snapshot from active hosts. Contains only display titles/labels and short
 * semantic phases — never message bodies, secrets, or raw credentials.
 */
export function buildActivitySnapshot(
  rawHosts: Host[],
  zh: boolean,
  background: boolean,
  nowMs = Date.now(),
): ActivitySnapshot | null {
  const hosts = rawHosts.filter((h) => !['login', 'revoked', 'approval', 'mismatch'].includes(h.status))
  const byKey = new Map<string, RankedItem>()

  const push = (item: RankedItem) => {
    const existing = byKey.get(item.key)
    if (!existing || phasePriority(item.row.phase) < phasePriority(existing.row.phase)) {
      byKey.set(item.key, item)
    }
  }

  for (const h of hosts) {
    for (const p of h.pending) {
      const thread = h.threads.find((x) => x.id === p.conversationId)
      const isApproval = p.kind === 'approval' || p.kind === 'consent'
      const phase: ActivityPhase = isApproval ? 'waiting_for_approval' : 'waiting_for_input'
      push({
        key: `conv:${h.key}:${p.conversationId}`,
        target: {
          hostId: h.key,
          conversationId: p.conversationId,
          interactionId: p.interactionId,
          runId: p.runId,
        },
        row: {
          title: threadDisplayTitle(h, p.conversationId, p.title),
          context: threadContext(h, thread),
          phase,
          status: isApproval ? (zh ? '待审批' : 'Approval') : zh ? '待回答' : 'Input',
        },
        startedMs: p.createdAt,
      })
    }

    for (const task of h.tasks) {
      if (task.status !== 'running' && task.status !== 'queued') continue
      const queued = task.status === 'queued'
      push({
        key: `task:${h.key}:${task.id}`,
        target: {
          hostId: h.key,
          taskId: task.id,
          runId: task.runId,
          automation: task.kind === 'automation',
        },
        row: {
          title: clampText(task.name, 48) || (zh ? '自动化任务' : 'Task'),
          context: clampText(h.label, 26),
          phase: queued ? 'starting' : 'running',
          status: queued ? (zh ? '排队中' : 'Queued') : zh ? '执行任务' : 'Task',
        },
        startedMs: task.lastRunAt,
      })
    }

    for (const x of h.threads) {
      if (x.archived || x.status !== 'running') continue
      const { phase, status } = runningThreadPhase(h, x.id, zh)
      push({
        key: `conv:${h.key}:${x.id}`,
        target: { hostId: h.key, conversationId: x.id },
        row: {
          title: threadDisplayTitle(h, x.id),
          context: threadContext(h, x),
          phase,
          status,
        },
        startedMs: x.updatedAt,
      })
    }
  }

  const ordered = [...byKey.values()].sort(
    (a, b) =>
      phasePriority(a.row.phase) - phasePriority(b.row.phase) ||
      (b.startedMs ?? 0) - (a.startedMs ?? 0),
  )

  const target = ordered[0]?.target
  if (!target && hosts.some((h) => h.status === 'connecting' || (h.status === 'online' && !h.inboxReady))) {
    return null
  }

  const activeCount = ordered.length
  const attentionItems = ordered.filter(
    (item) => item.row.phase === 'waiting_for_approval' || item.row.phase === 'waiting_for_input',
  )
  const attentionCount = attentionItems.length
  const hero = ordered[0]

  const when = hosts.find((h) => h.key === target?.hostId) ?? hosts[0]
  const offline = Boolean(when && when.status !== 'online')
  const time = when?.lastSync
    ? new Date(when.lastSync).toLocaleString(undefined, {
        month: 'numeric',
        day: 'numeric',
        hour: '2-digit',
        minute: '2-digit',
      })
    : ''

  const stamp =
    (time && background ? (zh ? '同步于 ' : 'Synced ') : offline ? (zh ? '离线 · ' : 'Offline · ') : '') +
    time

  let summary: string
  if (activeCount === 0) {
    summary = zh ? '打开 Kivio' : 'Open Kivio'
  } else if (attentionCount === activeCount) {
    if (attentionCount === 1 && hero?.row.phase === 'waiting_for_approval') {
      summary = zh ? '1 项待审批' : '1 approval'
    } else if (attentionCount === 1) {
      summary = zh ? '1 项待回答' : '1 needs input'
    } else {
      summary = zh ? `${attentionCount} 项待处理` : `${attentionCount} need you`
    }
  } else {
    summary = zh ? `${activeCount} 个进行中` : `${activeCount} active`
  }

  const attention =
    attentionCount > 0 && attentionCount < activeCount
      ? zh
        ? `${attentionCount} 项待处理`
        : `${attentionCount} need you`
      : ''

  let compactLabel = ''
  if (hero?.row.phase === 'waiting_for_approval') {
    compactLabel = zh ? '审批' : 'Approval'
  } else if (hero?.row.phase === 'waiting_for_input') {
    compactLabel = zh ? '回答' : 'Input'
  } else if (hero?.row.phase === 'failed') {
    compactLabel = zh ? '失败' : 'Failed'
  } else if (activeCount > 0) {
    compactLabel = String(activeCount)
  }

  // Pick the earliest sensible start time (within the past 12h, never in the future)
  // so iOS Text(date, style: .timer) ticks cleanly in Dynamic Island & Lock Screen.
  const validStarts = ordered
    .filter((i) => i.row.phase === 'running' || i.row.phase === 'starting')
    .map((i) => i.startedMs)
    .filter((ms): ms is number => typeof ms === 'number' && ms > 0 && ms <= nowMs && nowMs - ms < 12 * 3600_000)
  const startedAt = validStarts.length ? Math.floor(Math.min(...validStarts) / 1000) : undefined

  const label = attention
    ? `${summary} · ${attention}`
    : activeCount > 0 && hero
      ? `${summary} · ${hero.row.title}`
      : summary

  return {
    target,
    label,
    stamp,
    active: activeCount > 0,
    payload: {
      summary,
      attention,
      compactLabel,
      staleLabel: zh ? '已过期' : 'Out of date',
      activeCount,
      startedAt,
      rows: ordered.slice(0, 5).map((item) => item.row),
    },
  }
}

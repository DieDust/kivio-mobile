import type { Bot, Host, Message, MessageSegment, Subagent } from '../core/types'
import type { ParsedBotTurn } from './botTurn'
import type { BotCallReceiptData, BotWorkReplyReceiptData, McpActionReceiptData, MessageTool } from './mcpReceipts'
import { formatSubagentStatus, normalizeSubagentStatus } from './subagentNotice'

const IN_FLIGHT_DELEGATION_STATUSES = new Set([
  'queued',
  'running',
  'steering',
  'waiting_for_children',
  'pending',
  'started',
])

export function isInFlightSubagentStatus(status: string | undefined): boolean {
  if (!status) return false
  return IN_FLIGHT_DELEGATION_STATUSES.has(status.trim().toLowerCase())
}

/**
 * Determines whether a delegated or in-turn subagent should animate as live.
 * Offline hosts and cold-restored snapshots (`cancellable === false` on delegated threads)
 * must NEVER spin `<ThinkingOrb>` or tick live elapsed timers.
 */
export function isDelegationLive(agent: Subagent, online: boolean, hasActiveRun = false): boolean {
  if (!online) return false
  if (agent.currentTaskId) {
    return Boolean(agent.cancellable || agent.waitingForInput)
  }
  if (agent.cancellable || agent.waitingForInput) return true
  return hasActiveRun && isInFlightSubagentStatus(agent.status)
}

export type DelegationSummary = {
  total: number
  running: number
  waiting: number
  completed: number
  failed: number
  cancelled: number
  offlineStale: number
}

export function summarizeDelegations(
  agents: readonly Subagent[],
  online: boolean,
  hasActiveRun = false,
): DelegationSummary {
  const out: DelegationSummary = {
    total: agents.length,
    running: 0,
    waiting: 0,
    completed: 0,
    failed: 0,
    cancelled: 0,
    offlineStale: 0,
  }
  for (const agent of agents) {
    const live = isDelegationLive(agent, online, hasActiveRun)
    if (live && agent.waitingForInput) {
      out.waiting += 1
      continue
    }
    if (live) {
      out.running += 1
      continue
    }
    const norm = normalizeSubagentStatus(agent.status)
    if (norm === 'running' || agent.waitingForInput || agent.cancellable) {
      if (!online) out.offlineStale += 1
      else out.completed += 1
    } else if (norm === 'failed') {
      out.failed += 1
    } else if (norm === 'cancelled' || norm === 'aborted') {
      out.cancelled += 1
    } else {
      out.completed += 1
    }
  }
  return out
}

export function formatDelegationSummaryCounts(summary: DelegationSummary, zh: boolean): string {
  const parts: string[] = []
  if (summary.waiting > 0) parts.push(zh ? `${summary.waiting} 等待回答` : `${summary.waiting} needs input`)
  if (summary.running > 0) parts.push(zh ? `${summary.running} 运行中` : `${summary.running} running`)
  if (summary.completed > 0) parts.push(zh ? `${summary.completed} 已完成` : `${summary.completed} done`)
  if (summary.failed > 0) parts.push(zh ? `${summary.failed} 失败` : `${summary.failed} failed`)
  if (summary.cancelled > 0) parts.push(zh ? `${summary.cancelled} 已取消` : `${summary.cancelled} cancelled`)
  if (summary.offlineStale > 0) parts.push(zh ? `${summary.offlineStale} 离线暂存` : `${summary.offlineStale} offline`)
  return parts.join(' · ')
}

/**
 * Suppresses duplicate `create_threads` / `kivio_thread_launch` conversation receipts
 * when the turn already renders `<Delegation>` cards for those child threads/tasks.
 */
export function dedupeTurnReceipts(
  receipts: readonly { toolId: string; receipt: McpActionReceiptData }[],
  delegations?: readonly Subagent[],
): readonly { toolId: string; receipt: McpActionReceiptData }[] {
  if (!receipts.length || !delegations?.length) return receipts
  const threadIds = new Set<string>()
  const taskIds = new Set<string>()
  for (const d of delegations) {
    if (d.threadId) threadIds.add(d.threadId)
    if (d.id) taskIds.add(d.id)
    if (d.currentTaskId) taskIds.add(d.currentTaskId)
  }
  if (!threadIds.size && !taskIds.size) return receipts

  let changed = false
  const out: { toolId: string; receipt: McpActionReceiptData }[] = []
  for (const entry of receipts) {
    if (entry.receipt.resource !== 'conversation') {
      out.push(entry)
      continue
    }
    const keptRows = entry.receipt.rows.filter((row) => {
      if (row.kind !== 'created') return true
      if (row.conversationId && threadIds.has(row.conversationId)) return false
      if (row.taskId && taskIds.has(row.taskId)) return false
      return true
    })
    if (keptRows.length === entry.receipt.rows.length) {
      out.push(entry)
    } else {
      changed = true
      if (keptRows.length > 0) {
        out.push({ toolId: entry.toolId, receipt: { resource: 'conversation', rows: keptRows } })
      }
    }
  }
  return changed ? out : receipts
}

/**
 * Suppresses duplicate `<InlineSubagentSegmentPill>` entries when `delegations`
 * already represent the same subagent or delegated child thread on the turn.
 */
export function dedupeInlineSubagentSegments(
  segments: readonly MessageSegment[] | undefined,
  delegations?: readonly Subagent[],
  tools?: readonly MessageTool[],
): readonly MessageSegment[] | undefined {
  if (!segments?.length) return undefined
  if (!delegations?.length) return segments

  const delegationIds = new Set<string>()
  const delegationNames = new Set<string>()
  for (const d of delegations) {
    if (d.id) delegationIds.add(d.id)
    if (d.currentTaskId) delegationIds.add(d.currentTaskId)
    if (d.threadId) delegationIds.add(d.threadId)
    const lowerName = d.name.trim().toLowerCase()
    if (lowerName) delegationNames.add(lowerName)
  }

  const delegationToolIds = new Set<string>()
  if (tools?.length) {
    for (const tool of tools) {
      const hay = `${tool.output ?? ''}\n${tool.arguments ?? ''}`
      for (const id of delegationIds) {
        if (hay.includes(id)) {
          delegationToolIds.add(tool.id)
          break
        }
      }
    }
  }

  const kept = segments.filter((seg) => {
    const sub = seg.subagent
    if (!sub) return false
    if (sub.agentId && delegationIds.has(sub.agentId)) return false
    if (sub.parentToolCallId && delegationToolIds.has(sub.parentToolCallId)) return false
    const lowerName = sub.name.trim().toLowerCase()
    if (lowerName && delegationNames.has(lowerName)) return false
    return true
  })
  return kept.length ? kept : undefined
}

export function buildDelegationTaskIndex(subagents?: readonly Subagent[]): ReadonlyMap<string, Subagent> {
  const map = new Map<string, Subagent>()
  if (!subagents?.length) return map
  for (const s of subagents) {
    if (s.id) map.set(s.id, s)
    if (s.currentTaskId) map.set(s.currentTaskId, s)
    if (s.threadId) map.set(s.threadId, s)
  }
  return map
}

export function formatNativeSubagentStatus(status: string | undefined, zh: boolean): string {
  const key = (status ?? '').trim().toLowerCase()
  switch (key) {
    case 'running':
      return zh ? '运行中' : 'Running'
    case 'idle':
      return zh ? '空闲' : 'Idle'
    case 'parked':
      return zh ? '已休眠' : 'Parked'
    case 'aborted':
      return zh ? '已中止' : 'Aborted'
    default:
      return formatSubagentStatus(normalizeSubagentStatus(status), zh)
  }
}

export function formatCollaborationPurpose(raw: string | undefined, zh: boolean): string | undefined {
  const clean = raw?.trim()
  if (!clean) return undefined
  const lower = clean.toLowerCase()
  if (lower === 'question') return zh ? '提问' : 'Question'
  if (lower === 'handoff') return zh ? '任务移交' : 'Handoff'
  if (lower === 'status') return zh ? '状态同步' : 'Status'
  return clean
}

export function isRawCollaborationPurpose(raw: string | undefined): boolean {
  const lower = raw?.trim().toLowerCase()
  return lower === 'question' || lower === 'handoff' || lower === 'status'
}

export function resolveHostByEnvironmentId(
  hosts: readonly Host[] | undefined,
  environmentId: string | undefined,
  fallbackHost?: Host,
): Host | undefined {
  if (!environmentId) return fallbackHost
  if (fallbackHost?.environmentId === environmentId) return fallbackHost
  if (!hosts?.length) return undefined
  return (
    hosts.find((x) => x.environmentId === environmentId && x.status === 'online') ??
    hosts.find((x) => x.environmentId === environmentId)
  )
}

export function isRemoteBotConversationId(id: string | undefined): boolean {
  return Boolean(id?.startsWith('remote_bot:'))
}

/**
 * Splits a cross-device sender/target label formatted as `"{peer_label} · {bot_name}"`
 * (emitted by desktop `bots/remote.rs`) into its peer host label and clean bot name.
 */
export function splitRemoteBotCompositeName(
  raw: string | undefined,
): { peerLabel: string; botName: string } | undefined {
  if (!raw) return undefined
  const sep = ' · '
  const idx = raw.indexOf(sep)
  if (idx <= 0) return undefined
  const peerLabel = raw.slice(0, idx).trim()
  const botName = raw.slice(idx + sep.length).trim()
  if (!peerLabel || !botName) return undefined
  return { peerLabel, botName }
}

function matchBot(
  bots: readonly Bot[] | undefined,
  ref: { id?: string; name?: string; homeConversationId?: string },
): Bot | undefined {
  if (!bots?.length) return undefined
  if (ref.id) {
    const cleanId = ref.id.replace(/^@+/, '').trim()
    const byId = bots.find((b) => b.id === cleanId)
    if (byId) return byId
  }
  if (ref.homeConversationId && !isRemoteBotConversationId(ref.homeConversationId)) {
    const byHome = bots.find((b) => b.homeConversationId === ref.homeConversationId)
    if (byHome) return byHome
  }
  if (ref.name) {
    const cleanName = ref.name.replace(/^@+/, '').trim().toLowerCase()
    if (cleanName) {
      return bots.find((b) => b.name.trim().toLowerCase() === cleanName || b.id.toLowerCase() === cleanName)
    }
  }
  return undefined
}

export function resolveBotAcrossHosts(
  hosts: readonly Host[] | undefined,
  currentHost: Host | undefined,
  ref?: {
    id?: string
    name?: string
    homeConversationId?: string
    environmentId?: string
    excludeCurrentHost?: boolean
  },
): { host: Host; bot: Bot; conversationId?: string } | undefined {
  if (!ref) return undefined
  const safeHomeCid = isRemoteBotConversationId(ref.homeConversationId) ? undefined : ref.homeConversationId
  const exactRef = { id: ref.id, name: ref.name, homeConversationId: safeHomeCid }

  if (ref.environmentId) {
    const envHost = resolveHostByEnvironmentId(hosts, ref.environmentId, currentHost)
    if (envHost && (!ref.excludeCurrentHost || envHost.key !== currentHost?.key)) {
      const hit = matchBot(envHost.bots, exactRef)
      if (hit) return { host: envHost, bot: hit, conversationId: hit.homeConversationId }
    }
  }

  if (currentHost && !ref.excludeCurrentHost) {
    const hit = matchBot(currentHost.bots, exactRef)
    if (hit) return { host: currentHost, bot: hit, conversationId: hit.homeConversationId }
  }

  const otherHosts = hosts?.length
    ? [
        ...hosts.filter((h) => h.key !== currentHost?.key && h.status === 'online'),
        ...hosts.filter((h) => h.key !== currentHost?.key && h.status !== 'online'),
      ]
    : []

  for (const h of otherHosts) {
    const hit = matchBot(h.bots, exactRef)
    if (hit) return { host: h, bot: hit, conversationId: hit.homeConversationId }
  }

  const composite = splitRemoteBotCompositeName(ref.name)
  if (composite) {
    const compositeRef = { name: composite.botName }
    const peerLower = composite.peerLabel.toLowerCase()
    const prioritized = [
      ...otherHosts.filter((h) => h.label.trim().toLowerCase() === peerLower),
      ...otherHosts.filter((h) => h.label.trim().toLowerCase() !== peerLower),
    ]
    for (const h of prioritized) {
      const hit = matchBot(h.bots, compositeRef)
      if (hit) return { host: h, bot: hit, conversationId: hit.homeConversationId }
    }
    if (currentHost && !ref.excludeCurrentHost) {
      const hit = matchBot(currentHost.bots, compositeRef)
      if (hit) return { host: currentHost, bot: hit, conversationId: hit.homeConversationId }
    }
  }

  return undefined
}

export type BotTurnPillModel = {
  isBotSender: boolean
  isRemoteBot: boolean
  matchedBot?: Bot
  senderBotHomeCid?: string
  senderBotHostKey?: string
  senderBotHostLabel?: string
  prefix?: string
  entity?: string
  suffix?: string
  tone: 'default' | 'danger' | 'warning'
  canJumpSource: boolean
  canOpenSenderBot: boolean
}

export function resolveBotTurnPillModel(
  turn: ParsedBotTurn,
  opts: {
    bots?: readonly Bot[]
    hosts?: readonly Host[]
    currentHost?: Host
    zh: boolean
    canOpenConversation: boolean
  },
): BotTurnPillModel {
  const { bots, hosts, currentHost, zh, canOpenConversation } = opts
  const t = (z: string, e: string) => (zh ? z : e)
  const isRemoteBot = Boolean(turn.isRemoteBot || isRemoteBotConversationId(turn.sourceConversationId))
  const shouldResolveBot =
    turn.kind === 'direct' ||
    turn.kind === 'collab_reply' ||
    (turn.kind === 'collab_req' && !turn.isAutomation) ||
    (turn.kind === 'cross_thread' && isRemoteBot)

  const matchedAcrossHosts = shouldResolveBot
    ? resolveBotAcrossHosts(hosts, currentHost, {
        id: turn.senderBotId,
        name: turn.senderName,
        homeConversationId: isRemoteBot ? undefined : turn.sourceConversationId,
        excludeCurrentHost: isRemoteBot,
      })
    : undefined
  const matchedBot =
    matchedAcrossHosts?.bot ??
    (shouldResolveBot && !isRemoteBot
      ? matchBot(bots, {
          id: turn.senderBotId,
          name: turn.senderName,
          homeConversationId: turn.sourceConversationId,
        })
      : undefined)

  const remoteSplit = isRemoteBot ? splitRemoteBotCompositeName(turn.senderName) : undefined
  const senderBotHomeCid = matchedAcrossHosts?.conversationId ?? matchedBot?.homeConversationId
  const senderBotHostKey = matchedAcrossHosts?.host.key
  const senderBotHostLabel =
    matchedAcrossHosts && currentHost && matchedAcrossHosts.host.key !== currentHost.key
      ? matchedAcrossHosts.host.label
      : !matchedAcrossHosts && remoteSplit?.peerLabel
        ? remoteSplit.peerLabel
        : undefined

  let isBotSender = false
  let prefix: string | undefined
  let entity: string | undefined
  let suffix: string | undefined
  let tone: 'default' | 'danger' | 'warning' = 'default'

  if (turn.kind === 'direct') {
    isBotSender = true
    prefix = t('收到来自', 'Message from')
    entity = matchedBot?.name || remoteSplit?.botName || turn.senderName || t('数字员工', 'Bot')
    suffix = t('的消息', '')
  } else if (turn.kind === 'collab_req') {
    isBotSender = !turn.isAutomation && (isRemoteBot || Boolean(matchedBot))
    if (isBotSender) {
      prefix = t('消息来自', 'Message from')
      entity = matchedBot?.name || remoteSplit?.botName || turn.senderName || t('数字员工', 'Bot')
      suffix = turn.purpose === 'handoff' ? `· ${t('任务移交', 'Handoff')}` : undefined
    } else {
      prefix = turn.isAutomation ? t('消息来自', 'Message from') : t('消息来自对话', 'Message from chat')
      entity = turn.senderName || t('工作会话', 'Work chat')
      suffix = turn.purpose === 'handoff' ? `· ${t('任务移交', 'Handoff')}` : `· ${t('提问', 'Question')}`
    }
  } else if (turn.kind === 'collab_reply') {
    isBotSender = true
    prefix = t('消息来自', 'Message from')
    entity = matchedBot?.name || remoteSplit?.botName || turn.senderName || t('数字员工', 'Bot')
    if (turn.replyStatus === 'failed') {
      suffix = `· ${t('失败', 'Failed')}`
      tone = 'danger'
    } else if (turn.replyStatus === 'needs_input') {
      suffix = `· ${t('需补充', 'Needs input')}`
      tone = 'warning'
    }
  } else if (turn.kind === 'external') {
    prefix = turn.platform || t('外部消息', 'External')
    entity = turn.senderName
    suffix = turn.channel ? `· ${turn.channel}` : undefined
  } else if (turn.kind === 'cross_thread') {
    if (isRemoteBot) {
      isBotSender = true
      prefix = t('消息来自', 'Message from')
      entity = matchedBot?.name || remoteSplit?.botName || turn.senderName || t('数字员工', 'Bot')
    } else {
      prefix = t('消息来自对话', 'Message from chat')
      entity = turn.senderName || turn.sourceConversationId
    }
  } else if (turn.kind === 'file_watch') {
    prefix = t('文件监听触发', 'File watch')
    entity = turn.taskName
  } else if (turn.kind === 'webhook') {
    prefix = t('Webhook 触发', 'Webhook')
    entity = turn.taskName
  } else {
    prefix = turn.taskName ? t('定时任务', 'Scheduled') : turn.title
    entity = turn.taskName
  }

  const canOpenSenderBot = Boolean(
    canOpenConversation &&
      senderBotHomeCid &&
      (turn.kind === 'direct' ||
        ((turn.kind === 'collab_req' || turn.kind === 'collab_reply' || turn.kind === 'cross_thread') &&
          (isBotSender || senderBotHomeCid !== turn.sourceConversationId || Boolean(senderBotHostLabel)))),
  )
  const sameLocalHomeAsSource = Boolean(
    canOpenSenderBot && !senderBotHostLabel && senderBotHomeCid && senderBotHomeCid === turn.sourceConversationId,
  )
  const canJumpSource = Boolean(
    canOpenConversation &&
      turn.sourceConversationId &&
      !turn.isAutomation &&
      !isRemoteBot &&
      !turn.sourceConversationId.startsWith('auto_') &&
      !isRemoteBotConversationId(turn.sourceConversationId) &&
      !sameLocalHomeAsSource &&
      (turn.kind === 'collab_req' || turn.kind === 'collab_reply' || turn.kind === 'cross_thread'),
  )

  return {
    isBotSender,
    isRemoteBot,
    matchedBot,
    senderBotHomeCid,
    senderBotHostKey,
    senderBotHostLabel,
    prefix,
    entity,
    suffix: suffix || undefined,
    tone,
    canJumpSource,
    canOpenSenderBot,
  }
}

export type BotWorkReplyPillModel = {
  isAuto: boolean
  isRemoteBot: boolean
  isBotTarget: boolean
  targetBot?: Bot
  targetCid?: string
  targetHostKey?: string
  targetHostLabel?: string
  prefix: string
  entity: string
  suffix?: string
  tone: 'default' | 'danger' | 'warning'
  canOpenLocalChat: boolean
}

export function resolveBotWorkReplyPillModel(
  receipt: BotWorkReplyReceiptData,
  opts: {
    bots?: readonly Bot[]
    hosts?: readonly Host[]
    currentHost?: Host
    zh: boolean
    canOpenConversation: boolean
  },
): BotWorkReplyPillModel {
  const { bots, hosts, currentHost, zh, canOpenConversation } = opts
  const isAuto = Boolean(receipt.targetConversationId?.startsWith('auto_'))
  const isRemoteBot = isRemoteBotConversationId(receipt.targetConversationId)
  const candidateName = receipt.targetBotName || receipt.targetConversationTitle
  const across = !isAuto
    ? resolveBotAcrossHosts(hosts, currentHost, {
        id: receipt.targetBotId,
        name: candidateName,
        homeConversationId: isRemoteBot ? undefined : receipt.targetConversationId,
        environmentId: receipt.targetEnvironmentId,
        excludeCurrentHost: isRemoteBot,
      })
    : undefined
  const targetBot = !isAuto
    ? (across?.bot ??
        (!isRemoteBot
          ? matchBot(bots, {
              id: receipt.targetBotId,
              name: candidateName,
              homeConversationId: receipt.targetConversationId,
            })
          : undefined))
    : undefined

  const isBotTarget = !isAuto && (isRemoteBot || Boolean(targetBot))
  const failed = receipt.replyKind === 'failed'
  const needsInput = receipt.replyKind === 'needs_input'
  const suffix = failed
    ? `· ${zh ? '失败' : 'Failed'}`
    : needsInput
      ? `· ${zh ? '需补充' : 'Needs input'}`
      : undefined
  const tone: 'default' | 'danger' | 'warning' = failed ? 'danger' : needsInput ? 'warning' : 'default'

  const remoteSplit = isRemoteBot ? splitRemoteBotCompositeName(candidateName) : undefined
  const safeLocalCid =
    receipt.targetConversationId && !isAuto && !isRemoteBot ? receipt.targetConversationId : undefined
  const targetCid = isBotTarget
    ? across?.conversationId || targetBot?.homeConversationId || safeLocalCid
    : safeLocalCid
  const targetHostKey = across?.host.key
  const targetHostLabel =
    across && currentHost && across.host.key !== currentHost.key
      ? across.host.label
      : !across && remoteSplit?.peerLabel
        ? remoteSplit.peerLabel
        : undefined

  const prefix = isAuto
    ? zh
      ? '已记录自动化回执'
      : 'Automation reply recorded'
    : isBotTarget
      ? failed
        ? zh
          ? '未能回复'
          : 'Failed to reply to'
        : zh
          ? '已回复'
          : 'Replied to'
      : failed
        ? zh
          ? '未能回复对话'
          : 'Failed to reply to chat'
        : zh
          ? '已回复对话'
          : 'Replied to chat'

  const entity = isBotTarget
    ? targetBot?.name || remoteSplit?.botName || candidateName || (zh ? '数字员工' : 'Bot')
    : receipt.targetConversationTitle || (zh ? '工作会话' : 'Work chat')

  const canOpenLocalChat = Boolean(!isAuto && !isBotTarget && safeLocalCid && canOpenConversation)

  return {
    isAuto,
    isRemoteBot,
    isBotTarget,
    targetBot,
    targetCid,
    targetHostKey,
    targetHostLabel,
    prefix,
    entity,
    suffix,
    tone,
    canOpenLocalChat,
  }
}

export type BotCallPillModel = {
  isWorkReply: boolean
  isBotTarget: boolean
  peer?: Bot
  prefix: string
  entity?: string
}

export function resolveBotCallPillModel(
  receipt: BotCallReceiptData,
  opts: {
    bots?: readonly Bot[]
    hosts?: readonly Host[]
    currentHost?: Host
    isStreaming: boolean
    zh: boolean
    fallbackTarget?: { conversationId?: string; title?: string }
  },
): BotCallPillModel {
  const { bots, hosts, currentHost, isStreaming, zh, fallbackTarget } = opts
  const isWorkReply = receipt.action === 'reply' && Boolean(receipt.requestId)
  const isReply = receipt.action === 'reply'
  const isCreate = receipt.action === 'create'
  const targetCid = receipt.targetConversationId ?? (isWorkReply ? fallbackTarget?.conversationId : undefined)
  const targetTitle = receipt.targetConversationTitle ?? (isWorkReply ? fallbackTarget?.title : undefined)
  const isRemoteBot = isRemoteBotConversationId(targetCid)
  const candidateName = receipt.peerName ?? targetTitle ?? receipt.peerRef
  const across = !isCreate
    ? resolveBotAcrossHosts(hosts, currentHost, {
        id: receipt.peerRef,
        name: candidateName,
        homeConversationId: isRemoteBot ? undefined : targetCid,
        environmentId: receipt.targetEnvironmentId,
        excludeCurrentHost: isRemoteBot,
      })
    : undefined
  const peer = !isCreate
    ? (across?.bot ??
        (!isRemoteBot
          ? matchBot(bots, {
              id: receipt.peerRef,
              name: candidateName,
              homeConversationId: targetCid,
            })
          : undefined))
    : undefined
  const isBotTarget = !isWorkReply || isRemoteBot || Boolean(peer)
  const remoteSplit = isRemoteBot ? splitRemoteBotCompositeName(candidateName) : undefined
  const entity = peer?.name || remoteSplit?.botName || candidateName?.replace(/^@+/, '')
  const isRunning = isStreaming && receipt.phase === 'running'

  const prefix = isRunning
    ? isCreate
      ? zh
        ? '正在创建数字员工'
        : 'Creating bot'
      : isReply
        ? isBotTarget
          ? zh
            ? '正在回复'
            : 'Replying to'
          : zh
            ? '正在回复对话'
            : 'Replying to chat'
        : zh
          ? '正在发消息给'
          : 'Sending message to'
    : isCreate
      ? zh
        ? '未能创建数字员工'
        : 'Failed to create bot'
      : isReply
        ? isBotTarget
          ? zh
            ? '未能回复'
            : 'Failed to reply to'
          : zh
            ? '未能回复对话'
            : 'Failed to reply to chat'
        : zh
          ? '发消息失败'
          : 'Failed to send to'

  return {
    isWorkReply,
    isBotTarget,
    peer,
    prefix,
    entity,
  }
}

export function hasNativeSubagentMessages(messages?: readonly Message[]): boolean {
  if (!messages?.length) return false
  for (const m of messages) {
    if (m.ircMessage) return true
    if (m.segments?.some((seg) => seg.kind === 'subagent' && Boolean(seg.subagent))) return true
  }
  return false
}

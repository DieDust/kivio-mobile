import { devices, resourceKey } from '../core/devices'
import type { Host, Thread, Bot, Notice, Pending, TaskRun } from '../core/types'
import { cleanPreviewText } from './previewText'

// One vocabulary for the status label, its colour, and task search. Unknown
// values from a newer host must not be mistaken for a successful run.
type Tone = 'muted' | 'accent' | 'warning' | 'danger' | 'success'
const runStates: Record<string, [string, string, Tone]> = {
  running: ['运行中', 'Running', 'accent'],
  working: ['工作中', 'Working', 'accent'],
  in_progress: ['进行中', 'In progress', 'accent'],
  planned: ['已计划', 'Planned', 'muted'],
  pending: ['待处理', 'Pending', 'muted'],
  queued: ['排队中', 'Queued', 'muted'],
  preparing: ['准备中', 'Preparing', 'accent'],
  steering: ['调整中', 'Steering', 'accent'],
  waiting: ['等待中', 'Waiting', 'muted'],
  waiting_for_children: ['等待子任务', 'Waiting for subtasks', 'muted'],
  waiting_for_input: ['等待输入', 'Awaiting input', 'warning'],
  needs_you: ['待答复', 'Needs you', 'warning'],
  paused: ['已暂停', 'Paused', 'muted'],
  idle: ['空闲', 'Idle', 'muted'],
  done: ['已完成', 'Done', 'success'],
  completed: ['已完成', 'Completed', 'success'],
  success: ['成功', 'Success', 'success'],
  succeeded: ['成功', 'Succeeded', 'success'],
  delivered: ['已送达', 'Delivered', 'success'],
  failed: ['失败', 'Failed', 'danger'],
  error: ['出错', 'Error', 'danger'],
  rejected: ['已拒绝', 'Rejected', 'danger'],
  timed_out: ['已超时', 'Timed out', 'danger'],
  timeout: ['已超时', 'Timed out', 'danger'],
  skipped: ['已跳过', 'Skipped', 'muted'],
  interrupted: ['已中断', 'Interrupted', 'muted'],
  canceled: ['已取消', 'Canceled', 'muted'],
  cancelled: ['已取消', 'Cancelled', 'muted'],
  unknown: ['未知', 'Unknown', 'muted'],
}
function runState(value: string) {
  const key = value.trim().toLowerCase().replace(/[ -]/g, '_')
  return Object.hasOwn(runStates, key) ? runStates[key] : undefined
}
export function formatRunStatus(value: string, zh: boolean) {
  return runState(value)?.[zh ? 0 : 1] ?? value
}
export function runTone(value: string): Tone {
  return runState(value)?.[2] ?? 'muted'
}

const triggers: Record<string, [string, string]> = {
  manual: ['手动触发', 'Manual'],
  scheduled: ['定时触发', 'Scheduled'],
  schedule: ['定时触发', 'Scheduled'],
  timer: ['定时触发', 'Timer'],
  interval: ['按间隔', 'Interval'],
  once: ['单次', 'Once'],
  daily: ['每天', 'Daily'],
  weekly: ['每周', 'Weekly'],
  monthly: ['每月', 'Monthly'],
  yearly: ['每年', 'Yearly'],
  filewatch: ['文件变更', 'File changes'],
  file_watch: ['文件变更', 'File changes'],
  webhook: ['Webhook', 'Webhook'],
  cron: ['Cron', 'Cron'],
  retry: ['重试', 'Retry'],
}
function formatIntervalMinutes(minutes: number, zh: boolean): string {
  if (minutes > 0 && minutes % 1440 === 0) {
    const days = minutes / 1440
    return zh ? `每 ${days} 天` : days === 1 ? 'Every 1 day' : `Every ${days} days`
  }
  if (minutes > 0 && minutes % 60 === 0) {
    const hours = minutes / 60
    return zh ? `每 ${hours} 小时` : `Every ${hours} hr`
  }
  return zh ? `每 ${minutes} 分钟` : `Every ${minutes} min`
}

export function formatTrigger(value: string, zh: boolean) {
  const key = value
    .trim()
    .toLowerCase()
    .replace(/^trigger\./, '')
  if (Object.hasOwn(triggers, key)) return triggers[key][zh ? 0 : 1]
  const interval = /^每 (\d+) 分钟$/.exec(value) ?? /^every (\d+) min(?:utes?)?$/i.exec(value)
  if (interval) return formatIntervalMinutes(Number(interval[1]), zh)
  // Schedules are decoded as a Chinese prefix followed by days and time.
  // Avoid translating parts of a user-defined automation description.
  if (zh) return value
  for (const [name, label] of Object.values(triggers)) {
    if (value === name || (value.startsWith(name + ' ') && /^[\d,: ]+$/.test(value.slice(name.length))))
      return label + value.slice(name.length)
  }
  return value
}

// A failed automation may report a cause only on a node. Never turn a
// successful precheck's stderr or an intermediate step's output into a result.
export function runOutcome(run: TaskRun) {
  const steps = run.steps || []
  const failed = steps.filter((step) => runTone(step.status) === 'danger')
  return {
    error: run.error?.trim() ? run.error : failed.find((step) => step.error?.trim())?.error,
    output: run.output?.trim() ? run.output : undefined,
    failures: failed.length,
  }
}

// Never lay out an entire multi-page report in every history row. The detail
// view keeps the original text and line breaks for reading and copying.
export function runExcerpt(run: TaskRun, large: boolean) {
  const { error, output } = runOutcome(run)
  const raw = error || output
  const text = raw ? cleanPreviewText(raw) : ''
  if (!text) return
  const max = large ? 32 : 100
  return text.length > max ? text.slice(0, max).replace(/[\uD800-\uDBFF]$/, '') + '…' : text
}

export type Entry = {
  key: string
  host: Host
  thread?: Thread
  bot?: Bot
  notice?: Notice
  request?: Pending
  time: number
  device?: boolean
  items?: number
  unread?: boolean
}
export type Feed = ReturnType<typeof feed>
export type ResultGroup = { latest: Entry; earlier: Entry[]; unread: number }

export function resultHeading(notice: Notice, thread: string | undefined) {
  const subject = notice.title?.trim()
  const name = thread?.trim()
  const completed = notice.kind === 'completed'
  const title = (completed && /^(已完成|completed)$/i.test(subject || '') && name) || subject || name
  const hasStatus = completed && /(?:已完成|\bcompleted)\s*[。.!！]?$/i.test(title || '')
  return { title, hasStatus }
}

// Group the Home preview only. An intervening question or approval also
// breaks the sequence, even though it has its own place outside Results.
// While scrolling, held entries can be in a different order from the inbox.
export function recentResults({ results, inbox }: Pick<Feed, 'results' | 'inbox'>, limit = 5) {
  const groups: ResultGroup[] = []
  if (!results.length) return groups
  const positions = new Map(inbox.map((entry, i) => [entry.key, i]))
  let previous: Entry | undefined
  for (const entry of results) {
    const position = positions.get(entry.key)
    if (
      previous &&
      position !== undefined &&
      inbox[position - 1]?.key === previous.key &&
      entry.notice?.kind === 'completed' &&
      previous.notice?.kind === 'completed' &&
      entry.host.key === previous.host.key &&
      entry.notice.conversationId === previous.notice.conversationId
    ) {
      const group = groups[groups.length - 1]
      group.earlier.push(entry)
      if (!entry.notice.read) group.unread++
    } else {
      if (groups.length >= limit) break
      groups.push({ latest: entry, earlier: [], unread: entry.notice?.read ? 0 : 1 })
    }
    previous = entry
  }
  return groups
}

// A request's headline and thread often repeat one another. Keep one useful
// source, preserving the differentiating computer name on narrow panes.
export function decisionSource(
  headline: string,
  title: string,
  owner: string | undefined,
  device: string | undefined,
  compact: boolean,
) {
  const clean = (s?: string) => s?.trim().replace(/\s+/g, ' ') || ''
  const question = clean(headline)
  const names = [clean(title), clean(owner)].filter((s) => s && s !== question)
  const host = clean(device)
  if (compact && host) return host
  const source = compact && names.length > 1 && names[0].length > names[1].length ? names[1] : names[0]
  return [source !== host && source, host].filter(Boolean).join(' · ')
}

const previewSections = ['pending', 'running', 'results', 'bots'] as const
export type PreviewOrder = Record<(typeof previewSections)[number], string[]>
export type SectionName = 'pending' | 'inbox' | 'running' | 'results'
export const needsAuth = (h: Host) => ['login', 'approval', 'revoked', 'mismatch'].includes(h.status)

export function isBotWorking(
  bot: Pick<Bot, 'paused' | 'runningCount'>,
  runningThread?: Pick<Thread, 'status'>,
): boolean {
  return !bot.paused && ((bot.runningCount ?? 0) > 0 || runningThread?.status === 'running')
}

export type TabAttentionCounts = { chats: number; bots: number }

const tabAttentionCounts = new WeakMap<Host[], TabAttentionCounts>()

export function countTabAttention(hosts: Host[]): TabAttentionCounts {
  const cached = tabAttentionCounts.get(hosts)
  if (cached) return cached
  let chats = 0
  let bots = 0
  for (const h of hosts) {
    if (needsAuth(h)) {
      chats++
      continue
    }
    const botThreads = new Set<string>()
    for (const b of h.bots) {
      if (b.homeConversationId) botThreads.add(b.homeConversationId)
      bots += b.needsYouCount || 0
    }
    for (const thread of h.threads) {
      if (thread.botId) botThreads.add(thread.id)
    }
    if (h.pending.length) {
      const seen = new Set<string>()
      for (const p of h.pending) {
        if (seen.has(p.interactionId)) continue
        seen.add(p.interactionId)
        if (botThreads.has(p.conversationId)) bots++
        else chats++
      }
    }
  }
  const value = { chats, bots }
  tabAttentionCounts.set(hosts, value)
  return value
}

const pendingCounts = new WeakMap<Host[], number>()

export function countPending(hosts: Host[]) {
  const cached = pendingCounts.get(hosts)
  if (cached !== undefined) return cached
  const { chats, bots } = countTabAttention(hosts)
  const count = chats + bots
  pendingCounts.set(hosts, count)
  return count
}

export type HomeChatItem = {
  key: string
  host: Host
  conversationId: string
  thread?: Thread
  request?: Pending
  latestNotice?: Notice
  time: number
  running: boolean
  failed: boolean
  unread: boolean
  pinned: boolean
}

export type HomeChatFeed = {
  deviceAlerts: Host[]
  needsReply: HomeChatItem[]
  pinned: HomeChatItem[]
  recent: HomeChatItem[]
}

export function homeChats(hosts: Host[]): HomeChatFeed {
  const deviceAlerts: Host[] = []
  const needsReply: HomeChatItem[] = []
  const pinned: HomeChatItem[] = []
  const recent: HomeChatItem[] = []

  for (const host of hosts) {
    if (needsAuth(host)) {
      deviceAlerts.push(host)
      continue
    }
    const botThreads = new Set<string>()
    for (const b of host.bots) {
      if (b.homeConversationId) botThreads.add(b.homeConversationId)
    }
    for (const thread of host.threads) {
      if (thread.botId) botThreads.add(thread.id)
    }

    const pendingByConversation = new Map<string, Pending>()
    const seenInteractions = new Set<string>()
    for (const request of host.pending) {
      if (seenInteractions.has(request.interactionId)) continue
      seenInteractions.add(request.interactionId)
      if (botThreads.has(request.conversationId)) continue
      const existing = pendingByConversation.get(request.conversationId)
      if (!existing || request.createdAt > existing.createdAt) {
        pendingByConversation.set(request.conversationId, request)
      }
    }

    const latestNoticeByConversation = new Map<string, Notice>()
    for (const notice of host.notices) {
      if (botThreads.has(notice.conversationId)) continue
      const existing = latestNoticeByConversation.get(notice.conversationId)
      if (!existing || notice.createdAt > existing.createdAt) {
        latestNoticeByConversation.set(notice.conversationId, notice)
      }
    }

    const seenThreads = new Set<string>()
    for (const thread of host.threads) {
      if (thread.botId || botThreads.has(thread.id) || thread.archived) continue
      if (seenThreads.has(thread.id)) continue
      seenThreads.add(thread.id)

      const request = pendingByConversation.get(thread.id)
      const latestNotice = latestNoticeByConversation.get(thread.id)
      const running = !request && thread.status === 'running'
      const failed =
        !request &&
        !running &&
        latestNotice?.kind === 'failed' &&
        (!thread.updatedAt || latestNotice.createdAt >= thread.updatedAt - 120_000)
      const unread = Boolean(thread.unread || (latestNotice && !latestNotice.read && !request))
      const time = Math.max(thread.updatedAt || 0, request?.createdAt || 0, latestNotice?.createdAt || 0)
      const item: HomeChatItem = {
        key: resourceKey(host, 'thread', thread.id),
        host,
        conversationId: thread.id,
        thread,
        request,
        latestNotice,
        time,
        running,
        failed,
        unread,
        pinned: Boolean(thread.pinned),
      }
      if (request) needsReply.push(item)
      else if (thread.pinned) pinned.push(item)
      else recent.push(item)
    }

    for (const [conversationId, request] of pendingByConversation) {
      if (seenThreads.has(conversationId)) continue
      seenThreads.add(conversationId)
      const latestNotice = latestNoticeByConversation.get(conversationId)
      needsReply.push({
        key: resourceKey(host, 'thread', conversationId),
        host,
        conversationId,
        request,
        latestNotice,
        time: Math.max(request.createdAt || 0, latestNotice?.createdAt || 0),
        running: false,
        failed: false,
        unread: true,
        pinned: false,
      })
    }
  }

  const latest = (a: HomeChatItem, b: HomeChatItem) => b.time - a.time
  return {
    deviceAlerts,
    needsReply: needsReply.sort(latest),
    pinned: pinned.sort(latest),
    recent: recent.sort(latest),
  }
}

const homeChatProjections = new WeakMap<Host[], HomeChatFeed>()
export function directoryHomeChats(hosts: Host[]) {
  let value = homeChatProjections.get(hosts)
  if (!value) {
    value = homeChats(hosts)
    homeChatProjections.set(hosts, value)
  }
  return value
}

export type HomeChatOrder = {
  needsReply: string[]
  pinned: string[]
  recent: string[]
}

export function homeChatOrder(data: HomeChatFeed): HomeChatOrder {
  return {
    needsReply: data.needsReply.map((e) => e.key),
    pinned: data.pinned.map((e) => e.key),
    recent: data.recent.map((e) => e.key),
  }
}

export function arrangeHomeChats(live: HomeChatFeed, held?: HomeChatOrder) {
  if (!held) return { data: live, changed: false }
  const next: HomeChatFeed = { ...live }
  let changed = false
  for (const section of ['needsReply', 'pinned', 'recent'] as const) {
    const entries = live[section]
    const order = held[section]
    if (entries.length === order.length && entries.every((e, i) => e.key === order[i])) continue
    changed = true
    const byKey = new Map(entries.map((e) => [e.key, e]))
    next[section] = order.map((k) => byKey.get(k)).filter((e): e is HomeChatItem => !!e)
  }
  return { data: next, changed }
}

export function feed(hosts: Host[]) {
  const pending: Entry[] = [],
    running: Entry[] = [],
    inbox: Entry[] = [],
    results: Entry[] = [],
    bots: Entry[] = []
  for (const host of hosts) {
    if (needsAuth(host)) {
      pending.push({ key: host.key, host, device: true, time: host.lastSync || 0 })
      continue
    }
    const index = new Map<string, Thread>()
    const unread = new Set<string>()
    for (const thread of host.threads) {
      index.set(thread.id, thread)
      if (thread.unread && thread.botId) unread.add(thread.botId)
    }
    const requests = new Set<string>(),
      waiting = new Set<string>(),
      counts = new Map<string, number>()
    for (const request of host.pending) {
      if (requests.has(request.interactionId)) continue
      requests.add(request.interactionId)
      waiting.add(request.conversationId)
      const thread = index.get(request.conversationId)
      if (thread?.botId) counts.set(thread.botId, (counts.get(thread.botId) || 0) + 1)
      pending.push({
        key: resourceKey(host, 'interaction', request.interactionId),
        host,
        thread,
        request,
        time: request.createdAt,
      })
    }
    for (const bot of host.bots) {
      const key = resourceKey(host, 'bot', bot.id)
      const items = bot.needsYouCount || 0
      if (items) pending.push({ key: 'bot' + key, host, bot, items, time: bot.updatedAt })
      bots.push({
        key,
        host,
        bot,
        time: bot.updatedAt,
        unread: unread.has(bot.id),
        items: items + (counts.get(bot.id) || 0),
      })
    }
    for (const thread of host.threads) {
      if (thread.status !== 'running' || waiting.has(thread.id)) continue
      running.push({ key: resourceKey(host, 'thread', thread.id), host, thread, time: thread.updatedAt })
    }
    for (const notice of host.notices) {
      const entry = {
        key: resourceKey(host, 'notice', notice.id),
        host,
        thread: index.get(notice.conversationId),
        notice,
        time: notice.createdAt,
      }
      inbox.push(entry)
      if (['completed', 'failed', 'interrupted'].includes(notice.kind)) results.push(entry)
    }
  }
  const latest = (a: Entry, b: Entry) => b.time - a.time
  return {
    pending: pending.sort((a, b) => a.time - b.time),
    running: running.sort(latest),
    inbox: inbox.sort(latest),
    results: results.sort(latest),
    bots: bots.sort(latest),
  }
}

// Home, the inbox and Bots subscribe to the same immutable directory snapshot.
// Never sort a shared section in place.
const projections = new WeakMap<Host[], Feed>()
export function directoryFeed(hosts: Host[]) {
  let value = projections.get(hosts)
  if (!value) {
    value = feed(hosts)
    projections.set(hosts, value)
  }
  return value
}

// Store only ordering keys while the user scrolls. Re-resolving keys against
// the live feed removes handled requests and revoked data immediately.
export function previewOrder(data: Feed): PreviewOrder {
  const order = {} as PreviewOrder
  for (const section of previewSections) order[section] = data[section].map((e) => e.key)
  return order
}
export function arrangePreview(live: Feed, held?: PreviewOrder) {
  if (!held) return { data: live, changed: false }
  const data = { ...live }
  let changed = false
  for (const section of previewSections) {
    const entries = live[section]
    const order = held[section]
    if (entries.length === order.length && entries.every((e, i) => e.key === order[i])) continue
    changed = true
    const latest = new Map(entries.map((e) => [e.key, e]))
    data[section] = order.map((id) => latest.get(id)).filter((e): e is Entry => !!e)
  }
  return { data, changed }
}

// A draft edit publishes a new host. Keep the timeline and its native list
// mounted without invalidating them on every key. All other fields, including
// permission changes and disappearing optional properties, stay live.
export function makeTimelineSnapshot() {
  let lastInput: Host | undefined
  let last: Host | undefined
  return (host: Host | undefined) => {
    if (!host) {
      lastInput = undefined
      return (last = undefined)
    }
    if (last && host === lastInput) return last
    lastInput = host
    const keys = Object.keys(host) as (keyof Host)[]
    const previous = last
    if (
      previous &&
      keys.length === Object.keys(previous).length &&
      keys.every((k) => k === 'drafts' || (Object.hasOwn(previous, k) && previous[k] === host[k]))
    )
      return previous
    return (last = { ...host, drafts: {} })
  }
}

// A token, keystroke or attachment acknowledgement does not affect a directory.
// Keep the subscription stable until an actual list field changes.
export function makeDirectorySnapshot() {
  let lastInput: import('../core/types').State | undefined
  let last: import('../core/types').State | undefined
  const fields: (keyof Host)[] = [
    'key',
    'environmentId',
    'label',
    'machine',
    'os',
    'kind',
    'base',
    'lanAddress',
    'relayStatus',
    'offlineReason',
    'endpointFailure',
    'connectionError',
    'status',
    'full',
    'writable',
    'canStop',
    'serverVersion',
    'hostKeyId',
    'directoryReady',
    'capabilities',
    'lastSync',
    'error',
    'projects',
    'sets',
    'bots',
    'threads',
    'tasks',
    'notices',
    'unread',
    'notificationsEnabled',
    'pending',
    'hasOlder',
    'inboxReady',
    'taskListChecked',
    'lastInboxSync',
  ]
  return (next: import('../core/types').State): import('../core/types').State => {
    if (last && next === lastInput) return last
    lastInput = next
    const hosts = devices(next.hosts)
    const routes = next.routes ?? next.hosts
    const previousRoutes = last?.routes
    const same = (h: Host, other: Host) => fields.every((k) => h[k] === other[k])
    const trim = (host: Host): Host => ({ ...host, drafts: {}, chats: {}, deliveries: [], uploads: {} })
    if (
      last &&
      previousRoutes &&
      routes.length === previousRoutes.length &&
      routes.every((h, i) => same(h, previousRoutes[i])) &&
      next.account === last.account &&
      next.linkDirectory === last.linkDirectory &&
      next.ready === last.ready &&
      next.error === last.error &&
      hosts.length === last.hosts.length &&
      hosts.every((h, i) => same(h, last!.hosts[i]))
    )
      return last
    return (last = {
      ...next,
      hosts: hosts.map(trim),
      routes: routes.map(trim),
    })
  }
}

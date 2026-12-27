import type { ToolEvent, Turn } from '../../modules/kivio-agent'
import labels from '../../modules/kivio-agent/android/src/main/resources/phone-tools.json'
import type { Translate } from './kit'
import { sourceHost, type ActivityRow } from './phoneVisual'
import { engineLabel } from './webSearch'

const groups = {
  plan: ['任务分析', 'Task analysis'],
  personal: ['个人数据检索', 'Personal search'],
  apps: ['搜索应用', 'App search'],
  search: ['公开检索', 'Public search'],
  contact: ['查找联系人', 'Contact search'],
  observe: ['观察屏幕', 'Screen checks'],
  action: ['应用操作', 'App actions'],
  retry: ['调整与重试', 'Retries'],
  verify: ['核对结果', 'Verification'],
} as const

type Phase = keyof typeof groups
const phaseByKind: Record<string, Phase> = {
  plan: 'plan', prepare_action: 'plan', prepare_phone_task: 'plan',
  personal_search: 'personal', app_search: 'apps', search: 'search',
  find_contact: 'contact', contact_pinyin: 'contact', contact_initials: 'contact',
  nodes: 'observe', vision: 'observe', screen_text: 'observe', screen_ocr: 'observe', screen_image: 'observe',
  screen_system: 'observe', screen_read: 'observe', screen_vision: 'observe', ocr: 'observe',
  contact_image: 'observe', chat_image: 'observe', inspect: 'observe',
  tap: 'action', type: 'action', scroll: 'action', compose_text: 'action', submit_text: 'action',
  retry: 'retry', screen_fallback: 'retry',
  verify: 'verify', calculate: 'verify', message_verified: 'verify', review: 'verify',
}

const reasons = {
  stale_content: ['页面已变化', 'Screen changed'],
  no_match: ['没有匹配项', 'No match'],
  no_results: ['没有找到结果', 'No results'],
  no_change: ['页面没有变化', 'Screen did not change'],
  unverified: ['尚未核实结果', 'Result not verified'],
  network: ['网络请求失败', 'Network request failed'],
  timeout: ['请求超时', 'Request timed out'],
  permission: ['需要授权', 'Permission required'],
  protected: ['页面受保护', 'Protected screen'],
  ambiguous: ['有多个可能的结果', 'Multiple possible matches'],
  unsupported: ['暂不支持这项操作', 'Action unavailable'],
} as const

const discoveryIssues = {
  BLOCKED: ['访问受限', 'Access restricted'],
  CHALLENGE: ['需要人工验证', 'Human verification required'],
  LOGIN_REQUIRED: ['需要登录', 'Sign-in required'],
  SEARCH_INCOMPLETE: ['未返回结果（HTTP 202）', 'No results returned (HTTP 202)'],
  BACKUP_UNAVAILABLE: ['备用检索不可用', 'Backup unavailable'],
  SEARCH_AUTH: ['未通过搜索鉴权', 'Search authorization failed'],
  SEARCH_LIMIT: ['额度不足或请求过快', 'Quota or rate limit reached'],
  SEARCH_ENDPOINT: ['接口不支持搜索', 'Search API unsupported'],
  SEARCH_PROTOCOL: ['未返回搜索来源', 'No sources returned'],
  SEARCH_DNS_FAILED: ['搜索域名解析失败', 'Search DNS lookup failed'],
  DOCUMENT_RESTRICTED: ['原文访问受限', 'Original page restricted'],
  DOCUMENT_DNS_BLOCKED: ['原文地址指向非公网', 'Original resolved to a non-public address'],
  DOCUMENT_DNS_FAILED: ['原文域名解析失败', 'Original page DNS lookup failed'],
  DOCUMENT_TIMEOUT: ['读取原文超时', 'Original page timed out'],
  DOCUMENT_UNAVAILABLE: ['原文暂不可读', 'Original unavailable'],
  DOCUMENT_EMPTY: ['页面没有可读正文', 'No readable page text'],
  DOCUMENT_UNVERIFIED: ['原文未能证实答案', 'Original could not confirm the answer'],
  UNRECOGNIZED_PAGE: ['无法解析搜索页', 'Unrecognized search page'],
  TOO_LARGE: ['响应过大', 'Response too large'],
  TIMEOUT: ['请求超时', 'Request timed out'],
  UNAVAILABLE: ['请求未成功', 'Request failed'],
  NO_RESPONSE: ['未收到结果', 'No response'],
} as const

function discovery(event: ToolEvent, t: Translate) {
  if (event.kind !== 'search' || !Array.isArray(event.engines)) return ''
  const names = event.engines.slice(0, 10).map((row) => {
    if (!row || typeof row.name !== 'string') return ''
    const name = engineLabel(row.name, t)
    const issue = row.issue === event.issue || typeof row.issue !== 'string' ? '' : localized(discoveryIssues, row.issue, t)
    return name && issue ? name + ' (' + issue + ')' : name
  })
  return [...new Set(names.filter(Boolean))].join(' → ')
}

function planning(event: ToolEvent, t: Translate) {
  if (event.fallback === 'chat') return t('已改用对话模型', 'Switched to the chat model')
  if (event.fallback === 'no_tools') return t('已切换到文本规划', 'Switched to text planning')
  if (event.role === 'rule') return t('本机处理', 'On device')
  if (event.role === 'decision') return t('独立决策模型', 'Planning model')
  if (event.role === 'chat') return t('对话模型', 'Chat model')
  return ''
}

const personal = {
  contacts: ['搜索联系人', 'Search contacts'],
  notifications: ['搜索通知记录', 'Search notifications'],
  recent: ['查看最近记录', 'Check recent activity'],
  memory: ['检索记忆', 'Search memory'],
} as const

function localized(table: Record<string, readonly [string, string]>, key: string | undefined, t: Translate) {
  return key && Object.hasOwn(table, key) ? t(...table[key]) : ''
}

const sources = {
  网页: ['网页', 'Web'],
  Web: ['网页', 'Web'],
  X: ['X', 'X'],
  'X (Web)': ['X 网页', 'X on the web'],
  'GitHub 仓库': ['GitHub 仓库', 'GitHub repository'],
  'GitHub Release': ['GitHub 正式版', 'GitHub releases'],
  'GitHub Releases': ['GitHub 发布记录', 'GitHub releases'],
  GitHub: ['GitHub', 'GitHub'],
  Wikipedia: ['维基百科', 'Wikipedia'],
  维基百科: ['维基百科', 'Wikipedia'],
  'Hacker News': ['Hacker News', 'Hacker News'],
} as const

// Only native public-search terms may be shown. Private targets, screen
// contents, typed text, filenames and arbitrary diagnostic strings stay out.
const sensitive = /[\u0000-\u001f\u007f-\u009f\u200b-\u200f\u202a-\u202e\u2066-\u2069<>@]|密码|密钥|验证码|私信|身份证|手机号|[0-9]{7,}|token|api.?key|secret|password|bearer|authorization|(?:sk-|gh[pousr]_)[\w-]{12,}|:\/\//i
function publicQueries(event: ToolEvent) {
  if ((event.kind !== 'search' && event.kind !== 'type') || !Array.isArray(event.queries)) return []
  return event.queries.slice(-4).filter((value) =>
    typeof value === 'string' && value.length <= 96 && value.trim() && !sensitive.test(value),
  )
}

function publicLinks(event: ToolEvent) {
  if (event.kind !== 'search' || !Array.isArray(event.links)) return []
  return event.links.slice(0, 4).flatMap((link) => {
    const url = link?.url
    if (typeof url !== 'string') return []
    const host = sourceHost(url)
    if (!host) return []
    let decoded: string
    try { decoded = decodeURIComponent(url) } catch { return [] }
    if (/[\u0000-\u001f\u007f\u202a-\u202e\u2066-\u2069@]|(?:password|secret|token|auth|api.?key|signature|sig|session|code)\s*=/i.test(decoded)) return []
    return [{ host, url }]
  })
}

function target(event: ToolEvent, t: Translate) {
  if (event.kind === 'plan') return planning(event, t)
  const value = event.target
  if (!value || typeof value !== 'string') return ''
  if (event.kind === 'search') return [localized(sources, value, t), discovery(event, t)].filter(Boolean).join(' · ')
  if (event.kind === 'status') {
    const names = labels.en.readingLabels
    return value.split('、').filter(item => Object.hasOwn(names, item))
      .map(item => t(item, names[item as keyof typeof names])).join(t('、', ', '))
  }
  if (event.kind !== 'app_search' && event.kind !== 'open') return ''
  const app = value.split(' · ', 1)[0].trim()
  return app.length <= 32 && !sensitive.test(app) && !/[\\/=:]/.test(app) ? app : ''
}

function action(event: ToolEvent, t: Translate) {
  const kind = event.kind
  if (kind === 'personal_search') return localized(personal, event.target, t) || t(...groups.personal)
  if (kind === 'plan') return t('分析任务', 'Analyze task')
  if (kind === 'app_search') return t('搜索应用', 'Find app')
  if (kind === 'retry') return t('重试', 'Retry')
  if (kind === 'verify') return t('核对结果', 'Check result')
  if (!Object.hasOwn(labels.tools, kind)) return t('工具操作', 'Tool action')
  const name = kind as keyof typeof labels.tools
  return t(labels.tools[name][0], labels.en.tools[name][0])
}

// Only the native evidence check can mark a snippet as answer support.
// This never promotes the read to a verified page or completes a task.
function supportedSnippet(event: ToolEvent) {
  return event.kind === 'search' && event.state === 'partial' && event.answerSupported === true &&
    (event.target === '网页' || event.target === 'Web') && (event.count === undefined || (whole(event.count) && event.count > 0))
}
const snippetLabel = (t: Translate) => t('已找到答案依据 · 搜索摘要', 'Answer supported by search snippets')

export function snippetAnswer(turn: Turn, events: ToolEvent[], t: Translate) {
  if (turn.completed === false || turn.error || turn.privateResult || turn.task || turn.action || turn.draft ||
      turn.messageOutcome || turn.checklist?.length || !events.some(supportedSnippet)) return ''
  return events.every(event => supportedSnippet(event) || event.state === 'done')
    ? snippetLabel(t) : ''
}

function result(event: ToolEvent, t: Translate) {
  const kind = event.kind
  switch (event.state) {
    case 'running': return t('进行中', 'In progress')
    case 'empty': return t('未找到结果', 'No results')
    case 'ready': return t('已准备', 'Ready')
    case 'partial': return supportedSnippet(event)
      ? snippetLabel(t) : t('找到资料，尚未完全核实', 'Sources found, verification incomplete')
    case 'failed': return t('未完成', 'Incomplete')
    case 'sent':
      if (event.reason === 'unverified') return t('已请求，结果待核对', 'Requested, awaiting verification')
      if (kind === 'submit_text') return t('已点按发送', 'Tapped Send')
      if (kind === 'search' && event.target === 'X') return t('已提交搜索', 'Search submitted')
      return t('请求已交给系统', 'Request sent to system')
    case 'done':
      if (kind === 'search' && event.target === 'X') return t('已看到搜索结果页', 'Results page visible')
      if (kind === 'type' && publicQueries(event).length) return t('已填入搜索词', 'Query entered')
      if (kind === 'message_verified') return t('已看到新发出的消息', 'New outgoing message visible')
      if (kind === 'submit_text') return t('已点按发送', 'Tapped Send')
      if (kind === 'verify') return t('已核实', 'Verified')
      if (kind === 'open') return t('已打开', 'Opened')
      if (kind === 'tap') return t('已点按', 'Tapped')
      if (kind === 'scroll') return t('已滚动', 'Scrolled')
      if (kind === 'nodes') return t('已读取界面控件', 'Read screen controls')
      if (kind === 'retry') return t('已重试', 'Retried')
      return t('已完成', 'Done')
    default: return t('待核对', 'Unconfirmed')
  }
}

const whole = (n: unknown): n is number => Number.isInteger(n) && Number(n) >= 0 && Number(n) <= 9999
const join = (...values: (string | undefined | false)[]) => values.filter(Boolean).join(' · ')

function step({ event, index }: ActivityRow, position: number, t: Translate, paused: boolean) {
  const { kind, state, count, attempt, ms } = event
  const phase: Phase | undefined = Object.hasOwn(phaseByKind, kind) ? phaseByKind[kind] : undefined
  const hits = kind === 'search' || kind === 'personal_search' || kind === 'app_search'
  const units = ['tap', 'scroll', 'type', 'nodes', 'vision', 'find_contact', 'open_chat'].includes(kind)
    && whole(count) && count > 0 ? count : 1
  const queries = publicQueries(event)
  const snippet = supportedSnippet(event)
  const failed = state === 'failed'
  const issue = kind === 'search' && typeof event.issue === 'string' ? localized(discoveryIssues, event.issue, t) : ''
  const reason = issue || localized(reasons, typeof event.reason === 'string' ? event.reason.toLowerCase() : undefined, t)
  const subject = target(event, t)
  const attemptLabel = whole(attempt) && attempt > 1 && t('第 ' + attempt + ' 次尝试', 'Attempt ' + attempt)
  const title = join(action(event, t), subject, attemptLabel)
  const found = hits && whole(count) && (state === 'done' || (failed && count > 0))
    ? t(count + (kind === 'app_search' ? ' 个应用' : ' 条结果'), count + (count === 1 ? ' result' : ' results')) : ''
  const outcome = join(
    paused && state === 'running' ? t('已暂停', 'Paused') :
      !(reason && (failed || state === 'empty')) && !(found && !failed) && result(event, t),
    !snippet && !(state === 'sent' && event.reason === 'unverified') && reason,
    found,
    units > 1 && t(units + ' 次', '×' + units),
  )
  const key = typeof event.id === 'string' && event.id && event.id.length < 96
    ? 'event:' + event.id : 'row:' + position + ':' + kind
  return {
    key, index, kind, phase, title, outcome, failed, units, running: !paused && state === 'running',
    subtitle: snippet ? '' : ['plan', 'app_search', 'retry', 'verify'].includes(kind) ? join(subject, attemptLabel) : title,
    diagnostic: snippet ? reason : '',
    retry: kind === 'retry' && state !== 'ready', attempt: state !== 'ready' && whole(attempt) && attempt > 1,
    elapsed: typeof ms === 'number' && Number.isSafeInteger(ms) && ms > 0 && ms < 86400000
      ? ms < 1000 ? ms + ' ms' : (ms / 1000).toFixed(1) + ' s' : '',
    queries, links: publicLinks(event),
  }
}

export type TraceStep = ReturnType<typeof step>
export type TraceGroup = {
  key: string
  phase?: Phase
  title: string
  items: TraceStep[]
  units: number
  failed: number
  running: boolean
}

export function traceGroups(rows: ActivityRow[], t: Translate, paused = false) {
  const result: TraceGroup[] = []
  let total = 0, retries = 0, extraAttempts = 0
  rows.forEach((row, position) => {
    const item = step(row, position, t, paused)
    const last = result.at(-1)
    if (!last || (item.phase ? item.phase !== last.phase : item.kind !== last.items[0].kind)) {
      result.push({
        key: item.key, phase: item.phase, title: localized(groups, item.phase, t) || item.title,
        items: [], units: 0, failed: 0, running: false,
      })
    }
    const group = result[result.length - 1]
    group.items.push(item)
    group.units += item.units
    group.failed += Number(item.failed)
    group.running ||= item.running
    total += item.units
    if (item.retry) retries++
    else if (item.attempt) extraAttempts++
  })
  return { groups: result, total, retries: retries || extraAttempts }
}

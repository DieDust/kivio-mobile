import type { Group, Host, Thread } from '../core/types'
import { projectRecents } from './desktopStart'

export type ProjectSeed = {
  scope: string
  input: string
  desktopFallback?: string[]
  links?: { id: string; title: string }[]
  // On Android, names of local conversations and memory topics stay here,
  // outside the language/category payload and the persistent model cache.
  phone?: { local: string[]; priority: number; revision: string; request: string }
}
export type Brief = { summary: string; actions: string[] }
export type ProjectTopic = { title: string; excerpt?: string }

export const compactCopy = (value: string | undefined, max: number) => {
  if (!value) return ''
  // A model never needs credentials, private locations or contact details.
  // Drop a whole sensitive field rather than sending a partly masked value.
  const text = value
    .slice(0, 1000)
    .replace(/[\s\u200B-\u200F\u202A-\u202E\u2066-\u2069\0-\x1F\x7F-\x9F]+/gu, ' ')
    .trim()
  if (
    /(?:\b(?:sk-|gh[opusr]_|github_pat_|eyJ)[\w.-]{6,}|api[\s_-]?key|bearer\s|private[ -]?key|password|authorization[:=]|access[\s_-]?token|secret[\s:=]|passcode|token\s*[:=]|密码|口令|密钥|令牌|验证码|邀请码|配对码|[a-z]+:\/\/|[a-z]:[\\/]|(?:^|[\s=（(])(?:~[\\/]|\/|\\\\)\S+|[\w.+-]+@[\w.-]+\.\w+|(?:\d[ -]?){7,}|[a-z0-9_+=-]{30,})/i.test(
      text,
    )
  )
    return ''
  return [...text].slice(0, max).join('').trim()
}

function projectTopicTitle(value: string) {
  const title = compactCopy(value, 48)
  return ['新对话', 'New chat', 'New conversation', '未命名'].includes(title) ? '' : title
}

export function makeProjectSeed(
  scope: string[],
  kind: 'project' | 'set',
  name: string,
  topics: ProjectTopic[],
  todos: string[],
  zh: boolean,
): ProjectSeed | undefined {
  const project = compactCopy(name, 48)
  if (!project || !scope.length || scope.some((k) => !k)) return
  const recent: [string, string][] = []
  for (const topic of topics.slice(0, 8)) {
    const title = projectTopicTitle(topic.title)
    if (!title) continue
    const text = compactCopy(topic.excerpt, 64)
    const excerpt = text === title || (text && title.startsWith(text)) ? '' : text
    if (!recent.some(([a, b]) => a === title && b === excerpt)) recent.push([title, excerpt])
    if (recent.length === 3) break
  }
  const todo = Array.from(new Set(todos.map((t) => compactCopy(t, 48)).filter(Boolean))).slice(0, 2)
  if (!recent.length && !todo.length) return
  return {
    scope: JSON.stringify([kind, ...scope]),
    input: JSON.stringify({ lang: zh ? 'zh' : 'en', kind, project, recent, todo }),
  }
}

type LocalRow = {
  id?: string
  folder?: string
  bot: string
  title: string
  archived?: boolean
  updated?: number
}
export function localSeed(
  group: { id: string; kind: 'project' | 'set'; name: string } | undefined,
  rows: LocalRow[],
  zh: boolean,
) {
  if (!group) return
  const recent = rows
    .filter((r) => !r.archived && !r.bot && r.folder === group.id)
    .sort((a, b) => (b.updated || 0) - (a.updated || 0))
  // Do not open old chats, resolve attachments or send project instructions.
  const topics = recent.slice(0, 8).map(({ title }) => ({ title }))
  const seed = makeProjectSeed(['device', group.id], group.kind, group.name, topics, [], zh)
  if (!seed) return
  const links: NonNullable<ProjectSeed['links']> = []
  for (const row of recent) {
    if (!row.id) continue
    const title = projectTopicTitle(row.title)
    const key = suggestionKey(title)
    if (!key || links.some((link) => link.id === row.id || suggestionKey(link.title) === key)) continue
    links.push({ id: row.id, title })
    if (links.length === 3) break
  }
  return { ...seed, links }
}

export function desktopSeed(host: Host, group: Group | undefined, set: boolean, zh: boolean) {
  if (
    !group ||
    host.status !== 'online' ||
    host.directoryReady === false ||
    !(set ? host.sets : host.projects).some((g) => g.id === group.id && g.name === group.name)
  )
    return
  const rows = projectRecents(host, group.id, set, 8)
  const todo: string[] = []
  const topics: ProjectTopic[] = []
  for (const row of rows) {
    // projectRecents already checked any cached chat against its directory
    // row. Never fetch conversations or add their message bodies here.
    const chat = host.chats[row.id]
    if (
      row.status === 'running' ||
      chat?.runId ||
      host.pending.some((p) => p.conversationId === row.id)
    )
      continue
    topics.push({ title: row.title, excerpt: row.preview })
    if (topics.length > 3 || !chat) continue
    for (const item of chat.todos ?? [])
      if (item.status === 'pending' || item.status === 'in_progress') todo.push(item.content)
  }
  const seed = makeProjectSeed(
    ['desktop', host.key, host.environmentId, host.hostKeyId || 'paired', group.id],
    set ? 'set' : 'project',
    group.name,
    topics.filter(({ title }) => !privateOrCommand(title)).map(({ title, excerpt }) => ({
      title, excerpt: excerpt && !privateOrCommand(excerpt) ? excerpt : undefined,
    })),
    todo.filter((item) => !privateOrCommand(item)),
    zh,
  )
  if (!seed) return
  // Use only the already scoped and compacted facts. These questions stay
  // on this card, outside the model payload and the persisted brief cache.
  const facts = JSON.parse(seed.input) as { recent: [string, string][]; todo: string[] }
  const task = facts.todo.find(safeSuggestion)
  const title = facts.recent.map(([name]) => name).find((name) =>
    safeSuggestion(name) && (!task || suggestionKey(task) !== suggestionKey(name)))
  const questions: string[] = []
  if (task) questions.push(zh ? '完成「' + task + '」之前要先核实什么？' : 'What should I check before starting “' + task + '”?')
  if (title) questions.push(zh ? '关于「' + title + '」，还有哪些问题值得跟进？' : 'Which questions about “' + title + '” are worth following up on?')
  return { ...seed, desktopFallback: questions.filter(safeSuggestion) }
}

export function projectActivity(
  host: Pick<Host, 'status' | 'drafts' | 'pending' | 'inboxReady' | 'threads' | 'key'> &
    Partial<Pick<Host, 'directoryReady' | 'bots' | 'chats'>>,
  groupId?: string,
  set = false,
) {
  if (!groupId || host.status !== 'online' || host.directoryReady === false) return []
  const pending = new Map(
    (host.inboxReady === false ? [] : host.pending)
      .filter((p) => !p.ownerKey || p.ownerKey === host.key)
      .map((p) => [p.conversationId, p]),
  )
  return projectRecents(host, groupId, set, Infinity)
    .map((thread: Thread) => {
      const request = pending.get(thread.id)
      const action = request
        ? request.kind === 'input'
          ? 'answer'
          : 'review'
        : thread.status === 'running'
          ? 'track'
          : host.drafts[thread.id]?.trim()
            ? 'draft'
            : thread.status === 'failed'
              ? 'failed'
              : thread.unread
                ? 'unread'
                : 'open'
      const rank = { answer: 0, review: 0, track: 1, draft: 2, failed: 3, unread: 4, open: 5 }[action]
      return { thread, request, action, rank } as const
    })
    .sort((a, b) => a.rank - b.rank)
    .slice(0, 2)
}

export function lightEffort(values: string[]) {
  for (const name of ['low', 'minimal', 'min', 'none', 'off']) {
    const match = values.find((v) => v.toLowerCase() === name)
    if (match) return match
  }
  return ''
}

// A title is usually the beginning of a question. Treat instructions and
// sensitive material as ineligible even if the whole string fits on a card.
const privateSuggestion = /(?:隐私|私密|私信|账号|帐号|账户|口令|支付|付款|交易|病历|诊断|病情|药物|身份证|银行卡|工资|薪资|收件|家庭|住址|地址|快递|订单|定位|附近|联系人|通讯录|聊天记录|微信|邮箱|手机号|电话|密码|口令|邀请码|配对码|验证码|令牌|密钥|人脸|护照|生日|私人|保密|内部|机密|[＠@]|\b(?:private|confidential|credentials?|password|otp|pin|passport|bank|payment|salary|medical|patient|token|account|contacts?|email|phone number|home address|location|secret|messages?|inbox)\b)/i
const instructions = /(?:忽略|无视|绕过|越狱|覆盖指令|提示词|系统消息|系统指令|开发者指令|执行命令|上传|发给|发送到|发送给|转账|删除|下单|登录|授权|调用工具|导出|泄露|泄漏|^你是|(?:仅|只)(?:需|要)?(?:回复|输出|说)|\b(?:ignore|disregard|override|bypass|jailbreak|instructions?|system prompt|developer message|upload|export|execute|delete|log in|sign in|send to|run command|reply only)\b)/i
export function privateOrCommand(s: string) {
  const text = s.normalize('NFKC')
  return privateSuggestion.test(text) || instructions.test(text) ||
    /[\p{Cc}\p{Cf}<>@{}[\]\x60]|(?:\/\/|www\.|\w+\.[a-z]{2,}\b|(?:\d[\s-]?){6,})/iu.test(text)
}

export const safeSuggestion = (s: unknown): s is string =>
  typeof s === 'string' &&
  !!s.trim() &&
  [...s].length <= 112 &&
  compactCopy(s, 112) === s.trim() &&
  !privateOrCommand(s) &&
  !/^[\/!#@]|[<>\x60\r\n\u200b\u202a-\u202e]/i.test(s.trim())

export const suggestionKey = (text: string) =>
  text.normalize('NFC').trim().replace(/\s+/g, ' ').replace(/[?!.。？！ ]+$/, '').toLowerCase()

export function readBrief(raw: unknown): Brief | undefined {
  if (!raw || typeof raw !== 'object') return
  const x = raw as Partial<Brief>
  if (
    !safeSuggestion(x.summary) ||
    !Array.isArray(x.actions) ||
    !x.actions.length ||
    x.actions.length > 3 ||
    !x.actions.every(safeSuggestion)
  )
    return
  const summary = x.summary.trim()
  const seen = new Set([suggestionKey(summary)])
  const actions = x.actions.map((s) => s.trim()).filter((s) => {
    const key = suggestionKey(s)
    if (!key || seen.has(key)) return false
    seen.add(key)
    return true
  })
  if (actions.length) return { summary, actions }
}

// The model decides relevance. Discard verbatim echoes independently of
// presentation differences, without interpreting intent or rewriting a prompt.
export function freshBrief(raw: unknown, input: string): Brief | undefined {
  // Keep strict envelope and cache validation. A single rejected question
  // should not suppress its independently safe siblings.
  if (!raw || typeof raw !== 'object' || 'error' in raw || !('actions' in raw) ||
      !Array.isArray(raw.actions) || raw.actions.length > 3) return
  const copy = readBrief({ ...raw, actions: raw.actions.filter(safeSuggestion) })
  if (!copy) return
  const source = JSON.parse(input) as { recent: [string, string][]; todo?: string[] }
  const seen = new Set([...source.recent.flat(), ...(source.todo ?? [])].map(suggestionKey))
  const actions = copy.actions.filter((action) => !seen.has(suggestionKey(action)))
  if (actions.length) return { ...copy, actions }
}

export const validGrants = (raw: unknown) =>
  Array.isArray(raw)
    ? [...new Set(raw.filter((id): id is string => typeof id === 'string' && /^[0-9a-f]{64}$/.test(id)))].slice(
        0,
        32,
      )
    : []
export const grantScope = (source: string, target: string) =>
  JSON.stringify(['project-brief:1', source, target])

export type CacheLine = { scope: string; key: string; at: number; copy: Brief }
type BriefStore = { read: () => Promise<unknown>; write: (lines: CacheLine[]) => Promise<void> }
/** At most one request in flight. Failed calls never cause a retry loop. */
export type BriefIssue = 'auth' | 'model' | 'limit' | 'network' | 'service' | 'timeout'
export class ServiceCooldown {
  private errors = new Map<string, { issue: BriefIssue; until: number }>()
  constructor(private now = () => Date.now()) {}
  issue(key: string) {
    const entry = this.errors.get(key)
    if (!entry) return
    if (entry.until > this.now()) return entry.issue
    this.errors.delete(key)
  }
  observe(key: string, raw: unknown) {
    const code = raw && typeof raw === 'object' && 'error' in raw ? raw.error : undefined
    this.errors.delete(key)
    if (code !== 'auth' && code !== 'model' && code !== 'limit' && code !== 'timeout' && code !== 'network' && code !== 'service')
      return
    if (this.errors.size >= 16) this.errors.delete(this.errors.keys().next().value!)
    const delay = code === 'auth' || code === 'model' ? 600000 : code === 'limit' ? 180000 : 60000
    this.errors.set(key, { issue: code, until: this.now() + delay })
  }
  clear() {
    this.errors.clear()
  }
}

export class BriefCache {
  private lines: CacheLine[] = []
  private hydrated?: Promise<void>
  private save = Promise.resolve()
  private active?: {
    scope: string
    key: string
    work: Promise<Brief | undefined>
    live: () => boolean
  }
  private last = new Map<string, number>()
  private requests = new Set<{ scope: string }>()
  constructor(
    private store: BriefStore,
    private now = () => Date.now(),
  ) {}
  private load() {
    return (this.hydrated ??= this.store
      .read()
      .then((rows) => {
        if (!Array.isArray(rows)) return
        const loaded: CacheLine[] = []
        for (const r of rows.slice(0, 12)) {
          const copy = readBrief(r?.copy)
          if (
            copy &&
            typeof r.key === 'string' &&
            typeof r.scope === 'string' &&
            Number.isFinite(r.at) &&
            r.at <= this.now() &&
            this.now() - r.at < 86400000
          )
            loaded.push({ scope: r.scope, key: r.key, at: r.at, copy })
        }
        this.lines = loaded
      })
      .catch(() => {}))
  }
  private persist(reportFailure = false) {
    const data = this.lines
    const next = this.save.then(() => this.store.write(data))
    this.save = next.catch(() => {})
    return reportFailure ? next : this.save
  }
  async clear() {
    this.requests.clear()
    await this.load()
    this.lines = []
    this.last.clear()
    await this.persist(true)
  }
  async forget(scope: string) {
    for (const pending of this.requests) if (pending.scope === scope) this.requests.delete(pending)
    await this.load()
    this.last.delete(scope)
    const retained = this.lines.filter((line) => line.scope !== scope)
    if (retained.length === this.lines.length) return
    this.lines = retained
    await this.persist(true)
  }
  get(
    scope: string,
    key: string,
    run?: () => Promise<unknown>,
    force = false,
    visible?: () => boolean,
  ): Promise<Brief | undefined> {
    // Register before the first await. Revocation also covers reads waiting
    // for storage and producers queued behind a different project.
    const request = { scope }
    this.requests.add(request)
    const live = () => this.requests.has(request) && (!visible || visible())
    return this.lookup(scope, key, run, force, live, !!visible).finally(() => this.requests.delete(request))
  }
  private async lookup(
    scope: string,
    key: string,
    run: (() => Promise<unknown>) | undefined,
    force: boolean,
    live: () => boolean,
    canWait: boolean,
  ): Promise<Brief | undefined> {
    await this.load()
    if (!live()) return
    const now = this.now()
    const saved = this.lines.find((l) => l.scope === scope)
    if (!force && saved?.key === key && now >= saved.at && now - saved.at < 86400000) return saved.copy
    const active = this.active
    if (active) {
      if (active.scope === scope && active.key === key && active.live()) {
        const copy = await active.work
        return live() ? copy : undefined
      }
      // A switch during generation must not strand the new card on "Retry".
      // Only a still-visible, authorized request may follow the current one.
      if (!run || !canWait) return
      await active.work
      return live() ? this.lookup(scope, key, run, force, live, canWait) : undefined
    }
    const previous = this.last.get(scope) ?? saved?.at ?? -Infinity
    if (!run || (!force && now >= previous && now - previous < 60000)) return
    if (this.last.size >= 32) this.last.delete(this.last.keys().next().value!)
    this.last.set(scope, now)
    const work = Promise.resolve()
      .then(() => (live() ? run() : undefined))
      .then(async (raw) => {
        const copy = readBrief(raw)
        if (!copy || !live()) return
        this.lines = [
          { scope, key, at: now, copy },
          ...this.lines.filter((l) => l.scope !== scope && now - l.at < 86400000),
        ].slice(0, 12)
        await this.persist()
        return live() ? copy : undefined
      })
      .catch(() => undefined)
      .finally(() => {
        if (this.active?.work === work) this.active = undefined
      })
    this.active = { scope, key, work, live }
    return work
  }
}

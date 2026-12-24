import type { Host } from '../core/types'
import type { TabName, Page } from './flow'
import type { Translate } from './kit'
import { source } from './catalog'
import { stage } from '../stage'
import { needsAuth } from './feed'
import { folded, matchesTerms, searchTerms } from './filters'

export type Destination = TabName | Page
export type Command = { title: string; detail?: string; destination: Destination }

export function findCommands(
  hosts: Host[],
  query: string,
  t: Translate,
  advanced: boolean,
  context?: Page,
) {
  const terms = searchTerms(query)
  const term = folded(query.trim())
  const exact: Command[] = []
  const results: Command[] = []
  const add = (destination: Destination, zh: string, en: string, keywords = '') => {
    if (!matchesTerms(terms, zh, en, keywords)) return
    const match = folded(zh) === term || folded(en) === term
    const command = { destination, title: t(zh, en) }
    if (match) exact.push(command)
    else results.push(command)
  }
  if (
    advanced &&
    context?.name === 'chat' &&
    hosts.some((h) => h.key === context.hostId && !needsAuth(h))
  ) {
    const page = { name: 'tools', hostId: context.hostId, id: context.conversationId } as const
    add({ ...page, initial: 'files' }, '项目文件', 'Project files', '目录 文件夹 folders')
    add({ ...page, initial: 'diff' }, '当前改动', 'Current changes', 'diff patch 差异')
    add({ ...page, initial: 'output' }, '只读输出', 'Read-only output', '工具 tool logs')
  }
  if (advanced && stage >= 3 && hosts.some(h => !needsAuth(h))) {
    add({ name: 'quickTools', tool: 'terminal' }, '电脑终端', 'Computer terminal', '命令行 shell tty')
  }
  if (hosts.length) {
    add({ name: 'choose' }, '新建对话', 'New conversation', '新聊天 项目 new chat project')
    add({ name: 'feed', section: 'pending' }, '待处理', 'Needs you', '回答 审批 待确认 pending review')
  }
  add('Workspace', '工作台', 'Workspace', '项目 对话 搜索 列表 projects chat search')
  add('Bots', 'Bots', 'Bots', '机器人 助手')
  add('Tasks', '任务', 'Tasks', '定时 自动化 automation schedule')
  add('Home', '首页', 'Home')
  add(
    { name: 'settings' },
    '设置',
    'Settings',
    '电脑 语言 深色 浅色 触感 恢复 theme language computers haptics',
  )
  add({ name: 'pair' }, '直接配对', 'Pair directly', '扫码 连接 二维码 QR connect')
  add({ name: 'link' }, 'Kivio Link', 'Kivio Link', '登录 账号 login account')
  add({ name: 'notifications' }, '通知与活动', 'Notifications and activity', '推送 push')
  add({ name: 'proxy' }, '网络代理', 'Network proxy', '代理 http socks5 clash vpn proxy')
  if (hosts.length) {
    add({ name: 'receipts' }, '交付记录', 'Delivery history', '回执 发送 消息 receipts')
    add({ name: 'feed', section: 'inbox' }, '收件箱', 'Inbox')
    add({ name: 'feed', section: 'running' }, '进行中', 'Working', '运行 running')
    add({ name: 'feed', section: 'results' }, '最近结果', 'Recent results')
    add({ name: 'runs' }, '执行记录', 'Task runs', '任务 history')
    if (advanced) add({ name: 'usage' }, '模型用量', 'Model usage', 'token')
  }
  if (!terms.length) return results

  // Only build entity matches while searching. Limit mounted rows and
  // round-robin across authorizations so a busy host cannot crowd out others.
  const groups = hosts.map((h) => {
    const items: Command[] = []
    const matches: Command[] = []
    const hostId = h.key
    if (matchesTerms(terms, h.label, '电脑 computer')) {
      const bucket = folded(h.label) === term ? matches : items
      bucket.push({
        title: h.label,
        detail: t('电脑', 'Computer'),
        destination: { name: 'device', hostId },
      })
    }
    if (needsAuth(h)) return { matches, items }
    function match(title: string, kind: string, destination: Page, limit: number, context?: string) {
      const full = folded(title.trim()) === term
      if (
        full
          ? matches.length < 24
          : items.length < limit && matchesTerms(terms, title, h.label, context, kind)
      ) {
        const bucket = full ? matches : items
        bucket.push({ title, detail: [kind, context, h.label].filter(Boolean).join(' · '), destination })
      }
    }
    for (const b of h.bots) {
      match(b.name, 'Bot', { name: 'bot', hostId, id: b.id }, 6)
    }
    for (const task of h.tasks) {
      match(task.name, t('任务', 'Task'), { name: 'task', hostId, id: task.id, kind: task.kind }, 12)
    }
    for (const thread of h.threads) {
      if (matches.length >= 24) break
      if (!thread.archived)
        match(
          thread.title || t('新对话', 'New conversation'),
          t('对话', 'Chat'),
          { name: 'chat', hostId, conversationId: thread.id },
          20,
          source(h, thread),
        )
    }
    return { matches, items }
  })
  function append(field: 'matches' | 'items') {
    for (let i = 0; i < 24 && exact.length < 24; i++)
      for (const group of groups) if (group[field][i] && exact.length < 24) exact.push(group[field][i])
  }
  append('matches')
  exact.push(...results.slice(0, 24 - exact.length))
  append('items')
  return exact
}

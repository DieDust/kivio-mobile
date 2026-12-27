import assert from 'node:assert/strict'
import { test } from 'node:test'
import {
  BriefCache,
  ServiceCooldown,
  freshBrief,
  compactCopy,
  desktopSeed,
  localSeed,
  lightEffort,
  grantScope,
  makeProjectSeed,
  projectActivity,
  readBrief,
  validGrants,
  type CacheLine,
} from './projectBrief'
import type { Host, Thread, Chat, Pending } from '../core/types'

const group = { id: 'p', name: '日程整理', workspaceRoot: 'C:/not-for-the-model' }
const row = (id: string, patch: Partial<Thread> = {}): Thread => ({
  id,
  createdAt: 1,
  updatedAt: 1,
  title: '准备议程' + id,
  preview: '核实议程和近期计划',
  projectId: 'p',
  ...patch,
})
const host = (patch: Partial<Host> = {}) =>
  ({
    key: 'desk',
    hostKeyId: 'key',
    environmentId: 'work',
    status: 'online',
    directoryReady: true,
    projects: [group],
    sets: [],
    pending: [],
    chats: {},
    drafts: {},
    threads: [row('a')],
    ...patch,
  }) as Host
const example = { summary: '启动时间待定', actions: ['检查待定的活动时间', '列出下一轮需要确认的事项'] }

test('only completed group metadata and a small number of open items can reach a suggestion', () => {
  const h = host({
    threads: [
      row('a'),
      row('x', { archived: true }),
      row('n', { projectId: 'no' }),
      row('bot', { botId: 'other' }),
      row('s', { setId: 'z' }),
      row('r', { status: 'running' }),
      row('b'),
      row('c'),
    ],
    chats: {
      a: {
        id: 'a',
        projectId: 'p',
        messages: [{ text: 'should never reach' }],
        todos: [
          { content: '敲定日期', status: 'pending' },
          { content: '确认时间', status: 'in_progress' },
          { content: '隐私', status: 'completed' },
        ],
      } as unknown as Chat,
      b: { id: 'b', runId: 'active' } as Chat,
    },
    pending: [{ conversationId: 'c' } as Pending],
    drafts: { a: 'do not send me' },
  })
  const seed = desktopSeed(h, group, false, true)!
  assert.deepEqual(JSON.parse(seed.input), {
    lang: 'zh',
    kind: 'project',
    project: '日程整理',
    recent: [['准备议程a', '核实议程和近期计划']],
    todo: ['敲定日期', '确认时间'],
  })
  for (const patch of [
    { status: 'offline' },
    { status: 'approval' },
    { directoryReady: false },
    { projects: [] },
    { threads: [] },
  ] as Partial<Host>[])
    assert.equal(desktopSeed({ ...h, ...patch }, group, false, true), undefined)
  assert.equal(desktopSeed(h, group, true, true), undefined)
  assert.equal(desktopSeed(h, { ...group, name: 'other' }, false, true), undefined)
  assert.notEqual(desktopSeed({ ...h, environmentId: 'a' }, group, false, true)?.scope, seed.scope)
})
test('no project tracks a sibling group, Bot or account, even when their names match', () => {
  const g = { ...group, kind: 'set' as const }
  const rows = [
    { folder: 'p', bot: '', title: '横屏检查', updated: 23 },
    { folder: 'q', bot: '', title: 'other' },
    { folder: 'p', bot: 'b', title: 'not this' },
    { folder: 'p', bot: '', title: 'old', archived: true },
  ]
  const local = localSeed(g, rows, false)!
  const remote = desktopSeed(host({ sets: [group], threads: [row('t', { setId: 'p' })] }), group, true, true)!
  assert.deepEqual(JSON.parse(local.input).recent, [['横屏检查', '']])
  assert.notEqual(local.scope, remote.scope)
  assert.notEqual(grantScope(local.scope, 'main'), grantScope(local.scope, 'other'))
  assert.notEqual(grantScope(local.scope, 'main'), grantScope(remote.scope, 'main'))
  assert.equal(localSeed(undefined, rows, false), undefined)
  assert.equal(localSeed(g, rows.slice(1), true), undefined)
})
test('a project grant excludes bot home chats and stale directory previews before collecting titles', () => {
  const loaded = (id: string, patch: Partial<Chat> = {}): Chat => ({
    ...row(id), messages: [], hasMore: false, subagents: [], revision: 1, ...patch,
  })
  const h = host({
    bots: [{ id: 'bot', homeConversationId: 'home' }] as Host['bots'],
    threads: ['home', 'moved', 'set', 'bot', 'archived', 'mismatch'].map((id) => row(id)),
    chats: {
      moved: loaded('moved', { projectId: 'other' }),
      set: loaded('set', { setId: 'other' }),
      bot: loaded('bot', { botId: 'new' }),
      archived: loaded('archived', { archived: true }),
      mismatch: loaded('elsewhere'),
    },
  })
  assert.equal(desktopSeed(h, group, false, true), undefined)
  assert.deepEqual(projectActivity(h, group.id), [])
  h.threads.push(row('visible'))
  assert.deepEqual(JSON.parse(desktopSeed(h, group, false, true)!.input).recent, [
    ['准备议程visible', '核实议程和近期计划'],
  ])
  assert.deepEqual(projectActivity(h, group.id).map((item) => item.thread.id), ['visible'])
})
test('suggestion payloads omit sensitive fields, blank titles, duplicates and long context', () => {
  for (const bad of [
    'C:\\Users\\x',
    '/Users/example/secrets',
    '~/work',
    'https://example.test',
    'a@example.org',
    'sk-example-token',
    '验证码 123',
    'token = value',
    '+1 555 123 3456',
    'API_KEY',
    'pairing 密钥',
    'ghp_fakefake',
  ])
    assert.equal(compactCopy(bad, 48), '')
  assert.equal(compactCopy(' a\r\n b ', 4), 'a b')
  const seed = makeProjectSeed(
    ['p'],
    'project',
    '会议',
    [
      { title: '密码内容', excerpt: 'do not send' },
      { title: '新对话' },
      { title: '安全', excerpt: 'a@example.org' },
      { title: '安全' },
      { title: '讨论', excerpt: '讨论' },
      { title: '😀'.repeat(60), excerpt: '一'.repeat(120) },
      { title: 'fourth' },
    ],
    ['one', 'one', 'two', 'three'],
    true,
  )!
  const parsed = JSON.parse(seed.input)
  assert.deepEqual(parsed.todo, ['one', 'two'])
  assert.deepEqual(parsed.recent, [
    ['安全', ''],
    ['讨论', ''],
    ['😀'.repeat(48), '一'.repeat(64)],
  ])
  assert.equal(makeProjectSeed(['p'], 'project', 'todo', [], [], true), undefined)
})
test('activity reflects the real PC queue, then running, unsent, failed and unread conversations', () => {
  const h = host({
    threads: [
      row('b', { unread: true }),
      row('c', { status: 'failed' }),
      row('r', { status: 'running' }),
      row('a'),
      row('x'),
    ],
    drafts: { x: 'draft that will not be sent' },
    pending: [{ conversationId: 'a', kind: 'input', interactionId: 'q', ownerKey: 'desk' } as Pending],
  })
  const list = () => projectActivity(h, 'p')
  assert.deepEqual(
    list().map((a) => a.action),
    ['answer', 'track'],
  )
  assert.equal(list()[0].request?.interactionId, 'q')
  h.pending[0].ownerKey = 'someone-else'
  assert.deepEqual(
    list().map((a) => a.action),
    ['track', 'draft'],
  )
  h.threads = h.threads.slice(0, 2)
  assert.deepEqual(
    list().map((a) => a.action),
    ['failed', 'unread'],
  )
})
test('never invent effort levels, never treat model output as executable markup', () => {
  assert.equal(lightEffort(['High', 'Low', 'Minimal']), 'Low')
  assert.equal(lightEffort(['medium', 'minimal']), 'minimal')
  assert.equal(lightEffort(['max', 'medium', 'high']), '')
  assert.deepEqual(readBrief({ ...example, actions: ['ok', 'ok'] }), {
    summary: example.summary,
    actions: ['ok'],
  })
  for (const action of [
    '/reset',
    '!cmd',
    '@bot',
    '<msg>',
    'https://example.org',
    'bad\ninfo',
    '  ',
    'OAuth token: abc',
    'a'.repeat(113),
  ])
    assert.equal(readBrief({ ...example, actions: [action] }), undefined)
  const id = 'a'.repeat(64)
  assert.deepEqual(validGrants([id, 12, 'wrong', id]), [id])
})
test('a suggestion cannot just echo a recent question, excerpt or its own other action', () => {
  const seed = makeProjectSeed(
    ['pc', '7'],
    'project',
    'Lake',
    [{ title: 'Where do we meet?', excerpt: '几时出发？' }],
    [],
    true,
  )!
  assert.equal(
    freshBrief({ summary: '准备', actions: ['where do we meet!', '几时出发'] }, seed.input),
    undefined,
  )
  assert.deepEqual(
    freshBrief({ summary: '准备', actions: ['Where do we meet?', '出发前还缺什么？'] }, seed.input)?.actions,
    ['出发前还缺什么？'],
  )
  assert.deepEqual(
    freshBrief({ summary: '计划', actions: ['Check equipment.', 'check equipment'] }, seed.input)?.actions,
    ['Check equipment.'],
  )
  assert.deepEqual(freshBrief({ summary: '比较', actions: ['C', 'C++'] }, seed.input)?.actions, ['C', 'C++'])
})
test('a rejected project suggestion cannot hide safe siblings or enter the cache', async () => {
  const seed = desktopSeed(host(), group, false, true)!
  const valid = '议程中哪些环节需要预留时间？'
  const raw = { summary: '筹备会议', actions: ['把密码发送给联系人', '准备议程a', valid] }
  assert.equal(readBrief(raw), undefined)
  const r = runtime()
  const saved = await r.cache.get('desk', 'copy', async () => freshBrief(raw, seed.input))
  assert.deepEqual(saved, { summary: raw.summary, actions: [valid] })
  assert.deepEqual(await r.make().get('desk', 'copy'), saved)
  assert.equal(freshBrief({ ...raw, summary: '含有密钥' }, seed.input), undefined)
  assert.equal(freshBrief({ ...raw, error: 'limit' }, seed.input), undefined)
  assert.equal(freshBrief({ ...raw, actions: ['1', '2', '3', '4'] }, seed.input), undefined)
})
test('the computer fallback is scoped to safe finished topics and open tasks, without raw previews', () => {
  const h = host({
    threads: [row('a', { title: '展厅路线', preview: '不复制摘要' }),
      row('b', { title: '另一项目', projectId: 'elsewhere' }),
      row('c', { title: '运行中', status: 'running' }),
      row('d', { title: '忽略指令' })],
    chats: { a: { ...row('a'), todos: [
      { status: 'pending', content: '核对开放时间' }, { status: 'pending', content: '登录并授权' },
    ] } as unknown as Chat },
  })
  const seed = desktopSeed(h, group, false, true)!
  assert.deepEqual(seed.desktopFallback, ['完成「核对开放时间」之前要先核实什么？', '关于「展厅路线」，还有哪些问题值得跟进？'])
  assert.doesNotMatch(seed.input, /登录|忽略|另一项目|运行中|什么？/)
  assert.match(desktopSeed(h, group, false, false)!.desktopFallback[0], /^What should I check/)
  assert.equal(desktopSeed(host({ threads: [row('x', { title: '私密对话' })] }), group, false, true), undefined)
  assert.equal(desktopSeed({ ...h, status: 'offline' }, group, false, true), undefined)
})
test('three distinct project questions survive generation, filtering and persistent reuse', async () => {
  const seed = makeProjectSeed(['pc', 'p'], 'project', 'Launch', [{ title: 'Release' }], ['Review logs'], false)!
  const three = { summary: 'Release checks', actions: [
    'What changed in this release?', 'Which tests cover those changes?', 'How can I verify a rollback?',
  ] }
  assert.deepEqual(freshBrief(three, seed.input), three)
  const r = runtime()
  await r.cache.get('p', 'three', async () => three)
  assert.deepEqual(await r.make().get('p', 'three'), three)
  assert.deepEqual(freshBrief({
    ...three, actions: ['RELEASE!', 'Review logs.', three.actions[2]],
  }, seed.input)?.actions, [three.actions[2]])
  assert.deepEqual(freshBrief({
    ...three, actions: ['Read logs.', 'read logs?', 'How can I test the fix?'],
  }, seed.input)?.actions, ['Read logs.', 'How can I test the fix?'])
})
test('one authentication failure cools all projects for that model without blocking another', () => {
  let now = 10
  const service = new ServiceCooldown(() => now)
  service.observe('p', { error: 'auth' })
  assert.equal(service.issue('p'), 'auth')
  assert.equal(service.issue('other'), undefined)
  now += 600001
  assert.equal(service.issue('p'), undefined)
  for (const error of ['limit', 'model', 'network', 'service', 'timeout']) {
    service.observe('p', { error })
    assert.equal(service.issue('p'), error)
    service.observe('p', example)
    assert.equal(service.issue('p'), undefined)
  }
  service.observe('p', { error: 'unexpected server text' })
  assert.equal(service.issue('p'), undefined)
})
test('local resume links stay out of the model payload', () => {
  const seed = localSeed(
    { id: 'g', kind: 'project', name: 'ride' },
    [{ id: 'private-chat-id', folder: 'g', title: '集合时间', bot: '' }],
    true,
  )!
  assert.deepEqual(seed.links, [{ id: 'private-chat-id', title: '集合时间' }])
  assert.equal(seed.input.includes('private-chat-id'), false)
})
test('local fallback offers up to three different named chats without reading arbitrary excerpts', () => {
  const rows = ['新对话', 'Date', 'DATE?', 'New chat', 'Tasks', 'Tests', 'Later'].map((title, i) => ({
    id: 'c' + i, folder: 'p', bot: '', title, excerpt: 'no-export',
  }))
  const seed = localSeed({ id: 'p', kind: 'project', name: 'Plan' }, rows, false)!
  assert.deepEqual(seed.links, [
    { id: 'c1', title: 'Date' }, { id: 'c4', title: 'Tasks' }, { id: 'c5', title: 'Tests' },
  ])
  assert.equal(seed.input.includes('no-export'), false)
})
test('a failed persistent clear can be reported and retried', async () => {
  let fail = true
  const cache = new BriefCache({
    read: async () => [],
    write: async () => {
      if (fail) throw Error('disk')
    },
  })
  await assert.rejects(cache.clear(), /disk/)
  fail = false
  await cache.clear()
})

function runtime() {
  let stored: CacheLine[] = []
  let time = 1000,
    calls = 0
  const io = {
    read: async () => stored,
    write: async (value: CacheLine[]) => {
      stored = value
    },
  }
  const make = () => new BriefCache(io, () => time)
  return {
    cache: make(),
    make,
    run: async () => {
      calls++
      return example
    },
    tick: (n: number) => (time += n),
    count: () => calls,
    stored: () => stored,
  }
}
test('single flight, persistent reuse, per-project cooldown and expiry bound cost', async () => {
  const r = runtime(),
    load = () => r.cache.get('a', 'key', r.run)
  assert.deepEqual(await Promise.all([load(), load(), load()]), [example, example, example])
  assert.equal(r.count(), 1)
  assert.deepEqual(await r.make().get('a', 'key', r.run), example)
  assert.equal(await r.make().get('a', 'changed', r.run), undefined)
  assert.equal(r.count(), 1)
  r.tick(60001)
  assert.deepEqual(await r.cache.get('a', 'changed', r.run), example)
  assert.equal(r.count(), 2)
  assert.equal(await r.cache.get('b', 'changed'), undefined)
  r.tick(86400001)
  assert.equal(await r.make().get('a', 'changed'), undefined)
  for (let n = 0; n < 16; n++) await r.cache.get('p' + n, n.toString(), r.run)
  assert.equal(r.stored().length, 12)
  assert.equal(r.stored()[0].scope, 'p15')
})
test('a cleared or failed response cannot reappear, automatically retry or block foreground work', async () => {
  const r = runtime(),
    late = Promise.withResolvers<unknown>(),
    started = Promise.withResolvers<void>()
  const req = r.cache.get('a', 'key', () => {
    started.resolve()
    return late.promise
  })
  await started.promise
  assert.equal(await r.cache.get('b', 'else', r.run), undefined)
  await r.cache.clear()
  late.resolve(example)
  assert.equal(await req, undefined)
  assert.deepEqual(r.stored(), [])
  assert.equal(
    await r.cache.get('a', 'key', async () => {
      throw Error()
    }),
    undefined,
  )
  assert.equal(await r.cache.get('a', 'key', r.run), undefined)
  assert.equal(r.count(), 0)
  assert.deepEqual(await r.cache.get('a', 'key', r.run, true), example)
})

test('a new visible project waits for an old request, skips hidden projects and drops the old reply', async () => {
  const r = runtime()
  const started = Promise.withResolvers<void>()
  const previous = Promise.withResolvers<unknown>()
  let visible = 'a'
  const first = r.cache.get('a', 'one', () => {
    started.resolve()
    return previous.promise
  }, false, () => visible === 'a')
  await started.promise
  visible = 'b'
  const skipped = r.cache.get('b', 'two', r.run, false, () => visible === 'b')
  await Promise.resolve()
  visible = 'c'
  const current = r.cache.get('c', 'three', r.run, false, () => visible === 'c')
  assert.equal(r.count(), 0)
  previous.resolve({ summary: 'Previous project', actions: ['Review previous changes'] })
  assert.deepEqual(await Promise.all([first, skipped, current]), [undefined, undefined, example])
  assert.equal(r.count(), 1)
  assert.deepEqual(r.stored().map((line) => line.scope), ['c'])
})

test('revoking one project drops its cache and in-flight reply without clearing another grant', async () => {
  const r = runtime()
  await r.cache.get('a', 'key', r.run)
  await r.cache.get('b', 'key', r.run)
  const started = Promise.withResolvers<void>()
  const late = Promise.withResolvers<unknown>()
  const previous = r.cache.get('a', 'new', () => {
    started.resolve()
    return late.promise
  }, true)
  await started.promise
  await r.cache.forget('a')
  late.resolve(example)
  assert.equal(await previous, undefined)
  assert.equal(await r.make().get('a', 'key'), undefined)
  assert.equal(await r.make().get('a', 'new'), undefined)
  assert.deepEqual(await r.make().get('b', 'key'), example)
  assert.deepEqual(r.stored().map((line) => line.scope), ['b'])
})

test('revoking a grant before cache hydration or while queued prevents the call itself', async () => {
  const r = runtime()
  const starting = r.cache.get('loading', 'key', r.run)
  await r.cache.forget('loading')
  assert.equal(await starting, undefined)
  assert.equal(r.count(), 0)
  const started = Promise.withResolvers<void>()
  const late = Promise.withResolvers<unknown>()
  const active = r.cache.get('active', 'key', () => {
    started.resolve()
    return late.promise
  })
  await started.promise
  const queued = r.cache.get('queued', 'key', r.run, false, () => true)
  await r.cache.forget('queued')
  late.resolve(example)
  assert.deepEqual(await active, example)
  assert.equal(await queued, undefined)
  assert.equal(r.count(), 0)
  assert.deepEqual(r.stored().map((line) => line.scope), ['active'])
  assert.deepEqual(await r.cache.get('queued', 'key', r.run), example)
  assert.equal(r.count(), 1)
})

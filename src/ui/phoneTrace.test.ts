import assert from 'node:assert/strict'
import test from 'node:test'
import type { PhoneStage, ToolEvent, Turn } from '../../modules/kivio-agent'
import { taskActivity } from './phoneTaskTurn'
import { snippetAnswer, traceGroups } from './phoneTrace'
import { incompleteTask, messageOutcome, phoneActivity, receipts } from './phoneVisual'

const zh = (cn: string) => cn
const en = (_: string, english: string) => english
const turn: Turn = { prompt: 'Fixture', task: 'task', recordId: 'turn' }
const event = (kind: string, props: Partial<ToolEvent> = {}): ToolEvent => ({ kind, state: 'done', ...props })
const trace = (activity: ToolEvent[]) => traceGroups(phoneActivity({ ...turn, activity }).rows, zh)

test('only a native-supported partial web read gets a neutral snippet summary, with network issues left in details', () => {
  const supported = event('search', {
    state: 'partial', target: '网页', answerSupported: true, count: 2, issue: 'DOCUMENT_DNS_FAILED',
    engines: [{ name: 'DDG', issue: 'SEARCH_INCOMPLETE' }, { name: 'EXA' }],
  })
  const activity = [event('plan'), supported]
  const result: Turn = { prompt: 'Read', text: 'Found', activity }
  const { rows, receipts } = phoneActivity(result)
  const item = traceGroups(rows, zh).groups[1].items[0]
  assert.equal(item.outcome, '已找到答案依据 · 搜索摘要')
  assert.equal(item.failed, false)
  assert.equal(item.subtitle, '')
  assert.match(item.title, /202/)
  assert.match(item.diagnostic, /解析失败/)
  assert.equal(snippetAnswer(result, receipts, zh), item.outcome)
  assert.equal(snippetAnswer({ ...result, completed: true }, receipts, en), 'Answer supported by search snippets')
  assert.equal(incompleteTask(result, receipts), false)
  assert.equal(receipts[1].state, 'partial')
  const failed = { ...result, completed: false }
  assert.equal(incompleteTask(failed, receipts), true)
  for (const other of [failed, turn, { ...result, error: 'stopped' }, { ...result, privateResult: true }])
    assert.equal(snippetAnswer(other, receipts, zh), '')
  for (const patch of [{ answerSupported: undefined }, { answerSupported: false }, { answerSupported: 'true' },
    { count: 0 }, { target: 'X' }, { kind: 'inspect' }, { state: 'failed' }, { state: 'empty' }]) {
    const invalid = { ...supported, ...patch } as ToolEvent
    assert.doesNotMatch(trace([invalid]).groups[0].items[0].outcome, /已找到答案依据/)
    assert.equal(snippetAnswer(result, [supported, invalid], zh), '')
  }
  const legacy = trace([{ ...supported, answerSupported: undefined }]).groups[0].items[0]
  assert.match(legacy.outcome, /尚未完全核实.*解析失败/)
  assert.equal(snippetAnswer(result, [...activity, event('tap', { state: 'failed' })], zh), '')
})

test('only the current unreported task can provide phone events, and protected screens never do', () => {
  const taskStage: PhoneStage = {
    key: 'task', activity: [event('plan')], app: '', detail: '', goals: [], revision: 1,
    ready: true, step: 0, reads: 0, images: 0,
  }
  const device = { taskKey: turn.task, background: 'Working', taskStage }
  assert.equal(taskActivity(turn, device), taskStage.activity)
  assert.equal(taskActivity({ ...turn, reported: true }, device), undefined)
  assert.equal(taskActivity({ ...turn, task: 'other' }, device), undefined)
  assert.equal(taskActivity(turn, { ...device, taskKey: 'other' }), undefined)
  assert.equal(taskActivity(turn, { ...device, taskStage: { ...taskStage, key: 'previous' } }), undefined)
  assert.equal(taskActivity(turn, { ...device, taskStage: { ...taskStage, protectedPage: true } }), undefined)
  assert.equal(taskActivity(turn, { ...device, taskPhase: 'permission' }), undefined)
  assert.equal(taskActivity(turn, { ...device, background: undefined }), undefined)
})

test('contiguous activities group by phase without merging later observations, send taps, or recovery', () => {
  const activity = [
    event('plan'),
    event('personal_search', { target: 'contacts', state: 'empty', count: 0 }),
    event('personal_search', { target: 'notifications', count: 25 }),
    event('app_search', { target: 'QQ', count: 2 }),
    event('open', { target: 'QQ' }),
    event('nodes'), event('vision'),
    event('click', { state: 'failed', reason: 'stale_content' }),
    event('retry', { reason: 'stale_content', attempt: 2 }),
    event('nodes'),
    event('tap', { attempt: 2 }), event('compose_text'), event('submit_text', { state: 'sent' }),
    event('message_verified'), event('verify'),
  ]
  const { groups, total, retries } = trace(activity)
  assert.equal(total, activity.length)
  assert.equal(retries, 1)
  assert.deepEqual(groups.map(group => [group.title, group.units]), [
    ['任务分析', 1], ['个人数据检索', 2], ['搜索应用', 1], ['打开应用 · QQ', 1],
    ['观察屏幕', 2], ['应用操作', 1], ['调整与重试', 1], ['观察屏幕', 1], ['应用操作', 3], ['核对结果', 2],
  ])
  assert.equal(groups[1].failed, 0)
  assert.match(groups[1].items[1].outcome, /25 条结果/)
  assert.match(groups[2].items[0].outcome, /2 个应用/)
  assert.equal(groups[5].failed, 1)
  assert.match(groups[5].items[0].outcome, /页面已变化/)
  assert.match(groups[6].items[0].title, /第 2 次尝试/)
  assert.match(groups[8].items[2].outcome, /已点按发送/)
  assert.match(groups[9].items[0].outcome, /新发出的消息/)
  assert.equal(incompleteTask({ ...turn, reported: true, completed: true }, activity), false)
  assert.equal(messageOutcome({ ...turn, reported: true, completed: false, activity: activity.slice(0, -2) }), 'unverified')
})

test('legacy detail indices stay aligned but distinct taps and original results survive expansion', () => {
  const activity = [event('click', { ms: 52 }), event('tap', { ms: 1550 }), event('scroll'), event('nodes', { count: 5 })]
  const original = JSON.stringify(activity)
  const { rows } = phoneActivity({ ...turn, activity })
  assert.deepEqual(rows.map(item => item.index), [0, 0, 1, 2])
  const { groups, total, retries } = traceGroups(rows, en)
  assert.equal(retries, 0)
  assert.equal(total, 8)
  assert.deepEqual(groups[0].items.map(item => item.elapsed), ['52 ms', '1.6 s', ''])
  assert.equal(groups[1].units, 5)
  assert.equal(receipts({ ...turn, activity })[0].count, 2)
  assert.equal(JSON.stringify(activity), original)
})

test('live updates replace matching records in place and cannot resurrect a finished action', () => {
  const old = event('open', { id: 'app', state: 'running' })
  const done = event('open', { id: 'app', target: 'QQ' })
  const stream = { record: turn.recordId, activity: [old], text: '', calls: [] }
  const before = traceGroups(phoneActivity(turn, stream).rows, en)
  const changed = phoneActivity(turn, stream, [done, old, event('nodes', { id: 'n' })])
  const after = traceGroups(changed.rows, en)
  assert.equal(before.groups[0].key, after.groups[0].key)
  assert.equal(before.groups[0].running, true)
  assert.equal(after.groups[0].running, false)
  assert.deepEqual(changed.rows.map(row => row.event), [done, event('nodes', { id: 'n' })])
  assert.deepEqual(phoneActivity({ ...turn, reported: true, activity: [done] }, stream, [old]).receipts, [done])
  assert.deepEqual(phoneActivity(turn, { ...stream, record: 'someone-else' }).rows, [])
  assert.deepEqual(phoneActivity({ ...turn, calls: ['message_verified', 'submit_text'], text: 'verified' }).rows, [])
  assert.deepEqual(phoneActivity(turn).rows, [])
})

test('only approved public queries and safe source links reach the detail view', () => {
  const privateText = 'PRIVATE_FIXTURE'
  const activity = [
    event('plan', { target: privateText }),
    event('personal_search', { target: privateText, queries: [privateText] }),
    event('find_contact', { target: privateText }),
    event('type', { target: 'QQ · ' + privateText }),
    event('compose_text', { target: privateText, queries: [privateText] }),
    event('retry', { reason: privateText }),
    event('search', {
      target: '网页', count: 19,
      queries: ['Ardia', 'Ardia update', 'token=' + privateText, '+123456789'],
      links: [
        { label: privateText, url: 'https://example.org/release' },
        { label: 'bad', url: 'https://example.org/?api_key=' + privateText },
        { label: 'bad', url: 'https://example.org/?%74oken=' + privateText },
        { label: 'bad', url: 'javascript:alert(1)' },
      ],
    }),
    event('unknown', { target: privateText, reason: privateText }),
  ]
  const result = trace(activity)
  const search = result.groups.find(g => g.phase === 'search')!
  assert.equal(search.units, 1)
  assert.deepEqual(search.items[0].queries, ['Ardia', 'Ardia update'])
  assert.deepEqual(search.items[0].links, [{ host: 'example.org', url: 'https://example.org/release' }])
  assert.doesNotMatch(JSON.stringify(result), /PRIVATE_FIXTURE|123456789|javascript:/)
  const english = traceGroups(phoneActivity({ ...turn, activity }).rows, en)
  assert.doesNotMatch(JSON.stringify(english), /[\u3400-\u9fff]/)
})

test('a pause freezes running checks, and withheld results conceal dynamic fields in both views', () => {
  const activity = [
    event('app_search', { state: 'empty', target: 'PRIVATE_FIXTURE' }),
    event('personal_search', { state: 'empty', target: 'contacts' }),
    event('search', { state: 'running', target: '网页', queries: ['PRIVATE_FIXTURE'],
      links: [{ url: 'https://example.org/PRIVATE_FIXTURE', label: 'PRIVATE_FIXTURE' }] }),
  ]
  const privateView = phoneActivity({ ...turn, activity, privateResult: true })
  assert.doesNotMatch(JSON.stringify(privateView), /PRIVATE_FIXTURE|example\.org/)
  assert.equal(incompleteTask(turn, activity), false)
  const paused = traceGroups(privateView.rows, zh, true)
  assert.ok(paused.groups.every(group => !group.running))
  assert.equal(paused.groups[2].items[0].outcome, '已暂停')
  assert.equal(traceGroups(privateView.rows, en).groups[2].running, true)
})

test('a verified search field, search submission, page header and matched post have separate meanings', () => {
  const terms = ['Ardia update']
  const typed = event('type', { target: 'X', queries: terms })
  const submitted = event('search', { target: 'X', state: 'sent', queries: terms })
  const found = event('search', { target: 'X', queries: terms })
  const history = event('search', { target: 'GitHub Releases', count: 4 })
  const unknown = event('tap', { state: 'sent', reason: 'unverified' })
  const rows = trace([typed, submitted, found, history, unknown]).groups.flatMap(group => group.items)
  assert.equal(rows[0].outcome, '已填入搜索词')
  assert.equal(rows[1].outcome, '已提交搜索')
  assert.match(rows[1].title, /X/)
  assert.equal(rows[2].outcome, '已看到搜索结果页')
  assert.doesNotMatch(rows[2].outcome, /核实|完成/)
  assert.match(rows[3].title, /GitHub 发布记录/)
  assert.equal(rows[3].outcome, '4 条结果')
  assert.equal(rows[4].outcome, '已请求，结果待核对')
  assert.deepEqual(phoneActivity({ ...turn, activity: [typed, { ...typed, queries: ['Ardia'] }] })
    .rows.map(row => row.index), [0, 1])
})

import assert from 'node:assert/strict'
import test from 'node:test'
import type { Host, Notice, TaskRun } from '../core/types'
import {
  arrangeHomeChats,
  arrangePreview,
  countPending,
  countTabAttention,
  decisionSource,
  feed,
  formatRunStatus,
  formatTrigger,
  homeChatOrder,
  homeChats,
  isBotWorking,
  previewOrder,
  recentResults,
  resultHeading,
  runExcerpt,
  runOutcome,
  runTone,
} from './feed'

function event(at: number, kind: Notice['kind'] = 'completed', conversationId = 'chat'): Notice {
  return {
    id: String(at),
    title: 'Daily report',
    conversationId,
    createdAt: at,
    read: at % 2 === 0,
    kind,
    runId: 'run-' + at,
    messageId: 'message-' + at,
  }
}

function computer(key: string, notices: Notice[]): Host {
  return {
    key,
    environmentId: key,
    label: 'Laptop',
    machine: 'laptop',
    os: 'macOS',
    kind: 'direct',
    base: 'https://localhost',
    status: 'online',
    full: true,
    writable: true,
    canStop: true,
    capabilities: {},
    unread: 0,
    notificationsEnabled: false,
    projects: [],
    sets: [],
    bots: [],
    tasks: [],
    pending: [],
    chats: {},
    drafts: {},
    uploads: {},
    deliveries: [],
    threads: [{ id: 'chat', title: 'Daily report', createdAt: 1, updatedAt: 10 }],
    notices,
  }
}

test('Home groups adjacent successes only and retains every original deep-link target', () => {
  const data = feed([
    computer('a', [event(2), event(1), event(8), event(7), event(4, 'failed'), event(3, 'interrupted')]),
    computer('b', [event(6), event(5, 'completed', 'another')]),
  ])
  const groups = recentResults(data, 20)
  assert.deepEqual(
    groups.map((g) => [g.latest.time, g.earlier.length, g.unread]),
    [
      [8, 1, 1],
      [6, 0, 0],
      [5, 0, 1],
      [4, 0, 0],
      [3, 0, 1],
      [2, 1, 1],
    ],
  )
  assert.deepEqual(
    groups.flatMap((g) => [g.latest, ...g.earlier]),
    data.results,
  )
  assert.deepEqual(data.results, data.inbox)
  assert.equal(groups[0].earlier[0].notice?.messageId, 'message-7')
  assert.equal(groups[0].earlier[0].notice?.runId, 'run-7')
  assert.equal(recentResults(data).length, 5)
  assert.equal(data.results.length, 8)
})

test('questions, approvals and live changes break success groups even while the list is held', () => {
  const base = computer('a', [event(8), event(5), event(2)])
  const order = previewOrder(feed([base]))
  const next = feed([{ ...base, notices: [...base.notices, event(7, 'approval'), event(3, 'question')] }])
  assert.equal(recentResults(next).length, 3)
  const failed = feed([{ ...base, notices: [...base.notices, event(7, 'failed')] }])
  const held = arrangePreview(failed, order)
  assert.equal(held.changed, true)
  assert.deepEqual(
    recentResults(held.data).map((g) => g.latest.time),
    [8, 5],
  )
  assert.deepEqual(
    recentResults(failed).map((g) => g.latest.time),
    [8, 7, 5],
  )
  assert.deepEqual(recentResults(arrangePreview(feed([{ ...base, status: 'revoked' }]), order).data), [])
})

test('the preview cap counts groups, not records, so a long success streak does not bury a failure', () => {
  const host = computer('a', [event(1, 'failed'), ...Array.from({ length: 100 }, (_, i) => event(i + 2))])
  const data = feed([host])
  const groups = recentResults(data)
  assert.equal(groups.length, 2)
  assert.equal(groups[0].earlier.length, 99)
  assert.equal(groups[1].latest.notice?.kind, 'failed')
  assert.equal(data.inbox.length, 101)
})

test('result titles use the original notice, replace a bare status and avoid repeating completion', () => {
  assert.deepEqual(resultHeading(event(1), 'Old thread'), { title: 'Daily report', hasStatus: false })
  assert.deepEqual(resultHeading({ ...event(1), title: '已完成' }, '日报'), {
    title: '日报',
    hasStatus: false,
  })
  assert.deepEqual(resultHeading({ ...event(1), title: '日报 · 已完成' }, '日报'), {
    title: '日报 · 已完成',
    hasStatus: true,
  })
  assert.equal(resultHeading({ ...event(1, 'failed'), title: '日报 · 已完成' }, '日报').hasStatus, false)
})

test('large type keeps the required device name and suppresses redundant question or owner text', () => {
  assert.equal(decisionSource('继续吗？', '继续吗？', '日报', 'Mac B', true), 'Mac B')
  assert.equal(decisionSource('继续吗？', '继续吗？', '日报', 'Mac B', false), '日报 · Mac B')
  assert.equal(decisionSource('是否 继续', '是否\n继续', '是否 继续', undefined, true), '')
  assert.equal(decisionSource('继续吗？', '项目 / 每日 / 一份很长的日报', '日报', undefined, true), '日报')
  assert.equal(decisionSource('继续吗？', 'Mac B', 'Mac B', 'Mac B', false), 'Mac B')
})

test('known run labels and triggers are localized while unsupported codes and custom names survive', () => {
  assert.equal(formatRunStatus('Succeeded', true), '成功')
  assert.equal(formatRunStatus('in-progress', false), 'In progress')
  assert.equal(formatRunStatus('needs_you', true), '待答复')
  assert.equal(runTone('succeeded'), 'success')
  assert.equal(runTone('failed'), 'danger')
  assert.equal(runTone('in progress'), 'accent')
  for (const value of ['not_completed', 'constructor', 'future_state']) {
    assert.equal(runTone(value), 'muted')
    assert.equal(formatRunStatus(value, true), value)
  }
  assert.equal(formatTrigger('manual', true), '手动触发')
  assert.equal(formatTrigger('trigger.manual', false), 'Manual')
  assert.equal(formatTrigger('fileWatch', true), '文件变更')
  assert.equal(formatTrigger('每周 1, 3 08:30', false), 'Weekly 1, 3 08:30')
  assert.equal(formatTrigger('每 15 分钟', false), 'Every 15 min')
  assert.equal(formatTrigger('每 120 分钟', false), 'Every 2 hr')
  assert.equal(formatTrigger('每 120 分钟', true), '每 2 小时')
  assert.equal(formatTrigger('每 1440 分钟', false), 'Every 1 day')
  assert.equal(formatTrigger('每 10080 分钟', false), 'Every 7 days')
  assert.equal(formatTrigger('每 10080 分钟', true), '每 7 天')
  assert.equal(runTone('needs_you'), 'warning')
  assert.equal(runTone('waiting_for_input'), 'warning')
  assert.equal(formatTrigger('检查一次文件变更', false), '检查一次文件变更')
  assert.equal(formatTrigger('custom.trigger', true), 'custom.trigger')
})

test('run details surface actual failures and host output without inventing delivery or a node result', () => {
  const run: TaskRun = {
    id: 'one',
    status: 'succeeded',
    trigger: 'manual',
    steps: [{ name: 'Precheck', status: 'success', error: 'stderr note', output: 'internal' }],
  }
  assert.deepEqual(runOutcome(run), { failures: 0, error: undefined, output: undefined })
  run.steps!.push({ name: 'Publish', status: 'failed', error: 'Bad input' })
  run.status = 'failed'
  assert.deepEqual(runOutcome(run), { failures: 1, error: 'Bad input', output: undefined })
  run.error = 'Publish failed'
  run.output = 'Partial report'
  assert.deepEqual(runOutcome(run), { failures: 1, error: 'Publish failed', output: 'Partial report' })
  run.output = '   example()\n'
  assert.equal(runOutcome(run).output, run.output)
})

test('large run-history excerpts keep errors first and do not split a supplementary character', () => {
  const run = {
    id: 'r',
    trigger: 'manual',
    status: 'failed',
    error: 'A\n  B',
    output: '字'.repeat(31) + '🧩结论',
  }
  assert.equal(runExcerpt(run, true), 'A B')
  run.error = ''
  assert.equal(runExcerpt(run, true), '字'.repeat(31) + '…')
  assert.equal(runExcerpt(run, false), run.output)
})

test('countTabAttention splits dock badges cleanly between non-bot chats and Bots', () => {
  const host: Host = {
    ...computer('a', []),
    bots: [
      { id: 'bot-1', name: 'SRE Bot', homeConversationId: 'bot-home-1', updatedAt: 50, needsYouCount: 2 },
      { id: 'bot-2', name: 'CI Bot', homeConversationId: 'bot-home-2', updatedAt: 40, needsYouCount: 1 },
    ],
    threads: [
      { id: 'chat-1', title: 'Normal Chat', createdAt: 1, updatedAt: 10 },
      { id: 'bot-topic-1', title: 'Bot Topic', botId: 'bot-1', createdAt: 1, updatedAt: 20 },
    ],
    pending: [
      { interactionId: 'i-chat', kind: 'input', conversationId: 'chat-1', runId: 'r1', createdAt: 100 },
      { interactionId: 'i-chat', kind: 'input', conversationId: 'chat-1', runId: 'r1', createdAt: 100 },
      { interactionId: 'i-bot-home', kind: 'approval', conversationId: 'bot-home-2', runId: 'r2', createdAt: 110 },
      { interactionId: 'i-bot-topic', kind: 'input', conversationId: 'bot-topic-1', runId: 'r3', createdAt: 120 },
    ],
  }
  const authHost: Host = { ...computer('b', []), status: 'approval' }
  assert.deepEqual(countTabAttention([host]), { chats: 1, bots: 5 })
  assert.equal(countPending([host]), 6)
  assert.deepEqual(countTabAttention([host, authHost]), { chats: 2, bots: 5 })
  assert.equal(countPending([host, authHost]), 7)
})

test('homeChats excludes Bots, deduplicates notices onto single rows, groups cleanly, and does not cap at 12', () => {
  const manyThreads = Array.from({ length: 18 }, (_, i) => ({
    id: `t-${i}`,
    title: `Thread ${i}`,
    createdAt: 100 + i,
    updatedAt: 1000 + i * 10,
    pinned: i === 2,
    archived: i === 3,
  }))
  const host: Host = {
    ...computer('h1', [
      event(1000, 'failed', 't-0'),
      event(900, 'completed', 't-0'),
      event(1010, 'completed', 't-1'),
      event(990, 'failed', 't-1'),
      event(2000, 'failed', 'bot-home'),
    ]),
    bots: [{ id: 'b1', name: 'Bot One', homeConversationId: 'bot-home', updatedAt: 5000, needsYouCount: 1 }],
    threads: [
      ...manyThreads,
      { id: 'bot-home', title: 'Bot Home', createdAt: 1, updatedAt: 5000 },
      { id: 'bot-sub', title: 'Bot Sub', botId: 'b1', createdAt: 1, updatedAt: 5001 },
      { id: 't-pending', title: 'Needs Reply Chat', createdAt: 1, updatedAt: 2000 },
    ],
    pending: [
      { interactionId: 'p1', kind: 'input', conversationId: 't-pending', runId: 'r1', createdAt: 2100 },
      { interactionId: 'p-bot', kind: 'input', conversationId: 'bot-home', runId: 'r2', createdAt: 2200 },
    ],
  }

  const data = homeChats([host])
  assert.equal(data.deviceAlerts.length, 0)
  assert.deepEqual(
    data.needsReply.map((e) => e.conversationId),
    ['t-pending'],
  )
  assert.deepEqual(
    data.pinned.map((e) => e.conversationId),
    ['t-2'],
  )
  // 18 threads minus t-2 (pinned) and t-3 (archived) = 16 recent non-bot threads, no cap at 12.
  assert.equal(data.recent.length, 16)
  // Bot threads are completely absent from Chats.
  const allIds = [...data.needsReply, ...data.pinned, ...data.recent].map((e) => e.conversationId)
  assert.equal(allIds.includes('bot-home'), false)
  assert.equal(allIds.includes('bot-sub'), false)
  assert.equal(allIds.includes('t-3'), false)
  // t-0 had latest notice failed; t-1 had a newer completed notice so failed is false.
  const t0 = data.recent.find((e) => e.conversationId === 't-0')!
  const t1 = data.recent.find((e) => e.conversationId === 't-1')!
  assert.equal(t0.failed, true)
  assert.equal(t1.failed, false)

  // Scroll hold retains order until released while updating live fields and removing gone items.
  const held = homeChatOrder(data)
  const updated = homeChats([{ ...host, pending: [] }])
  const arranged = arrangeHomeChats(updated, held)
  assert.equal(arranged.changed, true)
  assert.deepEqual(arranged.data.needsReply, [])
})

test('isBotWorking stays true even when needsYouCount > 0 and respects runningCount, runningThread, and paused', () => {
  assert.equal(isBotWorking({ runningCount: 1, paused: false }, undefined), true)
  assert.equal(isBotWorking({ runningCount: 0, paused: false }, { status: 'running' }), true)
  assert.equal(isBotWorking({ runningCount: 0, paused: false }, { status: 'idle' }), false)
  assert.equal(isBotWorking({ runningCount: 2, paused: true }, { status: 'running' }), false)

  // Bot with BOTH needsYouCount: 1 AND runningCount: 1 preserves runningCount in feed and evaluates working = true.
  const host: Host = {
    ...computer('h1', []),
    bots: [
      {
        id: 'bot-radar',
        name: '产品增长与竞品雷达',
        homeConversationId: 'bot-home',
        updatedAt: 5000,
        needsYouCount: 1,
        runningCount: 1,
      },
    ],
    threads: [{ id: 'bot-home', title: '产品增长与竞品雷达', botId: 'bot-radar', status: 'running', createdAt: 1, updatedAt: 5000 }],
  }
  const entry = feed([host]).bots[0]!
  assert.equal(entry.items, 1)
  assert.equal(entry.bot?.runningCount, 1)
  assert.equal(isBotWorking(entry.bot!, host.threads[0]), true)
})

test('runExcerpt unwraps artifact links and markdown cleanly', () => {
  const run: TaskRun = {
    id: 'art-1',
    status: 'completed',
    trigger: 'schedule',
    output: '三项巡检正常，报告见 [inspections.md](artifact:art_9a8b7c) 与 **汇总表**',
  }
  assert.equal(runExcerpt(run, false), '三项巡检正常，报告见 inspections.md 与 汇总表')
})

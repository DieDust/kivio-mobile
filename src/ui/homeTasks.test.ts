import assert from 'node:assert/strict'
import test from 'node:test'
import type { Host, Notice, TaskRun } from '../core/types'
import {
  arrangePreview,
  decisionSource,
  feed,
  formatRunStatus,
  formatTrigger,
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

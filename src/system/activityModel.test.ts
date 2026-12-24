import test from 'node:test'
import assert from 'node:assert/strict'
import type { Host } from '../core/types'
import { buildActivitySnapshot, runningChatPhaseSignature, shortcutSyncTime } from './activityModel'

function makeHost(partial: Partial<Host> = {}): Host {
  return {
    key: 'mac-1',
    environmentId: 'env-1',
    label: 'MacBook Pro',
    machine: 'MacBook Pro',
    os: 'macOS',
    kind: 'link',
    base: 'https://kivio-desktop.xyz',
    status: 'online',
    full: true,
    writable: true,
    canStop: true,
    capabilities: {},
    unread: 0,
    notificationsEnabled: true,
    inboxReady: true,
    lastSync: 1_700_000_000_000,
    projects: [{ id: 'p1', name: 'kivio-mobile' }],
    sets: [],
    bots: [{ id: 'b1', name: '前端设计师', updatedAt: 1_700_000_000_000 }],
    threads: [],
    tasks: [],
    notices: [],
    pending: [],
    chats: {},
    drafts: {},
    uploads: {},
    deliveries: [],
    ...partial,
  }
}

test('buildActivitySnapshot prioritizes approvals/inputs over running work and deduplicates by thread', () => {
  const now = 1_700_000_120_000
  const host = makeHost({
    threads: [
      { id: 'c1', title: '修复灵动岛布局', projectId: 'p1', status: 'running', updatedAt: now - 30_000, createdAt: now - 60_000 },
      { id: 'c2', title: '性能优化排查', projectId: 'p1', status: 'running', updatedAt: now - 90_000, createdAt: now - 120_000 },
    ],
    pending: [
      {
        conversationId: 'c1',
        interactionId: 'int-1',
        runId: 'run-1',
        kind: 'approval',
        createdAt: now - 10_000,
        title: 'Run shell command',
      },
    ],
    chats: {
      c2: {
        id: 'c2',
        title: '性能优化排查',
        hasMore: false,
        revision: 1,
        updatedAt: now - 90_000,
        subagents: [],
        runId: 'run-2',
        messages: [
          {
            id: 'm1',
            role: 'assistant',
            content: '',
            createdAt: now - 85_000,
            streaming: true,
            tools: [{ id: 't1', name: 'read_file', status: 'running' }],
          },
        ],
      },
    },
  })

  const snap = buildActivitySnapshot([host], true, false, now)
  assert.ok(snap)
  assert.equal(snap.active, true)
  assert.equal(snap.payload.activeCount, 2)
  assert.equal(snap.payload.summary, '2 个进行中')
  assert.equal(snap.payload.attention, '1 项待处理')
  assert.equal(snap.payload.compactLabel, '审批')
  assert.equal(snap.target?.conversationId, 'c1')
  assert.equal(snap.target?.interactionId, 'int-1')
  assert.equal(snap.payload.rows.length, 2)
  assert.equal(snap.payload.rows[0]?.phase, 'waiting_for_approval')
  assert.equal(snap.payload.rows[0]?.title, '修复灵动岛布局')
  assert.equal(snap.payload.rows[0]?.context, 'kivio-mobile')
  assert.equal(snap.payload.rows[0]?.status, '待审批')
  assert.equal(snap.payload.rows[1]?.phase, 'running')
  assert.equal(snap.payload.rows[1]?.status, '执行工具')
  assert.equal(snap.payload.startedAt, Math.floor((now - 90_000) / 1000))
})

test('buildActivitySnapshot formats quiet working, idle, and English labels cleanly', () => {
  const now = 1_700_000_120_000
  const working = buildActivitySnapshot(
    [
      makeHost({
        threads: [
          { id: 'c1', title: 'Refactor composer', projectId: 'p1', status: 'running', updatedAt: now - 15_000, createdAt: now - 20_000 },
        ],
      }),
    ],
    false,
    false,
    now,
  )
  assert.ok(working)
  assert.equal(working.payload.summary, '1 active')
  assert.equal(working.payload.attention, '')
  assert.equal(working.payload.compactLabel, '1')
  assert.equal(working.payload.rows[0]?.status, 'Working')

  const idle = buildActivitySnapshot([makeHost()], true, true, now)
  assert.ok(idle)
  assert.equal(idle.active, false)
  assert.equal(idle.payload.activeCount, 0)
  assert.equal(idle.payload.summary, '打开 Kivio')
  assert.equal(idle.payload.rows.length, 0)
})

test('runningChatPhaseSignature ignores text_delta content growth but catches tool/compaction changes', () => {
  const baseHost = makeHost({
    threads: [{ id: 'c1', title: 'Chat', status: 'running', updatedAt: 1, createdAt: 1 }],
    chats: {
      c1: {
        id: 'c1',
        title: 'Chat',
        hasMore: false,
        revision: 1,
        updatedAt: 1,
        subagents: [],
        messages: [{ id: 'm1', role: 'assistant', content: 'Hello', createdAt: 1, streaming: true }],
      },
    },
  })
  const afterDelta = makeHost({
    ...baseHost,
    chats: {
      c1: {
        ...baseHost.chats.c1!,
        messages: [{ id: 'm1', role: 'assistant', content: 'Hello world more tokens', createdAt: 1, streaming: true }],
      },
    },
  })
  const afterTool = makeHost({
    ...baseHost,
    chats: {
      c1: {
        ...baseHost.chats.c1!,
        messages: [
          {
            id: 'm1',
            role: 'assistant',
            content: 'Hello',
            createdAt: 1,
            streaming: true,
            tools: [{ id: 't1', name: 'grep_search', status: 'running' }],
          },
        ],
      },
    },
  })

  assert.equal(runningChatPhaseSignature(baseHost), runningChatPhaseSignature(afterDelta))
  assert.notEqual(runningChatPhaseSignature(baseHost), runningChatPhaseSignature(afterTool))
})

test('Shortcuts counts use actual sync times, never the wall clock time when a widget repaints', () => {
  const h = makeHost()
  const other = makeHost({ key: 'win', lastSync: h.lastSync! - 98_000 })
  assert.equal(shortcutSyncTime([h, other]), other.lastSync)
  assert.equal(shortcutSyncTime([h, { ...other, status: 'revoked' }]), h.lastSync)
  assert.equal(shortcutSyncTime([]), undefined)
  for (const change of [
    { inboxReady: false },
    { lastSync: undefined },
    { lastSync: NaN },
    { status: 'offline' as const },
    { status: 'connecting' as const },
  ]) {
    assert.equal(shortcutSyncTime([h, { ...other, ...change }]), undefined)
  }
})

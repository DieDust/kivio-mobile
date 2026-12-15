import test from 'node:test'
import assert from 'node:assert/strict'
import type { Message, Pending } from '../core/types'
import {
  SHIMMER_CYCLE_MS,
  SHIMMER_SWEEP_MS,
  StreamPacer,
  deriveTurnActivity,
  friendlyToolLabel,
  isToolActive,
  safeTextPrefix,
  shimmerProgressAt,
  shouldLoadOlderHistory,
} from './streamMotion'

const zh = (z: string, _e: string) => z
const en = (_z: string, e: string) => e

function msg(partial: Partial<Message> & Pick<Message, 'id' | 'role'>): Message {
  return {
    content: '',
    createdAt: 1_700_000_000_000,
    ...partial,
  }
}

test('safeTextPrefix never splits UTF-16 surrogate pairs', () => {
  // '🚀' is 2 UTF-16 code units (0xD83D 0xDE80)
  const text = 'Hi🚀世界'
  assert.equal(safeTextPrefix(text, 0), '')
  assert.equal(safeTextPrefix(text, 2), 'Hi')
  // Cutting at 3 would land between high and low surrogate -> backs off to 2
  assert.equal(safeTextPrefix(text, 3), 'Hi')
  assert.equal(safeTextPrefix(text, 4), 'Hi🚀')
  assert.equal(safeTextPrefix(text, 5), 'Hi🚀世')
  assert.equal(safeTextPrefix(text, 99), text)
})

test('StreamPacer smooths burst arrivals and catches up within maxLag', () => {
  const pacer = new StreamPacer(0, { maxLagSeconds: 0.35, minCharsPerSecond: 40 })
  const burst = 'A'.repeat(200)

  // First 32ms tick should reveal a smooth partial prefix, not dump all 200 chars at once
  const first = pacer.advance(burst, 0.032)
  assert.ok(first.length > 0 && first.length < burst.length, `expected partial slice, got ${first.length}`)
  assert.equal(pacer.caughtUp(burst), false)

  // After ~35 ticks (~1.1s), exponential catch-up + minRate finishes the entire burst smoothly
  let out = first
  for (let i = 0; i < 36; i++) {
    out = pacer.advance(burst, 0.032)
  }
  assert.equal(out, burst)
  assert.equal(pacer.caughtUp(burst), true)
})

test('StreamPacer supports mid-stream initialLength without replaying old buffer', () => {
  const initial = '已生成的历史流式内容'.repeat(20)
  const pacer = new StreamPacer(initial.length)
  assert.equal(pacer.caughtUp(initial), true)
  assert.equal(pacer.advance(initial, 0.032), initial)

  const extended = initial + '新增的一段流式回复内容在这里逐步展开'
  const stepped = pacer.advance(extended, 0.032)
  assert.ok(stepped.length >= initial.length)
  assert.ok(stepped.length < extended.length)
})

test('StreamPacer snaps immediately on shortened replacement and flush', () => {
  const pacer = new StreamPacer(0)
  pacer.flush('Hello world, long streaming reply')
  assert.equal(pacer.advance('Short', 0.032), 'Short')
  assert.equal(pacer.caughtUp('Short'), true)

  pacer.reset(0)
  assert.equal(pacer.caughtUp('abc'), false)
  assert.equal(pacer.flush('abc'), 'abc')
  assert.equal(pacer.caughtUp('abc'), true)
})

test('shimmerProgressAt follows sweep and pause cadence cleanly', () => {
  assert.equal(shimmerProgressAt(0), 0)
  const mid = shimmerProgressAt(SHIMMER_SWEEP_MS / 2)
  assert.ok(mid > 0 && mid < 1)
  assert.equal(shimmerProgressAt(SHIMMER_SWEEP_MS + 10), -1)
  assert.equal(shimmerProgressAt(SHIMMER_CYCLE_MS), 0)
})

test('isToolActive and friendlyToolLabel classify known and MCP tools cleanly', () => {
  assert.equal(isToolActive({ id: '1', name: 'read_file', status: 'running' }), true)
  assert.equal(isToolActive({ id: '2', name: 'read_file', status: 'in_progress' }), true)
  assert.equal(isToolActive({ id: '3', name: 'read_file', status: 'completed' }), false)
  assert.equal(isToolActive({ id: '4', name: 'read_file', status: 'running', error: 'boom' }), false)

  assert.equal(friendlyToolLabel('read_file', zh).zhVerb, '正在读取文件')
  assert.equal(friendlyToolLabel('mcp__github__grep_search', en).enVerb, 'Searching code')
  assert.equal(friendlyToolLabel('mcp__upseller__get_manual_order_list', zh).known, false)
  assert.equal(friendlyToolLabel('mcp__upseller__get_manual_order_list', zh).zhVerb, '正在运行 get manual order list')
})

test('deriveTurnActivity resolves priority phases and needsHeaderIndicator accurately', () => {
  // 1. Idle
  const idle = deriveTurnActivity({ messages: [], pending: [], t: zh })
  assert.equal(idle.phase, 'idle')
  assert.equal(idle.needsHeaderIndicator, false)

  // 2. Active runId before streaming message exists -> needsHeaderIndicator = true
  const preStream = deriveTurnActivity({ runId: 'r1', messages: [msg({ id: 'u1', role: 'user', content: 'hi' })], pending: [], t: zh })
  assert.equal(preStream.phase, 'thinking')
  assert.equal(preStream.label, '正在思考')
  assert.equal(preStream.needsHeaderIndicator, true)

  // 3. Active streaming message with empty content -> MessageRow owns indicator, so needsHeaderIndicator = false
  const emptyStream = deriveTurnActivity({
    runId: 'r1',
    messages: [msg({ id: 'a1', role: 'assistant', streaming: true, content: '' })],
    pending: [],
    t: zh,
  })
  assert.equal(emptyStream.phase, 'thinking')
  assert.equal(emptyStream.needsHeaderIndicator, false)

  // 4. Active tool execution
  const withTools = deriveTurnActivity({
    runId: 'r1',
    messages: [
      msg({
        id: 'a1',
        role: 'assistant',
        streaming: true,
        tools: [
          { id: 't1', name: 'list_dir', status: 'completed' },
          { id: 't2', name: 'read_file', status: 'running' },
        ],
      }),
    ],
    pending: [],
    t: zh,
  })
  assert.equal(withTools.phase, 'tool')
  assert.equal(withTools.label, '正在读取文件')
  assert.equal(withTools.activeToolCount, 1)
  assert.equal(withTools.totalToolCount, 2)

  // 5. Tools completed, awaiting final text synthesis
  const postTool = deriveTurnActivity({
    runId: 'r1',
    messages: [
      msg({
        id: 'a1',
        role: 'assistant',
        streaming: true,
        tools: [{ id: 't1', name: 'read_file', status: 'completed' }],
      }),
    ],
    pending: [],
    t: zh,
  })
  assert.equal(postTool.phase, 'thinking')
  assert.equal(postTool.label, '正在整理回复')

  // 6. Writing text
  const writing = deriveTurnActivity({
    runId: 'r1',
    messages: [msg({ id: 'a1', role: 'assistant', streaming: true, content: '已查到问题原因' })],
    pending: [],
    t: zh,
  })
  assert.equal(writing.phase, 'writing')
  assert.equal(writing.label, '正在回复')

  // 7. Approval / question / stopping priority
  const approvalPending: Pending[] = [
    { conversationId: 'c1', interactionId: 'i1', runId: 'r1', kind: 'approval', createdAt: 1 },
  ]
  const approval = deriveTurnActivity({ runId: 'r1', messages: [], pending: approvalPending, t: zh })
  assert.equal(approval.phase, 'approval')
  assert.equal(approval.needsHeaderIndicator, false)

  const stopping = deriveTurnActivity({ runId: 'r1', messages: [], pending: approvalPending, stopping: true, t: zh })
  assert.equal(stopping.phase, 'stopping')
})

test('shouldLoadOlderHistory guards cold opens, short lists, offline, and triggers near older edge', () => {
  // Cold open at bottom (offset = 0): do not auto-fetch even if list barely overflows
  assert.equal(
    shouldLoadOlderHistory({
      offset: 0,
      contentHeight: 900,
      viewportHeight: 800,
      hasMore: true,
      loading: false,
      online: true,
    }),
    false,
  )

  // Scrolled up near older edge (distance = 2200 - (1100 + 800) = 300 <= 600)
  assert.equal(
    shouldLoadOlderHistory({
      offset: 1100,
      contentHeight: 2200,
      viewportHeight: 800,
      hasMore: true,
      loading: false,
      online: true,
    }),
    true,
  )

  // Far from older edge (distance = 2200 - (400 + 800) = 1000 > 600)
  assert.equal(
    shouldLoadOlderHistory({
      offset: 400,
      contentHeight: 2200,
      viewportHeight: 800,
      hasMore: true,
      loading: false,
      online: true,
    }),
    false,
  )

  // Guards: offline / loading / no more / short content
  assert.equal(
    shouldLoadOlderHistory({ offset: 1100, contentHeight: 2200, viewportHeight: 800, hasMore: false, loading: false, online: true }),
    false,
  )
  assert.equal(
    shouldLoadOlderHistory({ offset: 1100, contentHeight: 2200, viewportHeight: 800, hasMore: true, loading: true, online: true }),
    false,
  )
  assert.equal(
    shouldLoadOlderHistory({ offset: 1100, contentHeight: 2200, viewportHeight: 800, hasMore: true, loading: false, online: false }),
    false,
  )
  assert.equal(
    shouldLoadOlderHistory({ offset: 50, contentHeight: 600, viewportHeight: 800, hasMore: true, loading: false, online: true }),
    false,
  )
})

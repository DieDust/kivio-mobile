import assert from 'node:assert/strict'
import test from 'node:test'
import type { Host, Message, Pending } from '../core/types'
import { currentApproval, choiceBounds } from './answerHints'
import { composeState, localCompletion } from './composition'
import { bookmarkAt, bookmarkOffset, phoneReadingStart, readingHistory, readingPositions } from './timeline'

test('reading history remains stable across bounce and line-wrap jitter', () => {
  let history = false
  const sequence = [-32, 0, 60, 105, 130, 110, 96, 55, 45, 65, 49, 0]
  assert.deepEqual(
    sequence.map((y) => (history = readingHistory(y, history))),
    [false, false, false, false, true, true, true, true, false, false, false, false],
  )
})

test('inverted message bookmark survives history pagination, long streamed growth and keyboard resize', () => {
  const frames = new Map([
    ['latest', { y: 60, height: 1200 }],
    ['previous', { y: 1260, height: 200 }],
  ])
  const point = bookmarkAt(frames, 500, 600)!
  assert.deepEqual(point, { id: 'latest', inside: 460 })
  const position = () => bookmarkOffset(frames.get(point.id)!, point.inside, 600)
  assert.equal(position(), 500)
  frames.set('older', { y: 1460, height: 600 })
  assert.equal(position(), 500)
  frames.set('latest', { y: 60, height: 1700 })
  assert.equal(position(), 1000)
  frames.set('latest', { y: 260, height: 1700 })
  assert.equal(position(), 1200)
  assert.equal(bookmarkOffset(frames.get(point.id)!, point.inside, 300), 1350)
  assert.equal(bookmarkOffset({ y: 0, height: 80 }, point.inside, 600), 0)
  assert.equal(bookmarkAt(new Map(), 0, 600), undefined)
})

test('mobile reading restores the same line after a density change, including space between turns', () => {
  const rows = new Map([
    ['235', { y: 460, height: 250 }],
    ['234', { y: 740, height: 300 }],
  ])
  for (let y = 250; y < 760; y += 1) {
    const point = bookmarkAt(rows, y, 560, 30)!
    const frame = rows.get(point.id)!
    assert.equal(bookmarkOffset(frame, point.inside, 560), y)
    assert.equal(bookmarkOffset(frame, point.inside, 420), y + 70)
  }
  const point = { id: '234', inside: 42 }
  assert.deepEqual(phoneReadingStart(260, point), { skip: 19, point })
  assert.equal(phoneReadingStart(240, { ...point, id: '239' })?.skip, 0)
  assert.equal(phoneReadingStart(240, { ...point, id: '0' })?.skip, 233)
  assert.equal(phoneReadingStart(230, point), undefined)
  assert.equal(phoneReadingStart(240, { ...point, id: '' }), undefined)
  assert.equal(phoneReadingStart(240, { ...point, inside: NaN }), undefined)
})

test('reading history is bounded, isolated by host and cleared when returning to latest', () => {
  const positions = readingPositions()
  const point = { id: 'm1', inside: 0 }
  positions.save('A/same', point)
  assert.equal(positions.get('B/same'), undefined)
  for (let i = 0; i < 32; i++) positions.save('A/' + i, point)
  assert.equal(positions.get('A/same'), undefined)
  assert.equal(positions.get('A/31'), point)
  positions.save('A/31')
  assert.equal(positions.get('A/31'), undefined)
})

function message(content: string, role: Message['role'] = 'user'): Message {
  return { content, id: content, createdAt: 1, role }
}

test('local completion finds only a recent plain user message in the supplied chat', () => {
  const history = [message('检查一下首页'), message('检查一下部署'), message('检查一下构建', 'assistant')]
  assert.equal(localCompletion('检查一', history), '检查一下部署')
  assert.equal(localCompletion('检查', history), undefined)
  assert.equal(localCompletion('检查一下部署', history), undefined)
  assert.equal(localCompletion('检查一', []), undefined)
  assert.equal(localCompletion('检查一', [...history, ...Array(32).fill(message('other'))]), undefined)
  assert.equal(localCompletion('检查一', [{ ...history[0], attachments: [{ name: 'a' }] }]), undefined)
  assert.equal(localCompletion('检查一', [{ ...history[0], error: 'rejected' }]), undefined)
  for (const value of ['password=abc', 'token:abc', 'https://a.b', 'name@test', '123456', 'one\ntwo']) {
    assert.equal(localCompletion('Check', [message('Check ' + value)]), undefined)
  }
  assert.equal(localCompletion('[Bot', [message('[Bot 私聊]')]), undefined)
  assert.equal(localCompletion('/run', [message('/run task')]), undefined)
})

test('composer blocks only same-chat unresolved commands and signals memory-only drafts', () => {
  const host = {
    status: 'online',
    writable: true,
    pending: [],
    capabilities: {},
    chats: { c: { id: 'c' } },
    drafts: { c: '普通内容' },
    uploads: {},
    deliveries: [],
  } as unknown as Host
  const d = {
    command: 'chat_stop_run',
    state: 'unknown' as const,
    id: '1',
    createdAt: 1,
    conversationId: 'c',
  }
  host.deliveries = [d]
  assert.equal(composeState(host, 'c', 2).eligible, false)
  host.deliveries = [
    { ...d, conversationId: 'other' },
    { ...d, command: 'scheduled_task_run_now' },
  ]
  assert.equal(composeState(host, 'c', 2).eligible, true)
  host.drafts.c = 'token=private'
  assert.equal(composeState(host, 'c', 2).plain, false)
  host.status = 'offline'
  host.canQueue = true
  assert.equal(composeState(host, 'c', 2).eligible, false)
})

test('an in-progress approval never grants changed scope, another authorization or another turn', () => {
  const shown: Pending = {
    kind: 'approval',
    ownerKey: 'A',
    conversationId: 'c',
    runId: 'r',
    interactionId: 'i',
    createdAt: 0,
    title: 'tool',
    target: 'file',
    details: 'action',
  }
  const host = {
    key: 'A',
    status: 'online',
    writable: true,
    capabilities: {},
    pending: [{ ...shown }],
  } as Host
  assert.equal(currentApproval(host, shown), true)
  assert.equal(currentApproval({ ...host, status: 'offline' }, shown), false)
  assert.equal(currentApproval({ ...host, writable: false }, shown), false)
  assert.equal(currentApproval({ ...host, key: 'B' }, shown), false)
  assert.equal(currentApproval({ ...host, pending: [] }, shown), false)
  for (const key of [
    'runId',
    'conversationId',
    'interactionId',
    'kind',
    'title',
    'target',
    'details',
    'source',
    'serverId',
    'sensitivity',
    'toolCallId',
  ])
    assert.equal(currentApproval(host, { ...shown, [key]: 'changed' }), false)
  const consent = { ...shown, kind: 'consent' as const, title: undefined }
  host.pending = [consent]
  assert.equal(currentApproval(host, consent), false)
  host.capabilities.conditionalChatConsent = true
  assert.equal(currentApproval(host, consent), true)
})

test('choice hints only use non-negative integer array bounds', () => {
  const q = {
    id: 'q',
    prompt: '选择',
    options: [],
    allowMultiple: true,
    allowCustom: false,
    valueSchema: { type: 'array', minItems: 1, maxItems: 2 },
  }
  assert.deepEqual(choiceBounds(q), { min: 1, max: 2 })
  assert.deepEqual(choiceBounds({ ...q, allowMultiple: false }), {})
  assert.deepEqual(choiceBounds({ ...q, valueSchema: { type: 'array', minItems: -1, maxItems: 1.5 } }), {
    min: undefined,
    max: undefined,
  })
})

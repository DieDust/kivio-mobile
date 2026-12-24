import assert from 'node:assert/strict'
import test from 'node:test'
import type { Delivery, Message, Subagent } from '../core/types'
import {
  CLIENT_MESSAGE_ID_RE,
  beginLocalSend,
  clearLocalOutbox,
  configureClientMessageUuid,
  createClientMessageId,
  endLocalSend,
  extractDeliveryIssues,
  getLocalOutbox,
  isPausedDraft,
  hasActiveLocalSend,
  localOutboxScope,
  partitionTimelineSubagents,
  projectOptimisticTimeline,
  pruneLocalOutboxScopes,
  settleLocalSend,
  subscribeLocalOutbox,
} from './optimisticTimeline'

function msg(partial: Partial<Message> & Pick<Message, 'id' | 'role'>): Message {
  return {
    content: '',
    createdAt: 1_000,
    ...partial,
  }
}

function delivery(partial: Partial<Delivery> & Pick<Delivery, 'id' | 'state'>): Delivery {
  return {
    command: 'chat_send_message',
    conversationId: 'c1',
    createdAt: 2_000,
    ...partial,
  }
}

test('only recoverable paused text moves the review control to the composer', () => {
  const draft = delivery({ id: 'd1', state: 'paused', text: 'Check the release' })
  assert.ok(isPausedDraft(draft))
  assert.equal(isPausedDraft({ ...draft, text: '' }), false)
  assert.equal(isPausedDraft({ ...draft, state: 'rejected' }), false)
  assert.equal(isPausedDraft({ ...draft, state: 'queued' }), false)
})

test('places unmirrored optimistic user message chronologically BEFORE streaming assistant reply', () => {
  const serverMessages: Message[] = [
    msg({ id: 'u1', role: 'user', content: '你能做什么？', createdAt: 1_000 }),
    msg({ id: 'a1', role: 'assistant', content: '文档和素材…', createdAt: 1_100 }),
    msg({
      id: 'a2',
      role: 'assistant',
      content: '我先看一下本机桌面操作的用法，再截一张当前桌面给你。',
      createdAt: 2_050,
      streaming: true,
    }),
  ]

  // Stage 1: Instant local send (t = 0ms before journal disk flush)
  const fromLocal = projectOptimisticTimeline({
    serverMessages,
    deliveries: [],
    localSends: [
      {
        messageId: 'msg_u2',
        text: '截图一下桌面给我看看',
        uploads: [{ name: 'ref.png', mimeType: 'image/png', base64: 'AAAA' }],
        createdAt: 2_000,
        afterMessageId: 'a1',
      },
    ],
    conversationId: 'c1',
  })

  assert.deepEqual(
    fromLocal.invertedMessages.map((m) => m.id),
    ['a2', 'msg_u2', 'a1', 'u1'],
  )
  assert.equal(fromLocal.invertedMessages[1]?.attachments?.[0]?.name, 'ref.png')
  assert.equal(fromLocal.optimisticIds.has('msg_u2'), true)
  assert.equal(fromLocal.issuesByMessageId.size, 0)

  // Stage 2: Journal recorded `sending` delivery while `a2` is still streaming
  const fromDelivery = projectOptimisticTimeline({
    serverMessages: [
      serverMessages[0]!,
      serverMessages[1]!,
      { ...serverMessages[2]!, createdAt: 1_990, streaming: true },
    ],
    deliveries: [
      delivery({
        id: 'cmd_1',
        state: 'sending',
        messageId: 'msg_u2',
        text: '截图一下桌面给我看看',
        createdAt: 2_000,
      }),
    ],
    localSends: [
      {
        messageId: 'msg_u2',
        text: '截图一下桌面给我看看',
        uploads: [{ name: 'ref.png', mimeType: 'image/png', base64: 'AAAA' }],
        createdAt: 2_000,
        afterMessageId: 'a1',
      },
    ],
    conversationId: 'c1',
  })

  assert.deepEqual(
    fromDelivery.invertedMessages.map((m) => m.id),
    ['a2', 'msg_u2', 'a1', 'u1'],
  )
  assert.equal(fromDelivery.issuesByMessageId.size, 0)

  // Stage 3: Server mirrors `msg_u2` in `chat.messages` -> seamless in-place takeover with identical ID
  const mirrored = projectOptimisticTimeline({
    serverMessages: [
      serverMessages[0]!,
      serverMessages[1]!,
      msg({ id: 'msg_u2', role: 'user', content: '截图一下桌面给我看看', createdAt: 2_000 }),
      serverMessages[2]!,
    ],
    deliveries: [
      delivery({
        id: 'cmd_1',
        state: 'unknown',
        messageId: 'msg_u2',
        text: '截图一下桌面给我看看',
        createdAt: 2_000,
      }),
    ],
    conversationId: 'c1',
  })

  assert.deepEqual(
    mirrored.invertedMessages.map((m) => m.id),
    ['a2', 'msg_u2', 'a1', 'u1'],
  )
  assert.equal(mirrored.optimisticIds.has('msg_u2'), false)
  assert.equal(mirrored.issuesByMessageId.size, 0)
})

test('afterMessageId anchor keeps chronological order immune to PC/phone clock skew and run_completed gap', () => {
  // PC clock is 30s AHEAD of phone clock: `a1` completed at PC t=50_000, phone sends `msg_skew` at phone t=20_000!
  const scope = localOutboxScope('hostSkew', 'env1', 'c_skew')
  clearLocalOutbox(scope)
  beginLocalSend(scope, {
    messageId: 'msg_skew',
    text: '继续下一步',
    uploads: [],
    createdAt: 20_000,
    afterMessageId: 'a1',
  })
  // Even after `localSend` settles, remembered anchor keeps `unknown` delivery between `a1` and `a2`
  // even when `a2.streaming` has already flipped to `false` right before `s.open` completes!
  endLocalSend(scope, 'msg_skew')

  const projected = projectOptimisticTimeline({
    serverMessages: [
      msg({ id: 'u1', role: 'user', content: '第一步', createdAt: 49_000 }),
      msg({ id: 'a1', role: 'assistant', content: '已完成第一步', createdAt: 50_000, streaming: false }),
      msg({ id: 'a2', role: 'assistant', content: '已完成第二步', createdAt: 52_000, streaming: false }),
    ],
    deliveries: [
      delivery({
        id: 'cmd_skew',
        conversationId: 'c_skew',
        state: 'unknown',
        messageId: 'msg_skew',
        text: '继续下一步',
        createdAt: 20_000,
      }),
    ],
    conversationId: 'c_skew',
  })

  // `msg_skew` MUST stay right between `a1` and `a2` (never jumping above `a1`, never sinking below `a2`)!
  assert.deepEqual(
    projected.invertedMessages.map((m) => m.id),
    ['a2', 'msg_skew', 'a1', 'u1'],
  )
})

test('historical failed deliveries sort chronologically across user/assistant turns and respect cold-open & pagination', () => {
  const deliveries: Delivery[] = [
    delivery({
      id: 'd_old_page',
      state: 'rejected',
      messageId: 'm_old_page',
      text: 'very old failed',
      createdAt: 500,
    }),
    delivery({
      id: 'd_mid_failed',
      state: 'paused',
      messageId: 'm_mid_failed',
      text: 'mid failed',
      createdAt: 1_500,
    }),
  ]

  // 1. Cold-open before `chatLoaded`: suppresses stale historical bubbles above skeleton
  const coldOpen = projectOptimisticTimeline({
    serverMessages: [],
    deliveries,
    conversationId: 'c1',
    chatLoaded: false,
  })
  assert.equal(coldOpen.invertedMessages.length, 0)

  // 2. Loaded window with `hasMore: true` starting at t=1_000:
  //    - `m_old_page` (t=500 < 1_000) is outside window -> suppressed until paged
  //    - `m_mid_failed` (t=1_500) is placed chronologically between `a1` (1_100) and `u2` (2_000)!
  const loaded = projectOptimisticTimeline({
    serverMessages: [
      msg({ id: 'u1', role: 'user', content: 'turn 1', createdAt: 1_000 }),
      msg({ id: 'a1', role: 'assistant', content: 'reply 1', createdAt: 1_100 }),
      msg({ id: 'u2', role: 'user', content: 'turn 2', createdAt: 2_000 }),
      msg({ id: 'a2', role: 'assistant', content: 'reply 2', createdAt: 2_100 }),
    ],
    deliveries,
    conversationId: 'c1',
    chatLoaded: true,
    hasMore: true,
  })
  assert.deepEqual(
    loaded.invertedMessages.map((m) => m.id),
    ['a2', 'u2', 'm_mid_failed', 'a1', 'u1'],
  )
})

test('surfaces inline delivery issues ONLY for queued/failed and returns stable singleton empty Map', () => {
  const emptyA = extractDeliveryIssues([], 'c1')
  const emptyB = extractDeliveryIssues(
    [
      delivery({ id: 'd_sending', state: 'sending', messageId: 'm1', text: 'a' }),
      delivery({ id: 'd_unknown', state: 'unknown', messageId: 'm2', text: 'b' }),
      delivery({ id: 'd_accepted', state: 'accepted', messageId: 'm3' }),
    ],
    'c1',
  )
  assert.equal(emptyA, emptyB)
  assert.equal(emptyA.size, 0)

  const projected = projectOptimisticTimeline({
    serverMessages: [msg({ id: 'u0', role: 'user', content: 'hello', createdAt: 500 })],
    deliveries: [
      delivery({ id: 'd_sending', state: 'sending', messageId: 'm_sending', text: 'in flight', createdAt: 1_000 }),
      delivery({ id: 'd_unknown', state: 'unknown', messageId: 'm_unknown', text: 'long turn', createdAt: 1_100 }),
      delivery({ id: 'd_accepted', state: 'accepted', messageId: 'u0', createdAt: 500 }),
      delivery({ id: 'd_queued', state: 'queued', messageId: 'm_queued', text: 'offline msg', createdAt: 1_200 }),
      delivery({ id: 'd_paused', state: 'paused', messageId: 'm_paused', text: 'paused msg', createdAt: 1_300 }),
      delivery({ id: 'd_rejected', state: 'rejected', messageId: 'm_rejected', text: 'rejected msg', createdAt: 1_400 }),
      delivery({
        id: 'd_other_chat',
        conversationId: 'c_other',
        state: 'rejected',
        messageId: 'm_other',
        text: 'other chat',
        createdAt: 1_500,
      }),
    ],
    conversationId: 'c1',
  })

  assert.equal(projected.issuesByMessageId.has('m_sending'), false)
  assert.equal(projected.issuesByMessageId.has('m_unknown'), false)
  assert.equal(projected.issuesByMessageId.has('u0'), false)
  assert.equal(projected.issuesByMessageId.has('m_other'), false)

  assert.equal(projected.issuesByMessageId.get('m_queued')?.kind, 'queued')
  assert.equal(projected.issuesByMessageId.get('m_paused')?.kind, 'failed')
  assert.equal(projected.issuesByMessageId.get('m_rejected')?.kind, 'failed')
})

test('local outbox lifecycle supports settling grace, active check, and host-revocation pruning', async () => {
  const scopeA = localOutboxScope('hostA', 'env1', 'chat1')
  const scopeB = localOutboxScope('hostB', 'env2', 'chat2')
  clearLocalOutbox(scopeA)
  clearLocalOutbox(scopeB)
  let notifications = 0
  const unsub = subscribeLocalOutbox(() => {
    notifications++
  })
  try {
    const id1 = createClientMessageId()
    assert.match(id1, CLIENT_MESSAGE_ID_RE)
    assert.match(id1, /^msg_[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/)
    beginLocalSend(scopeA, { messageId: id1, text: 'hello', uploads: [], createdAt: 100 })
    assert.equal(getLocalOutbox(scopeA).length, 1)
    assert.equal(hasActiveLocalSend(getLocalOutbox(scopeA)), true)

    // `settleLocalSend` immediately drops `hasActiveLocalSend` to false while keeping bubble during short grace
    settleLocalSend(scopeA, id1, 25)
    assert.equal(getLocalOutbox(scopeA).length, 1)
    assert.equal(hasActiveLocalSend(getLocalOutbox(scopeA)), false)

    await new Promise((r) => setTimeout(r, 45))
    assert.equal(getLocalOutbox(scopeA).length, 0)

    beginLocalSend(scopeB, { messageId: 'msg_b', text: 'secret', uploads: [], createdAt: 200 })
    pruneLocalOutboxScopes(new Set(['hostA\u0000env1']))
    assert.equal(getLocalOutbox(scopeB).length, 0)
    assert.ok(notifications >= 4)
  } finally {
    unsub()
    clearLocalOutbox(scopeA)
    clearLocalOutbox(scopeB)
  }
})

test('createClientMessageId falls back to valid RFC-4122 UUID when custom generator returns non-UUID', () => {
  try {
    configureClientMessageUuid(() => 'not_a_uuid')
    const generated = createClientMessageId()
    assert.match(generated, CLIENT_MESSAGE_ID_RE)
  } finally {
    configureClientMessageUuid(undefined as unknown as () => string)
  }
})

test('partitionTimelineSubagents anchors historical completed delegations to owning assistant turn above newer user messages', () => {
  const invertedMessages: Message[] = [
    msg({ id: 'msg_123', role: 'user', content: '123', createdAt: 5_000 }),
    msg({ id: 'a_dec12', role: 'assistant', content: '需要我现在整理提交并推送到远端吗？', createdAt: 1_000 }),
    msg({ id: 'u_dec12', role: 'user', content: '提交并推送代码', createdAt: 900 }),
  ]

  const completedDelegation: Subagent = {
    id: 'task_fix_p0',
    currentTaskId: 'task_fix_p0',
    threadId: 'conv_child_1',
    parentMessageId: 'a_dec12',
    createdAt: 950,
    name: '修复 v4.0.7 审查发现的全部 P0–P3 问题',
    status: 'completed',
    cancellable: false,
  }

  const cachedLegacySettled: Subagent = {
    id: 'task_cached_legacy',
    currentTaskId: 'task_cached_legacy',
    threadId: 'conv_child_0',
    name: '旧缓存已完成子任务',
    status: 'completed',
    cancellable: false,
  }

  const result = partitionTimelineSubagents({
    subagents: [completedDelegation, cachedLegacySettled],
    invertedMessages,
    activeRunId: undefined,
  })

  // ZERO settled delegations in `headerSubagents` (so nothing ever renders visually below `123`!)
  assert.equal(result.headerSubagents.length, 0)
  assert.deepEqual(
    result.byMessageId.get('a_dec12')?.map((s) => s.id),
    ['task_fix_p0', 'task_cached_legacy'],
  )

  // While a brand-new delegated subagent is actively running before its parent message arrives, it stays visible in header
  const livePending: Subagent = {
    id: 'task_live',
    currentTaskId: 'task_live',
    threadId: 'conv_child_live',
    parentMessageId: 'a_not_synced_yet',
    name: '正在运行的新委派任务',
    status: 'running',
    cancellable: true,
  }
  const withLive = partitionTimelineSubagents({
    subagents: [completedDelegation, livePending],
    invertedMessages,
    activeRunId: 'run_live',
  })
  assert.deepEqual(
    withLive.headerSubagents.map((s) => s.id),
    ['task_live'],
  )
})

test('partitionTimelineSubagents skips <system-notice> / subagent-result-* receipts when anchoring fallback delegations', () => {
  const invertedMessages: Message[] = [
    msg({
      id: 'subagent-result-studio',
      role: 'assistant',
      content: '<system-notice>\nBackground job Studio-2 has completed.\n<task-result id="Studio" status="completed"><output>Done</output></task-result>\n</system-notice>',
      createdAt: 2_000,
    }),
    msg({ id: 'a_real', role: 'assistant', content: '已派发 Studio 核对文档。', createdAt: 1_500 }),
    msg({ id: 'u1', role: 'user', content: '检查一下文档', createdAt: 1_000 }),
  ]

  const legacyDelegation: Subagent = {
    id: 'task_studio',
    currentTaskId: 'task_studio',
    threadId: 'conv_studio',
    name: 'Studio',
    status: 'completed',
    cancellable: false,
  }

  const placed = partitionTimelineSubagents({
    subagents: [legacyDelegation],
    invertedMessages,
    activeRunId: undefined,
  })
  assert.equal(placed.headerSubagents.length, 0)
  assert.deepEqual(
    placed.byMessageId.get('a_real')?.map((s) => s.id),
    ['task_studio'],
  )
  assert.equal(placed.byMessageId.has('subagent-result-studio'), false)
})

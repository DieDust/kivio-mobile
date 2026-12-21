import assert from 'node:assert/strict'
import test from 'node:test'
import { readCache } from '../core/cache'
import { delegationProjection } from '../core/chat'
import { history as collaborationHistory } from '../core/collaboration'
import { settleCachedChat, settleCachedSubagent } from '../core/session'
import type { Chat, Host, Message, MessageSegment, Subagent } from '../core/types'
import { extractToolReceipt, partitionTurnTools } from './mcpReceipts'
import { isLiveSubagent, partitionTimelineSubagents } from './optimisticTimeline'
import {
  buildDelegationTaskIndex,
  dedupeInlineSubagentSegments,
  dedupeTurnReceipts,
  formatCollaborationPurpose,
  formatDelegationSummaryCounts,
  formatNativeSubagentStatus,
  isDelegationLive,
  isRawCollaborationPurpose,
  resolveBotAcrossHosts,
  resolveHostByEnvironmentId,
  summarizeDelegations,
} from './delegationUi'

function makeHost(partial: Partial<Host> & Pick<Host, 'key' | 'environmentId' | 'label'>): Host {
  return {
    machine: 'mac',
    os: 'macos',
    kind: 'direct',
    base: 'https://host.local',
    status: 'online',
    full: true,
    writable: true,
    canStop: true,
    capabilities: {},
    projects: [],
    sets: [],
    bots: [],
    threads: [],
    tasks: [],
    notices: [],
    unread: 0,
    notificationsEnabled: false,
    pending: [],
    chats: {},
    drafts: {},
    uploads: {},
    deliveries: [],
    ...partial,
  }
}

test('offline and cold-restored cached delegations settle cleanly without spinning or floating', () => {
  const runningDelegation: Subagent = {
    id: 'task_1',
    currentTaskId: 'task_1',
    threadId: 'conv_child_1',
    parentMessageId: 'a1',
    name: 'Audit API',
    status: 'running',
    waitingForInput: true,
    cancellable: true,
    createdAt: 1000,
    startedAt: 1100,
  }
  const completedDelegation: Subagent = {
    id: 'task_2',
    currentTaskId: 'task_2',
    threadId: 'conv_child_2',
    parentMessageId: 'a1',
    name: 'Build UI',
    status: 'completed',
    cancellable: false,
  }

  // 1. settleCachedSubagent settles in-flight status, waitingForInput, and cancellable
  const settledSub = settleCachedSubagent(runningDelegation)
  assert.equal(settledSub.status, 'unknown')
  assert.equal(settledSub.cancellable, false)
  assert.equal(settledSub.waitingForInput, false)
  assert.equal(settleCachedSubagent(completedDelegation), completedDelegation)

  // 2. settleCachedChat settles subagents alongside runId/streaming
  const chat: Chat = {
    id: 'conv_parent',
    title: 'Parent',
    messages: [{ id: 'a1', role: 'assistant', content: 'working', createdAt: 1000, streaming: true }],
    hasMore: false,
    runId: 'run_1',
    subagents: [runningDelegation, completedDelegation],
    revision: 3,
    updatedAt: 1200,
  }
  const settledChat = settleCachedChat(chat)
  assert.equal(settledChat.runId, undefined)
  assert.equal(settledChat.messages[0]?.streaming, undefined)
  assert.equal(settledChat.subagents[0]?.status, 'unknown')
  assert.equal(settledChat.subagents[0]?.cancellable, false)
  assert.equal(settledChat.subagents[0]?.waitingForInput, false)

  // 3. Even if a legacy cache still had status:'running' with cancellable:false,
  //    neither isDelegationLive nor isLiveSubagent treats it as live!
  const legacyColdDelegation: Subagent = {
    id: 'task_legacy',
    currentTaskId: 'task_legacy',
    threadId: 'conv_child_old',
    name: 'Legacy cached run',
    status: 'running',
    cancellable: false,
    waitingForInput: false,
  }
  assert.equal(isDelegationLive(legacyColdDelegation, true, false), false)
  assert.equal(isDelegationLive(legacyColdDelegation, false, true), false)
  assert.equal(isLiveSubagent(legacyColdDelegation, 'run_active', true), false)

  // 4. Going offline stops live animation & floating immediately even when cancellable:true in memory
  assert.equal(isDelegationLive(runningDelegation, true, false), true)
  assert.equal(isDelegationLive(runningDelegation, false, true), false)
  assert.equal(isLiveSubagent(runningDelegation, 'run_1', false), false)

  const msgs: Message[] = [
    { id: 'u2', role: 'user', content: 'newer', createdAt: 2000 },
    { id: 'a1', role: 'assistant', content: 'launched', createdAt: 1000 },
  ]
  const offlinePartition = partitionTimelineSubagents({
    subagents: [{ ...runningDelegation, parentMessageId: undefined }],
    invertedMessages: msgs,
    activeRunId: undefined,
    online: false,
  })
  assert.equal(offlinePartition.headerSubagents.length, 0)
  assert.equal(offlinePartition.byMessageId.get('a1')?.length, 1)

  // 5. Summary counts reflect offlineStale instead of running/waiting when offline
  const offlineSummary = summarizeDelegations([runningDelegation, completedDelegation], false, false)
  assert.equal(offlineSummary.running, 0)
  assert.equal(offlineSummary.waiting, 0)
  assert.equal(offlineSummary.offlineStale, 1)
  assert.equal(offlineSummary.completed, 1)
  assert.equal(formatDelegationSummaryCounts(offlineSummary, true), '1 已完成 · 1 离线暂存')

  const onlineSummary = summarizeDelegations([runningDelegation, completedDelegation], true, false)
  assert.equal(onlineSummary.waiting, 1)
  assert.equal(onlineSummary.completed, 1)
  assert.equal(formatDelegationSummaryCounts(onlineSummary, true), '1 等待回答 · 1 已完成')
})

test('deduplicates create_threads receipts, inline subagent segments, and decodes delegationParent + cache round-trip', () => {
  // 1. delegationProjection preserves parent metadata cleanly
  const proj = delegationProjection(
    {
      children: [
        {
          taskId: 'task_a',
          currentTaskId: 'task_a',
          threadId: 'conv_child_a',
          parentMessageId: 'a1',
          title: 'Refactor auth',
          status: 'running',
          waitingForInput: true,
          createdAt: 1700000000,
        },
      ],
      parent: {
        threadId: 'conv_parent_0',
        title: 'Main workspace',
        agentId: 'codex',
        agentName: 'Codex',
      },
    },
    'conv_self',
  )
  assert.equal(proj.children.length, 1)
  assert.equal(proj.children[0]?.waitingForInput, true)
  assert.deepEqual(proj.parent, {
    conversationId: 'conv_parent_0',
    title: 'Main workspace',
    agentId: 'codex',
    agentName: 'Codex',
  })

  // 2. readCache accepts delegationParent + extended subagent fields
  const validated = readCache(
    {
      schema: 1,
      key: 'host_1',
      environmentId: 'env_1',
      lastSync: 1700000000000,
      unread: 0,
      shell: { sequence: 1, projects: [], sets: [], bots: [], threads: [] },
      tasks: [],
      notices: [],
      pending: [],
      chats: {
        conv_self: {
          id: 'conv_self',
          title: 'Child thread',
          hasMore: false,
          revision: 2,
          updatedAt: 1700000000000,
          delegationParent: proj.parent,
          subagents: proj.children.map(settleCachedSubagent),
          messages: [],
        },
      },
    },
    'host_1',
    'env_1',
  )
  assert.equal(validated.chats.conv_self?.delegationParent?.conversationId, 'conv_parent_0')
  assert.equal(validated.chats.conv_self?.delegationParent?.title, 'Main workspace')

  // 3. Deduplication removes create_threads / kivio_thread_launch rows already covered by delegations,
  //    while preserving fork receipts, failed rows, and non-delegated launches.
  const tools: NonNullable<Message['tools']> = [
    {
      id: 'tool_create',
      name: 'mcp__kivio-server__create_threads',
      serverId: 'Kivio-server',
      status: 'completed',
      arguments: JSON.stringify({ threads: [{ title: 'Refactor auth' }, { title: 'Extra' }] }),
      structured: {
        kivioMcpResult: {
          threads: [
            { index: 0, thread_id: 'conv_child_a', id: 'task_a' },
            { index: 1, thread_id: 'conv_other', id: 'task_other' },
          ],
        },
      },
    },
    {
      id: 'tool_fork',
      name: 'mcp__kivio-server__kivio_thread_transfer',
      serverId: 'Kivio-server',
      status: 'completed',
      arguments: JSON.stringify({ action: 'fork', title: 'Forked branch' }),
      structured: { kivioMcpResult: { thread_id: 'conv_child_a' } },
    },
  ]
  const partitioned = partitionTurnTools(tools)
  assert.equal(partitioned.receipts.length, 2)
  const deduped = dedupeTurnReceipts(partitioned.receipts, proj.children)
  assert.equal(deduped.length, 2)
  assert.equal(deduped[0]?.receipt.resource, 'conversation')
  if (deduped[0]?.receipt.resource === 'conversation') {
    assert.equal(deduped[0].receipt.rows.length, 1)
    assert.equal(deduped[0].receipt.rows[0]?.kind, 'created')
    if (deduped[0].receipt.rows[0]?.kind === 'created') {
      assert.equal(deduped[0].receipt.rows[0].conversationId, 'conv_other')
    }
  }
  assert.equal(deduped[1]?.receipt.resource, 'conversation')

  // 4. InlineSubagentSegmentPill deduplication drops segments matching delegations
  //    while keeping standalone native OMP subagent segments.
  const segments: MessageSegment[] = [
    {
      id: 'seg_dup',
      kind: 'subagent',
      phase: 'tool_loop',
      order: 1,
      subagent: { agentId: 'task_a', name: 'Refactor auth', status: 'completed', parentToolCallId: 'tool_create' },
    },
    {
      id: 'seg_native',
      kind: 'subagent',
      phase: 'tool_loop',
      order: 2,
      subagent: { agentId: 'omp_researcher_1', name: 'Researcher', status: 'completed' },
    },
  ]
  const keptSegs = dedupeInlineSubagentSegments(segments, proj.children, tools)
  assert.equal(keptSegs?.length, 1)
  assert.equal(keptSegs?.[0]?.subagent?.agentId, 'omp_researcher_1')

  // 5. Task index lookup matches taskId, currentTaskId, and threadId
  const index = buildDelegationTaskIndex(proj.children)
  assert.equal(index.get('task_a')?.threadId, 'conv_child_a')
  assert.equal(index.get('conv_child_a')?.name, 'Refactor auth')
})

test('resolves cross-host Bot & environment targets, extracts outbound Bot DM body, and localizes statuses', async () => {
  const hostA = makeHost({
    key: 'host_a',
    environmentId: 'env_a',
    label: 'MacBook Pro',
    bots: [{ id: 'bot_alpha', name: 'Alpha', homeConversationId: 'conv_alpha', updatedAt: 100 }],
  })
  const hostB = makeHost({
    key: 'host_b',
    environmentId: 'env_b',
    label: 'Windows Rig',
    bots: [{ id: 'bot_beta', name: 'Beta', homeConversationId: 'conv_beta', updatedAt: 200 }],
  })
  const hosts = [hostA, hostB]

  assert.equal(resolveHostByEnvironmentId(hosts, 'env_b', hostA)?.key, 'host_b')
  assert.equal(resolveHostByEnvironmentId(hosts, 'env_a', hostA)?.key, 'host_a')
  assert.equal(resolveHostByEnvironmentId(hosts, 'env_missing', hostA), undefined)

  // Cross-host bot lookup finds Beta on Host B when viewing Host A
  const resolved = resolveBotAcrossHosts(hosts, hostA, { id: 'bot_beta', name: 'Beta' })
  assert.equal(resolved?.host.key, 'host_b')
  assert.equal(resolved?.bot.id, 'bot_beta')
  assert.equal(resolved?.conversationId, 'conv_beta')

  // Explicit environmentId prefers matching host
  const byEnv = resolveBotAcrossHosts(hosts, hostA, { name: 'Beta', environmentId: 'env_b' })
  assert.equal(byEnv?.host.key, 'host_b')

  // Localized native subagent statuses and collaboration purposes
  assert.equal(formatNativeSubagentStatus('running', true), '运行中')
  assert.equal(formatNativeSubagentStatus('idle', true), '空闲')
  assert.equal(formatNativeSubagentStatus('parked', true), '已休眠')
  assert.equal(formatNativeSubagentStatus('aborted', true), '已中止')
  assert.equal(formatNativeSubagentStatus('parked', false), 'Parked')

  assert.equal(formatCollaborationPurpose('question', true), '提问')
  assert.equal(formatCollaborationPurpose('handoff', true), '任务移交')
  assert.equal(formatCollaborationPurpose('handoff', false), 'Handoff')
  assert.equal(isRawCollaborationPurpose('question'), true)
  assert.equal(isRawCollaborationPurpose('Release checklist'), false)

  // Outbound bot_send / bot-direct-message receipts capture body & targetEnvironmentId
  const dmReceipt = extractToolReceipt({
    id: 't_dm',
    name: 'mcp__kivio-server__bot_send',
    serverId: 'Kivio-server',
    status: 'completed',
    arguments: JSON.stringify({
      action: 'send',
      to: 'Beta',
      subject: 'Deploy check',
      body: 'Please verify Windows build artifacts.',
      environment_id: 'env_b',
    }),
    structured: {
      botDirectMessage: {
        messageId: 'msg_dm_9',
        threadId: 'dm_thread_1',
        senderBotId: 'bot_alpha',
        recipientBotId: 'bot_beta',
      },
      kivioMcpResult: {
        toBotName: 'Beta',
        targetEnvironmentId: 'env_b',
      },
    },
  })
  assert.equal(dmReceipt?.resource, 'bot-direct-message')
  if (dmReceipt?.resource === 'bot-direct-message') {
    assert.equal(dmReceipt.body, 'Please verify Windows build artifacts.')
    assert.equal(dmReceipt.subject, 'Deploy check')
    assert.equal(dmReceipt.targetEnvironmentId, 'env_b')
  }

  // Cross-host collaboration history preserves purpose separately from subject and captures summary/targetConversationId
  const items = await collaborationHistory(
    async () => ({
      items: [
        {
          requestId: 'req_1',
          botId: 'bot_alpha',
          toBotId: 'bot_beta',
          environmentId: 'env_b',
          homeConversationId: 'conv_alpha',
          toHomeConversationId: 'conv_beta',
          purpose: 'handoff',
          subject: 'Build Android APK',
          summary: 'Compile x86_64 debug APK and run crash check',
          status: 'delivered',
          createdAt: 1700000000,
        },
      ],
    }),
    'bot_alpha',
  )
  assert.equal(items.length, 1)
  assert.equal(items[0]?.purpose, 'handoff')
  assert.equal(items[0]?.subject, 'Build Android APK')
  assert.equal(items[0]?.body, 'Compile x86_64 debug APK and run crash check')
  assert.equal(items[0]?.targetConversationId, 'conv_beta')
})

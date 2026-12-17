import assert from 'node:assert/strict'
import test from 'node:test'
import { readCache } from '../core/cache'
import type { Chat, Host } from '../core/types'
import {
  OFFLINE_BANNER_GRACE_MS,
  SYNC_BAR_DELAY_MS,
  applyOptimisticRuntimeToChat,
  clearAllAgentCatalogs,
  clearOptimisticRuntime,
  evaluateHostConnectionDisplay,
  getOptimisticRuntime,
  hydrateAgentCatalogFromJson,
  isTransientSyncError,
  projectHostWithLocalActivity,
  pruneAgentCatalogScopes,
  pruneOptimisticRuntimes,
  readCachedAgentCatalog,
  rememberAgentCatalog,
  serializeAgentCatalog,
  setOptimisticRuntime,
} from './localStability'
import { beginLocalSend, clearLocalOutbox, localOutboxScope, settleLocalSend } from './optimisticTimeline'

function makeHost(overrides: Partial<Host> = {}): Host {
  return {
    key: 'h1',
    environmentId: 'env1',
    label: 'MacBook Pro',
    base: 'https://mac.ts.net',
    kind: 'direct',
    machine: 'arm64',
    os: 'macos',
    status: 'online',
    full: true,
    writable: true,
    canStop: true,
    capabilities: {},
    projects: [],
    sets: [],
    threads: [
      {
        id: 'c1',
        title: 'Refactor UI',
        status: 'idle',
        createdAt: 1_000,
        updatedAt: 2_000,
        preview: 'Previous reply',
        unread: true,
      },
    ],
    bots: [],
    pending: [],
    notices: [],
    unread: 0,
    notificationsEnabled: true,
    tasks: [],
    chats: {},
    drafts: {},
    uploads: {},
    deliveries: [],
    lastSync: 10_000,
    ...overrides,
  }
}

test('evaluateHostConnectionDisplay suppresses transient wakeup sync bars, offline cards, and row reflows', () => {
  // 1. Online -> completely quiet
  assert.deepEqual(evaluateHostConnectionDisplay({ status: 'online', lastSync: 10_000 }, undefined, 20_000), {
    showSyncBar: false,
    showOfflineBanner: false,
    showRowStaleMeta: false,
    effectiveStatus: 'online',
  })

  // 2. Foreground wakeup reconnect (< 900ms) on cached host -> zero sync bar, zero offline banner, zero row stale text
  assert.deepEqual(evaluateHostConnectionDisplay({ status: 'connecting', lastSync: 10_000 }, 20_000, 20_500), {
    showSyncBar: false,
    showOfflineBanner: false,
    showRowStaleMeta: false,
    effectiveStatus: 'online',
  })

  // 3. Connecting past 900ms -> thin TopSyncBar appears, rows & online pill still steady without stale text
  assert.deepEqual(
    evaluateHostConnectionDisplay({ status: 'connecting', lastSync: 10_000 }, 20_000, 20_000 + SYNC_BAR_DELAY_MS),
    {
      showSyncBar: true,
      showOfflineBanner: false,
      showRowStaleMeta: false,
      effectiveStatus: 'online',
    },
  )

  // 3b. Connecting past 2.6s grace window -> stale metadata and connecting effectiveStatus surface
  assert.deepEqual(
    evaluateHostConnectionDisplay(
      { status: 'connecting', lastSync: 10_000 },
      20_000,
      20_000 + OFFLINE_BANNER_GRACE_MS,
    ),
    {
      showSyncBar: true,
      showOfflineBanner: false,
      showRowStaleMeta: true,
      effectiveStatus: 'connecting',
    },
  )

  // 4. Brief wakeup offline state (< 2.6s) on cached host -> no banner pop-in/out!
  assert.deepEqual(evaluateHostConnectionDisplay({ status: 'offline', lastSync: 10_000 }, 20_000, 21_200), {
    showSyncBar: false,
    showOfflineBanner: false,
    showRowStaleMeta: false,
    effectiveStatus: 'online',
  })

  // 5. Genuinely offline (>= 2.6s) -> banner and row stale timestamp surface cleanly
  assert.deepEqual(
    evaluateHostConnectionDisplay({ status: 'offline', lastSync: 10_000 }, 20_000, 20_000 + OFFLINE_BANNER_GRACE_MS),
    {
      showSyncBar: false,
      showOfflineBanner: true,
      showRowStaleMeta: true,
      effectiveStatus: 'offline',
    },
  )

  // 5b. Uncached host (no lastSync) surfaces connecting immediately
  assert.deepEqual(evaluateHostConnectionDisplay({ status: 'connecting' }, 20_000, 20_000), {
    showSyncBar: true,
    showOfflineBanner: false,
    showRowStaleMeta: true,
    effectiveStatus: 'connecting',
  })

  // 6. Actionable auth/version states always surface immediately at 0ms
  assert.deepEqual(evaluateHostConnectionDisplay({ status: 'upgrade', lastSync: 10_000 }, 20_000, 20_000), {
    showSyncBar: false,
    showOfflineBanner: true,
    showRowStaleMeta: true,
    effectiveStatus: 'upgrade',
  })
  assert.deepEqual(evaluateHostConnectionDisplay({ status: 'login', lastSync: 10_000 }, 20_000, 20_000), {
    showSyncBar: false,
    showOfflineBanner: false,
    showRowStaleMeta: true,
    effectiveStatus: 'login',
  })

  // 7. Transient sync error classification
  assert.equal(isTransientSyncError(new Error('OFFLINE')), true)
  assert.equal(isTransientSyncError(new Error('NETWORK')), true)
  assert.equal(isTransientSyncError(new Error('STALE')), true)
  assert.equal(isTransientSyncError(new Error('UNKNOWN')), true)
  assert.equal(isTransientSyncError(new Error('DENIED')), false)
  assert.equal(isTransientSyncError(new Error('UPGRADE')), false)
})

test('SWR agent catalog caches per project with host-level fallback, JSON hydration, and revocation pruning', () => {
  clearAllAgentCatalogs()
  const sample = [
    {
      id: 'codex',
      name: 'Codex',
      models: [{ id: 'gpt-5.4', name: 'GPT-5.4', providerName: 'OpenAI' }],
    },
  ]

  assert.equal(rememberAgentCatalog('h1', 'env1', 'projA', sample), true)
  // Exact match
  assert.equal(readCachedAgentCatalog('h1', 'env1', 'projA')?.[0]?.id, 'codex')
  // Host-level fallback makes opening a brand-new project on the same host 0ms instant too!
  assert.equal(readCachedAgentCatalog('h1', 'env1', 'projB')?.[0]?.id, 'codex')
  // Unchanged payload does not re-emit
  assert.equal(rememberAgentCatalog('h1', 'env1', 'projA', sample), false)

  const dumped = serializeAgentCatalog()
  clearAllAgentCatalogs()
  assert.equal(readCachedAgentCatalog('h1', 'env1', 'projA'), undefined)

  hydrateAgentCatalogFromJson(dumped)
  assert.equal(readCachedAgentCatalog('h1', 'env1', 'projA')?.[0]?.models[0]?.id, 'gpt-5.4')

  pruneAgentCatalogScopes(new Set(['otherHost\u0000otherEnv']))
  assert.equal(readCachedAgentCatalog('h1', 'env1', 'projA'), undefined)
})

test('optimistic runtime patch projects immediately onto Chat and prunes on host revocation', () => {
  const scope = localOutboxScope('h1', 'env1', 'c1')
  setOptimisticRuntime(scope, {
    agentId: 'claude-code',
    agentName: 'Claude Code',
    model: 'claude-opus-4-6',
    reasoningEffort: 'high',
    appliedAt: 5_000,
  })
  assert.equal(getOptimisticRuntime(scope)?.model, 'claude-opus-4-6')

  const baseChat: Chat = {
    id: 'c1',
    title: 'Chat',
    messages: [],
    hasMore: false,
    agent: 'Codex',
    agentId: 'codex',
    model: 'gpt-5.4',
    subagents: [],
    revision: 1,
    updatedAt: 1_000,
  }
  const projected = applyOptimisticRuntimeToChat(baseChat, getOptimisticRuntime(scope))
  assert.equal(projected?.agentId, 'claude-code')
  assert.equal(projected?.agent, 'Claude Code')
  assert.equal(projected?.model, 'claude-opus-4-6')
  assert.equal(projected?.reasoningEffort, 'high')

  pruneOptimisticRuntimes(new Set())
  assert.equal(getOptimisticRuntime(scope), undefined)
  clearOptimisticRuntime(scope)
})

test('projectHostWithLocalActivity immediately updates thread preview, order, and running status at 0ms', () => {
  const host = makeHost()
  const scope = localOutboxScope(host.key, host.environmentId, 'c1')
  clearLocalOutbox(scope)

  try {
    beginLocalSend(scope, {
      messageId: 'msg_live',
      text: '帮我立刻检查一下登录流程',
      uploads: [],
      createdAt: 9_500,
    })

    const projected = projectHostWithLocalActivity(host)
    assert.equal(projected.threads[0]?.preview, '帮我立刻检查一下登录流程')
    assert.equal(projected.threads[0]?.status, 'running')
    assert.equal(projected.threads[0]?.updatedAt, 9_500)
    assert.equal(projected.threads[0]?.unread, false)

    // Offline queued delivery updates preview & timestamp without falsely claiming `running`
    settleLocalSend(scope, 'msg_live', 10)
    clearLocalOutbox(scope)
    const offlineHost = makeHost({
      status: 'offline',
      deliveries: [
        {
          id: 'd_q',
          command: 'chat_send_message',
          conversationId: 'c1',
          state: 'queued',
          messageId: 'msg_q',
          text: '离线草稿自动待发',
          createdAt: 12_000,
        },
      ],
    })
    const offlineProjected = projectHostWithLocalActivity(offlineHost)
    assert.equal(offlineProjected.threads[0]?.preview, '离线草稿自动待发')
    assert.equal(offlineProjected.threads[0]?.status, 'idle')
    assert.equal(offlineProjected.threads[0]?.updatedAt, 12_000)
  } finally {
    clearLocalOutbox(scope)
  }
})

test('readCache accepts persisted rich conversation metadata (runtime, todos, plan, goal, contextUsage, compactions)', () => {
  const raw = {
    schema: 1,
    key: 'h1',
    environmentId: 'env1',
    lastSync: 100_000,
    unread: 0,
    shell: {
      sequence: 7,
      projects: [],
      sets: [],
      bots: [],
      threads: [],
    },
    tasks: [],
    notices: [],
    pending: [],
    chats: {
      c1: {
        id: 'c1',
        title: 'Local-like Thread',
        revision: 4,
        hasMore: false,
        updatedAt: 99_000,
        agent: 'Codex',
        agentId: 'codex',
        model: 'gpt-5.4',
        reasoningEffort: 'high',
        runtimeLocked: true,
        todos: [{ id: 't1', content: 'Verify cache', status: 'completed' }],
        plan: { mode: 'plan', status: 'approved', title: 'Plan A', plan: '## Step 1', updatedAt: 98_000 },
        goal: {
          id: 'g1',
          objective: 'Zero flicker',
          status: 'active',
          updatedAt: 98_500,
          criteria: [{ id: 'cr1', text: 'All tests pass', verified: true }],
        },
        contextUsage: { usedTokens: 42_000, contextWindowTokens: 200_000 },
        compactions: [
          {
            id: 'cmp1',
            kind: 'compaction',
            afterMessageId: 'm1',
            beforeTokens: 150_000,
            afterTokens: 35_000,
            createdAt: 97_000,
          },
        ],
        subagents: [],
        messages: [
          {
            id: 'm1',
            role: 'user',
            content: 'Hello',
            createdAt: 90_000,
            attachments: [{ name: 'screen.png', mimeType: 'image/png' }],
          },
        ],
      },
    },
  }

  const parsed = readCache(raw, 'h1', 'env1')
  assert.equal(parsed.chats.c1?.agentId, 'codex')
  assert.equal(parsed.chats.c1?.reasoningEffort, 'high')
  assert.equal(parsed.chats.c1?.runtimeLocked, true)
  assert.equal(parsed.chats.c1?.todos?.[0]?.status, 'completed')
  assert.equal(parsed.chats.c1?.plan?.title, 'Plan A')
  assert.equal(parsed.chats.c1?.goal?.criteria[0]?.verified, true)
  assert.equal(parsed.chats.c1?.contextUsage?.usedTokens, 42_000)
  assert.equal(parsed.chats.c1?.compactions?.[0]?.afterTokens, 35_000)
  assert.equal(parsed.chats.c1?.messages[0]?.attachments?.[0]?.mimeType, 'image/png')
})

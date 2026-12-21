import assert from 'node:assert/strict'
import test from 'node:test'
import { formatAgentName } from '../core/decode'
import type { Pending } from '../core/types'
import { keepAnswer, readAnswer } from './answerMemory'
import {
  TIMESTAMP_GROUP_GAP_MS,
  computeInvertedRowLayouts,
  formatEffortLabel,
  formKey,
  messageGap,
  requestHeight,
  requestKey,
  requestSelection,
  resolveBotTurnHeaderMode,
  resolveConversationBot,
  revealField,
  shortModelLabel,
  shouldShowTimestampDivider,
  toolLabel,
  toolSteps,
} from './conversationLayout'

test('new turns separate from replies and adjacent message parts with DSH Go 24/8/10 rhythm', () => {
  assert.equal(messageGap('user', 'assistant'), 24)
  assert.equal(messageGap('assistant', 'user'), 8)
  assert.equal(messageGap('assistant', 'assistant'), 10)
  assert.equal(messageGap('user', 'user'), 10)
  assert.equal(messageGap('user'), 8)
  assert.equal(messageGap('assistant'), 8)
})

test('grouped timestamp dividers appear only on session start or >= 20 minute gaps', () => {
  const base = 1_700_000_000_000
  assert.equal(shouldShowTimestampDivider(0, undefined), false)
  assert.equal(shouldShowTimestampDivider(base, undefined), true)
  assert.equal(shouldShowTimestampDivider(base + TIMESTAMP_GROUP_GAP_MS - 1, base), false)
  assert.equal(shouldShowTimestampDivider(base + TIMESTAMP_GROUP_GAP_MS, base), true)
  assert.equal(shouldShowTimestampDivider(base - 60_000, base), false)
})

test('shortModelLabel, formatEffortLabel, and formatAgentName format external CLIs and models cleanly', () => {
  assert.equal(shortModelLabel('anthropic/claude-sonnet-4-6-20250929', 'Claude Code'), 'Claude Sonnet 4.6')
  assert.equal(shortModelLabel('claude-opus-5-5', 'Claude Code'), 'Claude Opus 5.5')
  assert.equal(shortModelLabel('claude-sonnet-5-5'), 'Claude Sonnet 5.5')
  assert.equal(shortModelLabel('claude-3-5-sonnet-20241022'), 'Claude Sonnet 3.5')
  assert.equal(shortModelLabel('gemini-4-neon'), 'Gemini Neon')
  assert.equal(shortModelLabel('gemini-4-carbon'), 'Gemini Carbon')
  assert.equal(shortModelLabel('gemini-helium'), 'Gemini Helium')
  assert.equal(shortModelLabel('gemini-4-hydrogen'), 'Gemini Hydrogen')
  assert.equal(shortModelLabel('gemini-pro-orchestrator-neon'), 'Orchestrator Neon')
  assert.equal(shortModelLabel('glm-5.4'), 'GLM 5.4')
  assert.equal(shortModelLabel('deepseek-v4.1-flash'), 'DeepSeek V4.1 Flash')
  assert.equal(shortModelLabel('openai/gpt-5.4'), 'gpt-5.4')
  assert.equal(shortModelLabel(undefined, 'antigravity'), 'Antigravity')
  assert.equal(shortModelLabel(undefined, 'Codex'), 'Codex')
  assert.equal(shortModelLabel('', ''), undefined)

  assert.equal(formatEffortLabel('high'), 'High')
  assert.equal(formatEffortLabel('xhigh'), 'XHigh')
  assert.equal(formatEffortLabel('medium'), 'Medium')

  assert.equal(formatAgentName('antigravity'), 'Antigravity')
  assert.equal(formatAgentName('claude'), 'Claude Code')
  assert.equal(formatAgentName('gemini'), 'Gemini CLI')
  assert.equal(formatAgentName('opencode'), 'OpenCode')
  assert.equal(formatAgentName('grok'), 'Grok CLI')
  assert.equal(formatAgentName('kimi'), 'Kimi Code')
})

test('collapsed tools use host names and retain a late failure without exposing arguments or output', () => {
  const tools = [
    { id: '1', name: 'read_file', status: 'completed', arguments: 'private' },
    { id: '2', name: 'list_files', status: 'running' },
    { id: '3', name: 'write_file', status: 'denied', output: 'private' },
    { id: '4', name: 'check', status: 'done', error: 'private' },
  ]
  assert.deepEqual(toolSteps(tools.slice(0, 2)), {
    names: ['read_file', 'list_files'],
    failures: 0,
    more: false,
  })
  assert.deepEqual(toolSteps(tools), { names: ['write_file', 'check'], failures: 2, more: false })
  assert.equal(toolSteps([...tools, { id: '5', name: 'x', status: 'ERROR' }]).more, true)
})

test('one known tool gets a plain name, one unknown tool keeps its name, with failures explicit', () => {
  const tool = { id: 'id', name: 'ask_user', status: 'running' }
  const zh = (text: string) => text
  assert.equal(toolLabel(1, toolSteps([tool]), zh), '询问用户')
  assert.equal(toolLabel(1, toolSteps([{ ...tool, status: 'failed' }]), zh), '询问用户 · 失败')
  assert.equal(toolLabel(1, toolSteps([{ ...tool, name: 'custom_app' }]), zh), 'custom_app')
  assert.equal(
    toolLabel(1, toolSteps([tool]), (_, en) => en),
    'Ask user',
  )
})

test('large text with a 236dp pane above the keyboard leaves a visible input and pinned submit', () => {
  const height = requestHeight(236, 2, true, 48)
  assert.equal(height + 12, 236)
  assert.ok(height - 48 - 76 >= 2 * 24 + 22)
  assert.ok(requestHeight(483, 2, false, 48) <= 483 - 2 * 48 - 12)
  assert.ok(requestHeight(756, 1, false, 48) <= (756 * 2) / 3)
  assert.equal(requestHeight(0, 1, false, 44), 0)
})

test('only the normal question scroller follows the focused field on IME resize', () => {
  assert.equal(revealField(0, 108, 100, 340, 60), 198)
  assert.equal(revealField(198, 108, 100, 142, 60), 198)
  assert.equal(revealField(198, 108, 100, 94, 60), 178)
  assert.equal(revealField(8, 108, 100, 42, 60), 0)
  assert.equal(revealField(80, 108, 0, 288, 60), 80)
})

test('switch and fold preserve the chosen request without expanding a replacement for a stale request', () => {
  const keys = ['one', 'two', 'three']
  assert.deepEqual(requestSelection(keys, 'three'), { expanded: true, selected: 'three', next: 'one' })
  assert.deepEqual(requestSelection(keys, undefined, 'two'), {
    expanded: false,
    selected: 'two',
    next: 'three',
  })
  assert.deepEqual(requestSelection(['two'], 'one', 'one'), {
    expanded: false,
    selected: 'two',
    next: undefined,
  })
  assert.equal(requestSelection([]).selected, undefined)
})

function question(): Pending {
  return {
    ownerKey: 'a',
    kind: 'input',
    conversationId: 'c',
    interactionId: 'p',
    runId: 'r',
    createdAt: 5,
    questions: [
      {
        id: 'q',
        prompt: 'Test network switching?',
        options: [{ id: 'wifi', label: 'Wi-Fi only', description: null }],
        allowCustom: true,
        allowMultiple: false,
      },
    ],
  }
}

const host = { key: 'a', environmentId: 'env', writable: true, status: 'online' as const }
const draft = { answers: { q: { customText: 'Check Wi-Fi first' } }, other: new Set(['q']) }

test('local form identity survives refresh but changes with option meaning, authorization and prompt', () => {
  const p = question()
  const key = requestKey(host, p)
  const form = formKey(key, p)
  const refreshed = question()
  assert.equal(formKey(key, refreshed), form)
  refreshed.questions![0].options[0].label = 'Cellular only'
  assert.notEqual(formKey(key, refreshed), form)
  refreshed.questions![0].prompt = 'Changed'
  assert.notEqual(formKey(key, refreshed), form)
  assert.notEqual(requestKey({ ...host, environmentId: 'other' }, p), key)
  assert.notEqual(requestKey(host, { ...p, runId: 'other' }), key)
})

test('returning to the live request restores ordinary answers only until expiry or submission', () => {
  const p = question()
  const h = { ...host, pending: [p] }
  keepAnswer(h, p, draft, 0)
  assert.equal(readAnswer(h, p, 10), draft)
  assert.equal(readAnswer(h, p, 600_000), undefined)
  assert.equal(readAnswer({ ...h, environmentId: 'other' }, p, 10), undefined)
  assert.equal(readAnswer({ ...h, key: 'other' }, p, 10), undefined)
  assert.equal(readAnswer({ ...h, status: 'revoked' }, p, 10), undefined)
  assert.equal(readAnswer({ ...h, pending: [] }, p, 10), undefined)
  const replacement = question()
  assert.equal(readAnswer({ ...h, pending: [replacement] }, replacement, 10), undefined)
  keepAnswer(h, p)
  assert.equal(readAnswer(h, p, 10), undefined)
})

test('secrets, approvals and private-looking text are excluded from answer restoration', () => {
  const secret = question()
  secret.questions![0].isSecret = true
  for (const p of [
    secret,
    { ...question(), sensitivity: 'high' },
    { ...question(), kind: 'approval' as const },
  ]) {
    const h = { ...host, pending: [p] }
    keepAnswer(h, p, draft)
    assert.equal(readAnswer(h, p), undefined)
  }
  const p = question()
  const h = { ...host, pending: [p] }
  keepAnswer(h, p, draft)
  keepAnswer(h, p, { ...draft, answers: { q: { customText: 'token=private' } } })
  assert.equal(readAnswer(h, p), undefined)
})

test('computeInvertedRowLayouts places timestamp divider above the new turn user bubble (never between user and reply) and stabilizes references across streaming deltas', () => {
  const t0050 = 1_766_249_400_000
  const t0120 = t0050 + 30 * 60 * 1000 // +30 min (>= 20 min threshold)

  // Inverted order: index 0 is newest (bottom), index 3 is oldest (top)
  const inverted = [
    { id: 'a_0120', role: 'assistant' as const, createdAt: t0120 + 2000 },
    { id: 'u_0120', role: 'user' as const, createdAt: t0120 },
    { id: 'a_0050', role: 'assistant' as const, createdAt: t0050 + 1000 },
    { id: 'u_0050', role: 'user' as const, createdAt: t0050 },
  ]

  const layouts = computeInvertedRowLayouts(inverted, false)
  // First chronological message (u_0050) gets session-start timestamp
  assert.deepEqual(layouts.get('u_0050'), { gap: 8, showTimestamp: true, isFirstChronological: true })
  // 00:50 assistant reply directly follows 00:50 user message with 8px intra-turn gap and NO timestamp
  assert.deepEqual(layouts.get('a_0050'), { gap: 8, showTimestamp: false, isFirstChronological: false })
  // 01:20 user bubble (+30 min after 00:50 assistant) gets 24px inter-turn gap AND the 01:20 timestamp divider above it
  assert.deepEqual(layouts.get('u_0120'), { gap: 24, showTimestamp: true, isFirstChronological: false })
  // 01:20 assistant reply directly follows 01:20 user bubble with 8px intra-turn gap and NO timestamp divider between them
  assert.deepEqual(layouts.get('a_0120'), { gap: 8, showTimestamp: false, isFirstChronological: false })

  // 30fps token delta updates on messages[0] preserve the exact Map reference so settled rows do not re-render
  const afterTokenDelta = computeInvertedRowLayouts(
    [{ ...inverted[0]! }, inverted[1]!, inverted[2]!, inverted[3]!],
    false,
    layouts,
  )
  assert.equal(afterTokenDelta, layouts)

  // Pagination (`hasMore: true -> false` or prepending older history) produces a new Map reference so top boundary updates
  const paged = computeInvertedRowLayouts(inverted, true, layouts)
  assert.notEqual(paged, layouts)
  assert.equal(paged.get('u_0050')?.showTimestamp, false)
  assert.equal(paged.get('u_0050')?.isFirstChronological, false)
})

test('resolveConversationBot resolves main Bot home threads, sub-topics, and scheduled threads', () => {
  const bots = [
    { id: 'bot-sre', homeConversationId: 'conv-sre-home' },
    { id: 'bot-pr', homeConversationId: 'conv-pr-home' },
  ]
  assert.equal(resolveConversationBot(bots, 'conv-sre-home')?.id, 'bot-sre')
  assert.equal(resolveConversationBot(bots, 'conv-sre-topic', 'bot-sre')?.id, 'bot-sre')
  assert.equal(resolveConversationBot(bots, 'conv-pr-sched', undefined, 'bot-pr')?.id, 'bot-pr')
  assert.equal(resolveConversationBot(bots, 'conv-regular-chat'), undefined)
})

test('resolveBotTurnHeaderMode assigns exactly one header slot per Bot turn with zero duplication', () => {
  assert.equal(
    resolveBotTurnHeaderMode({
      hasBot: false,
      isUser: false,
      hasLeadingWorkLog: true,
      isLiveWaitIndicator: false,
      hasVisibleBody: true,
    }),
    'none',
  )
  assert.equal(
    resolveBotTurnHeaderMode({
      hasBot: true,
      isUser: true,
      hasLeadingWorkLog: false,
      isLiveWaitIndicator: false,
      hasVisibleBody: true,
    }),
    'none',
  )
  assert.equal(
    resolveBotTurnHeaderMode({
      hasBot: true,
      isUser: false,
      hasLeadingWorkLog: true,
      isLiveWaitIndicator: true,
      hasVisibleBody: true,
    }),
    'work_log',
  )
  assert.equal(
    resolveBotTurnHeaderMode({
      hasBot: true,
      isUser: false,
      hasLeadingWorkLog: false,
      isLiveWaitIndicator: true,
      hasVisibleBody: false,
    }),
    'live_indicator',
  )
  assert.equal(
    resolveBotTurnHeaderMode({
      hasBot: true,
      isUser: false,
      hasLeadingWorkLog: false,
      isLiveWaitIndicator: false,
      hasVisibleBody: true,
    }),
    'standalone',
  )
  assert.equal(
    resolveBotTurnHeaderMode({
      hasBot: true,
      isUser: false,
      hasLeadingWorkLog: false,
      isLiveWaitIndicator: false,
      hasVisibleBody: false,
    }),
    'none',
  )
})

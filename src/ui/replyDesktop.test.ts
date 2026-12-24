import test from 'node:test'
import assert from 'node:assert/strict'
import { readWindow } from '../core/chat'
import { desktopStats, replyActions, readReplyLayout, relocateReply, computerKeys } from './replyStats'

function usage(fields: Record<string, unknown>) {
  const message = { id: 'q', role: 'assistant', timestamp: 1, content: 'text', ...fields }
  return readWindow(
    {
      success: true,
      history_start: 0,
      history_total: 1,
      conversation: { id: 'conv', revision: 2, agent_runtime: { kind: 'builtin' }, messages: [message] },
    },
    'conv',
  ).chat.messages[0].replyUsage
}
test('use only turn usage and elapsed clock, never the context window or cache anchor', () => {
  assert.equal(usage({ anchor_usage: { output_tokens: 338 }, cache_pair_input: 91 }), undefined)
  const stats = usage({
    anchor_usage: { output_tokens: 99 },
    usage: { input_tokens: 227, output_tokens: 130, total_tokens: 357 },
    run_duration_ms: 4000,
  })
  assert.deepEqual(stats, { inputTokens: 227, outputTokens: 130, totalTokens: 357, durationMs: 4000 })
  assert.equal(desktopStats(stats).label, '130 tok · 32.5 tok/s · 4.0s')
  assert.equal(desktopStats(stats).stream, false)
  assert.equal(desktopStats(stats).modelTime, undefined)
})
test('partial and legacy hosts expose what was observed without an invented speed', () => {
  assert.equal(
    desktopStats(usage({ usage: { total_tokens: 901 }, run_duration_ms: 1318 })).label,
    '901 tok · 1.3s',
  )
  assert.equal(desktopStats(usage({ usage: { completion_tokens: 33, prompt_tokens: 77 } })).label, '33 tok')
  assert.equal(desktopStats(usage({ runDurationMs: 488 })).label, '0.5s')
  assert.equal(
    desktopStats(usage({ usage: { inputTokens: 36, outputTokens: 5 }, runDurationMs: 250 })).label,
    '5 tok · 20.0 tok/s · 0.3s',
  )
  assert.equal(usage({ role: 'user', usage: { output_tokens: 30 }, run_duration_ms: 100 }), undefined)
  assert.equal(
    usage({ usage: { input_tokens: Infinity, output_tokens: 0, total_tokens: -8 }, run_duration_ms: 1e14 }),
    undefined,
  )
  assert.equal(desktopStats().label, '')
})
test('computer customization does not remove actions on the phone or expose unavailable ones', () => {
  const pc = replyActions(undefined, undefined, 5, true)
  assert.deepEqual(pc, { main: ['copy', 'quote', 'selectText'], extra: ['toPhone', 'share'] })
  const edit = relocateReply(pc, 'toPhone', 'main', 0)
  const persisted = readReplyLayout(JSON.parse(JSON.stringify(edit)), true)!
  assert.deepEqual(persisted.main, ['toPhone', 'copy', 'quote', 'selectText'])
  assert.equal(readReplyLayout(persisted)?.main.includes('toPhone'), false)
  assert.deepEqual(replyActions(['copy', 'selectText', 'share'], persisted, 1, true), {
    main: ['copy'],
    extra: ['selectText', 'share'],
  })
  assert.deepEqual(replyActions(computerKeys, persisted, 2, true).main, ['toPhone', 'copy'])
  assert.equal(readReplyLayout({ main: ['deleteTurn', 'branch'], extra: [] }, true), undefined)
})

import test from 'node:test'
import assert from 'node:assert/strict'
import {
  appleReplyKeys,
  replyActions,
  replyRoom,
  replyTarget,
  replyKeys,
  replyStats,
  readPerformance,
  readReplyLayout,
  phoneLayoutVersion,
  savedPhoneLayout,
  relocateReply,
} from './replyStats'
test('upgrade changes only untouched historical presets and honours later edits', () => {
  const original = {
    main: ['copy', 'regenerate', 'deleteTurn', 'branch'],
    extra: ['speak', 'repeat', 'share', 'save', 'handoff'],
  }
  assert.equal(savedPhoneLayout(original), undefined)
  assert.equal(savedPhoneLayout({ ...original, extra: ['repeat', 'share', 'handoff'] }), undefined)
  assert.deepEqual(savedPhoneLayout(original, phoneLayoutVersion), original)
  for (const value of [
    { ...original, extra: [...original.extra].reverse() },
    { ...original, main: [...original.main].reverse() },
    { ...original, extra: [] },
  ]) assert.deepEqual(savedPhoneLayout(value), readReplyLayout(value))
})
test('compact row retains every supported action once and hides unavailable ones', () => {
  assert.deepEqual(replyActions(), {
    main: ['copy', 'regenerate', 'branch'],
    extra: ['speak', 'repeat', 'share', 'save', 'handoff', 'deleteTurn'],
  })
  assert.deepEqual(replyActions(['copy', 'handoff', 'share', 'skill']), {
    main: ['copy'],
    extra: ['share', 'handoff'],
  })
  assert.deepEqual(replyActions([]), { main: [], extra: [] })
})
test('compact metrics count outputs once and preserve exact large counts for details', () => {
  const s = replyStats(undefined, { outputTokens: 12258, inputTokens: 24031, modelMs: 70000 })
  assert.equal(s.label, '12.3k tok · 175 tok/s · 70.0s')
  assert.equal(s.output, 12258)
  assert.equal(replyStats(765, { modelMs: 510, outputTokens: 1 }).label, '1 tok · 2.0 tok/s · 0.8s')
  assert.equal(replyStats(2100, { modelMs: 12, outputTokens: 0 }).label, '2.1s')
  assert.deepEqual(replyActions(['branch', 'share', 'regenerate', 'copy', 'deleteTurn', 'speak', 'branch']), {
    main: ['copy', 'regenerate', 'branch'],
    extra: ['speak', 'share', 'deleteTurn'],
  })
})
test('phone reply buttons reserve a real touch target even beside long metrics', () => {
  const stats = replyStats(765, { modelMs: 510, outputTokens: 12258 })
  const full = { main: [...replyKeys], extra: [] }
  for (const width of [145, 212, 288, 320, 361, 440, 760]) for (const scale of [1, 1.3, 2]) {
    const room = replyRoom(width, scale, stats)
    const {main, extra} = replyActions(undefined, full, room.slots)
    assert.ok(!room.wrap && (main.length + 2) * replyTarget <= width && replyTarget >= 44)
    assert.deepEqual([...main, ...extra], full.main)
  }
  assert.equal(replyRoom(320, 1, stats).label(3), stats.time)
  assert.equal(replyRoom(460, 1, stats).label(3), stats.label)
  assert.equal(replyRoom(72, 2, stats).wrap, true)
  const customized = {main: ['deleteTurn'], extra: []}
  assert.deepEqual(readReplyLayout(customized)?.main, ['deleteTurn'])
})
test('generation speed uses measured segments, independent of local tool and permission time', () => {
  const s = replyStats(65000, {
    outputTokens: 160,
    inputTokens: 12,
    modelMs: 4200,
    firstMs: 230,
    decodeMs: 3500,
    decodeTokens: 154,
  })
  assert.equal(s.label, '160 tok · 44.0 tok/s · 65.0s')
  assert.equal(s.stream, true)
  assert.equal(s.first, '0.2s')
  assert.equal(s.time, '65.0s')
  assert.equal(s.modelTime, '4.2s')
  assert.equal(s.output, 160)
})
test('collected, coalesced and missing samples never fabricate decode speed', () => {
  const s = replyStats(6000, {
    modelMs: 4000,
    outputTokens: 120,
    decodeMs: 4,
    decodeTokens: 120,
    source: 'actions',
  })
  assert.equal(s.stream, false)
  assert.equal(s.label, '120 tok · 30.0 tok/s · 6.0s')
  assert.equal(s.source, 'actions')
  assert.equal(replyStats(50).label, '<0.1s')
  assert.equal(replyStats(4321).label, '4.3s')
  assert.equal(replyStats().label, '')
  for (const outputTokens of [-1, 0, null, NaN, '2', 1.2, Infinity, 3000000000])
    assert.equal(readPerformance({ modelMs: 1000, outputTokens }), undefined)
  assert.deepEqual(
    readPerformance({
      modelMs: 1000,
      outputTokens: 10,
      decodeTokens: 20,
      decodeMs: 200,
      firstMs: 1100,
      extra: '123',
    }),
    { modelMs: 1000, outputTokens: 10 },
  )
})

test('toolbar edits survive relaunch, hide and reorder on either side', () => {
  let a = replyActions()
  a = relocateReply(a, 'speak', 'main', 0)
  a = relocateReply(a, 'deleteTurn', 'extra', 0)
  a = relocateReply(a, 'share', 'extra', 1)
  a = relocateReply(a, 'branch', 'main', 1)
  assert.deepEqual(a.main, ['speak', 'branch', 'copy', 'regenerate'])
  assert.deepEqual(a.extra, ['deleteTurn', 'share', 'repeat', 'save', 'handoff'])
  assert.deepEqual(readReplyLayout(JSON.parse(JSON.stringify(a))), a)
  assert.deepEqual(replyActions(appleReplyKeys, a).main, ['branch', 'copy', 'regenerate'])
  const compact = replyActions(undefined, a, 2)
  assert.deepEqual(compact.extra.slice(0, 2), ['copy', 'regenerate'])
  assert.deepEqual([...compact.main, ...compact.extra], [...a.main, ...a.extra])
})
test('temporarily hidden buttons reappear exactly once and an empty bar stays empty', () => {
  assert.deepEqual(readReplyLayout({ main: [], extra: [] }), { main: [], extra: [...replyKeys] })
  const layout = readReplyLayout({
    main: ['copy', 'share', 'copy', 'unknown'],
    extra: ['copy', 'speak', 'share', 'speak'],
  })!
  assert.deepEqual(layout.main, ['copy', 'share'])
  assert.equal(layout.extra[0], 'speak')
  assert.equal(new Set([...layout.main, ...layout.extra]).size, replyKeys.length)
  assert.equal(readReplyLayout({ main: ['a', 0], extra: [] }), undefined)
  assert.equal(readReplyLayout({}), undefined)
  const all = replyActions(undefined, { main: [...replyKeys], extra: [] })
  assert.equal(all.extra.length, 0)
})

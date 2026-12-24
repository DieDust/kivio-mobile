import assert from 'node:assert/strict'
import test from 'node:test'
import { liveControls, lineModeOutput, terminalAttachment, terminalFont, terminalZoom, terminalLayout, type Control } from './controls'

test('line shell output preserves CRLF and UTF-8 text at chunk boundaries', () => {
  assert.equal(lineModeOutput('中文\n\n\r\n'), '中文\r\n\r\n\r\n')
  assert.equal(lineModeOutput('one\r') + lineModeOutput('\ntwo\n', true), 'one\r\ntwo\r\n')
  assert.equal(lineModeOutput('\n跳过\r位置'), '\r\n跳过\r位置')
})

test('live input preserves key order and merges only adjacent resizes and input bursts', async () => {
  const calls: Control[] = []
  const gate = Promise.withResolvers<void>()
  const controls = liveControls(
    async (action) => {
      calls.push(action)
      if (calls.length === 1) await gate.promise
    },
    () => assert.fail(),
  )
  controls.add({ data: 'a' })
  controls.add({ data: '中' })
  controls.add({ data: 'b' })
  controls.add({ cols: 60, rows: 12 })
  controls.add({ cols: 45, rows: 13 })
  controls.add({ data: '\r' })
  assert.deepEqual(calls, [{ data: 'a' }])
  gate.resolve()
  await new Promise((resolve) => setImmediate(resolve))
  assert.deepEqual(calls, [{ data: 'a' }, { data: '中b' }, { cols: 45, rows: 13 }, { data: '\r' }])
})

test('a disconnect or ambiguous failure discards buffered input instead of replaying it', async () => {
  for (const detached of [true, false]) {
    let calls = 0,
      failures = 0
    const controls = liveControls(
      async () => {
        calls++
        throw Error('offline')
      },
      () => failures++,
    )
    controls.add({ data: 'a' })
    controls.add({ data: '\r' })
    if (detached) controls.stop()
    await new Promise((resolve) => setImmediate(resolve))
    controls.add({ data: 'b' })
    assert.equal(calls, 1)
    assert.equal(failures, detached ? 0 : 1)
  }
})

import { modify, noModifiers, terminalKey, terminalPaste, terminalPoll } from './controls'

test('touch Ctrl and Alt act once or remain locked, including arrows, without corrupting IME text', () => {
  const ctrl = modify(noModifiers, 'ctrl')
  assert.deepEqual(terminalKey('c', ctrl), { data: '\x03', state: noModifiers })
  assert.equal(terminalKey('C', ctrl).data, '\x03')
  const both = modify(modify(noModifiers, 'alt', true), 'ctrl')
  assert.deepEqual(terminalKey('\x1b[A', both), { data: '\x1b[1;7A', state: { ctrl: 'off', alt: 'locked' } })
  assert.equal(terminalKey('b', both).data, '\x1b\x02')
  assert.equal(terminalKey('中', ctrl).data, '中')
  assert.equal(terminalKey('hello', both).data, 'hello')
  assert.equal(terminalKey('\x1b[1;5D', both).data, '\x1b[1;5D')
  assert.equal(terminalKey(' ', ctrl).data, '\x00')
  assert.equal(terminalKey('?', ctrl).data, '\x7f')
  assert.deepEqual(modify(modify(noModifiers, 'ctrl', true), 'ctrl'), noModifiers)
  assert.equal(terminalKey('f', modify(noModifiers, 'alt')).data, '\x1bf')
})

test('terminal clipboard review catches implicit enter, tab completion and hidden controls', () => {
  assert.equal(terminalPaste('').kind, 'empty')
  assert.equal(terminalPaste('echo 你好').kind, 'single')
  assert.equal(terminalPaste('a'.repeat(513)).kind, 'review')
  assert.equal(terminalPaste('a'.repeat(16385)).kind, 'blocked')
  for (const text of ['\x1b[A', '\x08', '\x03', '\u009b']) assert.equal(terminalPaste(text).kind, 'blocked')
  for (const text of ['a\tb', 'a\nb', 'echo abc\r', 'command\r\n', 'a\u2028b'])
    assert.equal(terminalPaste(text).kind, 'review')
  assert.deepEqual(terminalPaste('echo 你好\r\n'), {
    kind: 'review',
    text: 'echo 你好\n',
    lines: 2,
    withoutReturn: 'echo 你好',
  })
})

test('terminal idle backoff favors immediate feedback without constant RPCs', () => {
  assert.ok(terminalPoll(0) < 120)
  assert.ok(terminalPoll(8) > terminalPoll(1))
  assert.equal(terminalPoll(100), terminalPoll(1000))
  assert.ok(terminalPoll(100) < 1000)
})

test('reconnecting checks the PTY identity before resuming the previous read cursor', () => {
  assert.deepEqual(terminalAttachment('before', 4555, { sessionId: 'before' }), {
    session: 'before',
    same: true,
    replaced: false,
    cursor: 4555,
  })
  assert.deepEqual(terminalAttachment('before', 4555, { sessionId: 'after' }), {
    session: 'after',
    same: false,
    replaced: true,
    cursor: 0,
  })
  assert.equal(terminalAttachment('', 12, { sessionId: 'fresh' }).cursor, 0)
  for (const data of [null, {}, { sessionId: ' ' }, { sessionId: 5 }])
    assert.throws(() => terminalAttachment('old', 1, data))
})

test('terminal font scales the cells as well as the letters within a mobile-safe range', () => {
  assert.equal(terminalFont(13, 1.3), 17)
  assert.equal(terminalFont(17, 2), 24)
  assert.equal(terminalFont(11, 0.8), 10)
  assert.equal(terminalFont(13, NaN), 13)
})

test('pinch changes only the current accessible grid and ignores stale or invalid gestures', () => {
  assert.equal(terminalZoom(12, 1, 12, 19), 19)
  assert.equal(terminalZoom(13, 1.3, 17, 20), 15)
  assert.equal(terminalZoom(17, 2, 24, 20), 10)
  assert.equal(terminalZoom(17, 2, 24, 24), 17)
  assert.equal(terminalZoom(12, NaN, 12, 10), 10)
  assert.equal(terminalZoom(10, 1.5, 15, 10), 10)
  assert.equal(terminalZoom(12, 1, 15, 20), 12)
  for (const value of [-1, 0, 9, 10.2, 25, NaN, Infinity]) assert.equal(terminalZoom(13, 1, 13, value), 13)
})

test('signal an unconfirmed key once without re-enqueuing a write on a new session', async () => {
  for (const mode of ['key', 'keyAfterResize', 'onlyResize', 'acknowledged'] as const) {
    const gate = Promise.withResolvers<void>()
    let warnings = 0,
      calls = 0
    const live = liveControls(
      async () => {
        calls++
        return gate.promise
      },
      () => assert.fail('stopping is not a failure'),
      () => {
        warnings++
      },
    )
    live.add(mode === 'key' || mode === 'acknowledged' ? { data: '\r' } : { cols: 28, rows: 10 })
    if (mode === 'keyAfterResize') live.add({ data: 'a' })
    if (mode === 'acknowledged') {
      gate.resolve()
      await new Promise((ready) => setImmediate(ready))
    }
    live.stop()
    live.stop()
    gate.resolve()
    live.add({ data: 'never' })
    await new Promise((ready) => setImmediate(ready))
    assert.equal(calls, 1)
    assert.equal(warnings, mode === 'key' || mode === 'keyAfterResize' ? 1 : 0)
  }
})

test('IME prioritises the PTY output on a short landscape screen', () => {
  assert.deepEqual(terminalLayout(undefined), { focus: false, hideTools: false, sideKeys: false })
  assert.deepEqual(terminalLayout(352), terminalLayout(undefined))
  assert.deepEqual(terminalLayout(254), { focus: true, hideTools: false, sideKeys: false })
  assert.deepEqual(terminalLayout(148), { focus: true, hideTools: true, sideKeys: false })
  assert.deepEqual(terminalLayout(98), { focus: true, hideTools: true, sideKeys: true })
  assert.equal(terminalLayout(166, 1.45).sideKeys, true)
})

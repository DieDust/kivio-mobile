import assert from 'node:assert/strict'
import test from 'node:test'
import { liveControls, type Control } from './controls'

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

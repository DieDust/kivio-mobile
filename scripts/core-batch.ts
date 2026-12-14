import assert from 'node:assert/strict'
import { performance } from 'node:perf_hooks'
import { applyDirectory, orderThreads, type Shell } from '../src/core/directory'

// Repeat the same synthetic WS burst against a fully expanded local directory.
// Window 1 models the previous per-event controller. The current controller uses a window of 16.
const samples = 30
for (const size of [100, 1000, 10000]) {
  const threads = Array.from({ length: size }, (_, i) => ({
    id: 'conv_' + i,
    projectId: 'p' + (i % 10),
    title: 'Task ' + i,
    createdAt: 1,
    updatedAt: i + 1,
    isRunning: false,
  }))
  const base = applyDirectory(undefined, {
    type: 'shell_snapshot',
    snapshot: { snapshotSequence: 1, threads, projects: [], sets: [], bots: [] },
  })
  const events = Array.from({ length: 50 }, (_, i) => ({
    sequence: i + 2,
    aggregateKind: 'conversation',
    aggregateId: 'conv_' + i,
    eventType: 'patched',
    payload: { title: 'Done ' + i, updatedAt: size + i + 2 },
  }))
  function reduce(window: number): Shell {
    let result = base
    for (let i = 0; i < events.length; i += window) {
      result = applyDirectory(result, { type: 'shell_events', events: events.slice(i, i + window) })
      orderThreads(result.threads, {})
    }
    return result
  }
  assert.deepEqual(reduce(1), reduce(16))
  const trial = (window: number) => {
    const list = []
    for (let k = 0; k < samples; k++) {
      const started = performance.now()
      const end = reduce(window)
      list.push(performance.now() - started)
      assert.equal(end.sequence, 51)
      assert.equal(end.threads[49].title, 'Done 49')
    }
    list.sort((a, b) => a - b)
    return { p50: Number(list[14].toFixed(2)), p95: Number(list[28].toFixed(2)) }
  }
  console.log(
    JSON.stringify({ size, samples, events: events.length, perEventMs: trial(1), batchedMs: trial(16) }),
  )
}

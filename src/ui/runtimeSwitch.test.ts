import test from 'node:test'
import assert from 'node:assert/strict'
import {
  chooseRuntime,
  getOptimisticRuntime,
  isSwitchingRuntime,
  pruneOptimisticRuntimes,
} from './localStability'
const channel = (id: string) => JSON.stringify(['pc', 'env', id])
const model = (name: string) => ({ agentId: 'builtin', agentName: 'Kivio', model: name, appliedAt: Date.now() })

test('a selection is projected at once, then released after desktop confirmation', async () => {
  const key = channel('instant')
  let saves = 0
  const write = chooseRuntime(
    key,
    model('A'),
    async () => {
      saves++
    },
    () => assert.fail(),
  )
  assert.equal(getOptimisticRuntime(key)?.model, 'A')
  assert.equal(isSwitchingRuntime(key), true)
  await write
  assert.equal(getOptimisticRuntime(key), undefined)
  assert.equal(isSwitchingRuntime(key), false)
  assert.equal(saves, 1)
})

test('rapid changes keep only the latest pending selection; stale errors never overwrite it', async () => {
  const key = channel('quick')
  const started: string[] = []
  let release!: () => void
  const waiting = new Promise<void>((ok) => {
    release = ok
  })
  const first = chooseRuntime(
    key,
    model('A'),
    async () => {
      started.push('A')
      await waiting
      throw Error('old')
    },
    () => assert.fail(),
  )
  await Promise.resolve()
  const middle = chooseRuntime(
    key,
    model('B'),
    async () => {
      started.push('B')
    },
    () => assert.fail(),
  )
  const final = chooseRuntime(
    key,
    { ...model('C'), providerId: 'second', reasoningEffort: 'xhigh' },
    async () => {
      assert.equal(getOptimisticRuntime(key)?.providerId, 'second')
      assert.equal(getOptimisticRuntime(key)?.reasoningEffort, 'xhigh')
      started.push('C')
    },
    () => assert.fail(),
  )
  assert.deepEqual(started, ['A'])
  assert.equal(getOptimisticRuntime(key)?.model, 'C')
  release()
  await Promise.all([first, middle, final])
  assert.deepEqual(started, ['A', 'C'])
  assert.equal(isSwitchingRuntime(key), false)
})

test('on a rejection remove the preview, surface the failure once and allow retry', async () => {
  const key = channel('offline')
  let rejected = 0
  await chooseRuntime(
    key,
    model('offline'),
    async () => {
      throw Error('unavailable')
    },
    () => {
      rejected++
    },
  )
  assert.equal(rejected, 1)
  assert.equal(getOptimisticRuntime(key), undefined)
  await chooseRuntime(
    key,
    model('reconnected'),
    async () => {},
    () => assert.fail(),
  )
  assert.equal(isSwitchingRuntime(key), false)
})

test('removing a host before dispatch cancels the pending write', async () => {
  const key = channel('moved')
  let sends = 0
  const request = chooseRuntime(
    key,
    model('other'),
    async () => {
      sends++
    },
    () => assert.fail(),
  )
  pruneOptimisticRuntimes(new Set())
  await request
  assert.equal(sends, 0)
  assert.equal(isSwitchingRuntime(key), false)
})

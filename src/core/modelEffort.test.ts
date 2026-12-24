import assert from 'node:assert/strict'
import test from 'node:test'
import {
  desktopEffort,
  externalEffort,
  findRemoteModel,
  remoteChoiceKey,
  type RemoteModel,
} from './modelEffort'
import { agents } from './work'

test('desktop capabilities distinguish unsupported, unknown, toggle-only and extensible levels', () => {
  assert.deepEqual(desktopEffort({ levels: ['low', 'medium', 'high', 'xhigh'], offMode: 'unsupported' }), [
    'low',
    'medium',
    'high',
    'xhigh',
  ])
  assert.deepEqual(desktopEffort({ levels: ['low', 'medium', 'high'], offMode: 'unknown' }), [
    'low',
    'medium',
    'high',
  ])
  assert.deepEqual(desktopEffort({ levels: [], offMode: 'not_applicable' }), [])
  assert.deepEqual(desktopEffort({ levels: [], off_mode: 'supported' }), ['off', 'high'])
  assert.deepEqual(
    desktopEffort({ levels: ['max', 'max', 'ultra', 'default', null, '   '], offMode: 'upfront_only' }),
    ['off', 'max', 'ultra'],
  )
  assert.throws(() => desktopEffort(null))
  assert.throws(() => desktopEffort({ ok: false }))
})

test('a desktop id reused by multiple providers requires an exact provider match, including after catalog refresh', () => {
  const first = { id: 'model', providerId: 'a', name: 'Example' }
  const second = { ...first, providerId: 'b' }
  const models = [first, second]
  assert.equal(findRemoteModel(models, 'model', 'b'), second)
  assert.equal(findRemoteModel(models, 'model'), undefined)
  assert.equal(findRemoteModel([first], 'model', 'b'), undefined)
  assert.equal(findRemoteModel([first], 'Example'), first)
  assert.equal(findRemoteModel(models, 'Example'), undefined)
  assert.equal(findRemoteModel(models, 'not listed', 'b'), undefined)
  assert.notEqual(remoteChoiceKey('builtin', first), remoteChoiceKey('builtin', second))
  assert.notEqual(remoteChoiceKey('builtin', first), remoteChoiceKey('chat', first))
})

test('a per-model CLI snapshot including explicit empty levels wins over shared options', async () => {
  const result = await agents(
    async (cmd) =>
      cmd === 'chat_detect_external_agents'
        ? { agents: [{ id: 'qa', name: 'QA', available: true, models: [] }] }
        : {
            models: [{ id: 'a' }, { id: 'b' }, { id: 'c' }],
            reasoningOptions: [{ id: 'off' }, { id: 'high' }, { id: 'max' }],
            reasoningByModel: { a: [{ id: 'custom' }, { id: 'max' }], b: [] },
          },
    [],
  )
  assert.deepEqual(
    result[2].models.map((m) => m.effortLevels),
    [['custom', 'max'], undefined, ['off', 'high', 'max']],
  )
})

test('ACP switches and combined model names do not become duplicate effort settings', () => {
  const combined: RemoteModel[] = [
    { id: 'example-xhigh', name: 'Example' },
    { id: 'b', name: 'Test (low)' },
    { id: 'basic', name: 'Plain' },
  ]
  externalEffort('antigravity', combined, { reasoning_options: ['high', 'xhigh'] })
  assert.deepEqual(
    combined.map((m) => m.effortLevels),
    [undefined, undefined, ['high', 'xhigh']],
  )
  const toggles: RemoteModel[] = [{ id: 'a', name: 'a' }]
  externalEffort('qa', toggles, { reasoningOptions: [{ id: 'on' }, { id: 'off' }] })
  assert.equal(toggles[0].effortLevels, undefined)
})

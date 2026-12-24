import test from 'node:test'
import assert from 'node:assert/strict'
import type { AppleProfile } from '../system'
import { assignmentValue, roleGroups } from './modelRoles'
import { modelScope } from './appleTurn'
import { assistantPolicy } from './appleAssistant'
import { appleGroups, appleModels, appleModelRows, applePlanningRoute, groupSelection, separatePlanner } from './appleModelLibrary'

const a = {
  id: 'one',
  name: 'Studio',
  base: 'https://models.invalid/v1',
  entries: [
    { id: 'a1', model: 'main' },
    { id: 'a2', model: 'mini' },
  ],
}
const b = { id: 'two', name: 'Other', base: a.base, entries: [{ id: 'b1', model: 'main' }] }
const profile: AppleProfile = {
  support: 'rust',
  enabled: 'yes',
  catalog: JSON.stringify([a, b]),
  base: a.base,
  chatId: 'a1',
  decisionId: 'b1',
  lightId: 'a2',
  model: 'main',
  decision: 'main',
  light: 'mini',
}

test('identical provider URLs and model names do not merge iOS accounts or the planner', () => {
  const groups = appleGroups(profile)
  assert.equal(groups.length, 2)
  const saved = appleModels(profile, groups, 'Apple')
  assert.equal(separatePlanner(profile), true)
  assert.equal(separatePlanner({ ...profile, decisionId: 'a1' }), false)
  assert.equal(separatePlanner({ ...profile, enabled: 'no' }), false)
  assert.deepEqual(
    roleGroups(saved, 'light').map((g) => g.name),
    ['Studio', 'Other'],
  )
  assert.equal(assignmentValue(saved, 'decision').item?.service, 'two')
  assert.equal(assignmentValue(saved, 'chat').item?.service, 'one')
  const next = { ...profile, chatId: 'a2', model: 'mini' }
  const changed = appleModels(next, groups, 'Apple')
  assert.deepEqual(changed.assignments, { chat: 'a2', decision: 'b1', light: 'a2' })
  assert.equal(assignmentValue(changed, 'light').mode, 'fixed')
  assert.notEqual(modelScope(profile), modelScope({ ...profile, chatId: 'b1' }))
  assert.notEqual(modelScope(profile), modelScope({ ...profile, decisionId: 'a1' }))
  assert.equal(modelScope(profile), modelScope({ ...profile, lightId: 'b1' }))
})

test('legacy history scopes survive migration, manual drafts survive partial fetches', () => {
  const legacy = { ...profile, chatId: undefined, decisionId: undefined }
  assert.equal(modelScope(legacy), modelScope({ ...legacy, chatId: 'legacy-0', decisionId: 'legacy-1' }))
  assert.deepEqual(groupSelection(['kept'], 'added, kept second，third\n'), [
    'kept',
    'added',
    'second',
    'third',
  ])
  assert.deepEqual(appleModelRows(['manual', 'model'], ['model', 'model'], '  M '), ['model', 'manual'])
  assert.deepEqual(appleModelRows(['manual'], ['other'], 'MA'), ['manual'])
})

test('a damaged catalog or colliding ids cannot create ambiguous role choices', () => {
  assert.deepEqual(appleGroups({ ...profile, catalog: '?' }), [])
  assert.deepEqual(appleGroups({ ...profile, catalog: JSON.stringify([a, { ...b, entries: a.entries }]) }), [])
  assert.deepEqual(appleGroups({ ...profile, catalog: JSON.stringify([{ ...b, id: 'off' }]) }), [])
  const redacted = appleGroups({
    ...profile,
    catalog: JSON.stringify([{ ...a, key: 'private', entries: [{ ...a.entries[0], extra: 'private' }] }]),
  })
  assert.equal(JSON.stringify(redacted).includes('private'), false)
  const choices = appleModels({ ...profile, enabled: 'no', lightOff: 'yes', decisionId: '' }, redacted, 'Apple')
  assert.equal(assignmentValue(choices, 'light').mode, 'off')
  assert.equal(assignmentValue(choices, 'decision').mode, 'off')
  assert.equal(assignmentValue(choices, 'chat').item?.id, 'device')
})

const plain = {
  mode: 'plan' as const, attachment: false, revision: false,
  manualSkill: false, spoken: false, hasContext: false,
}

test('iOS independently resolves the selected profile and honors an explicit off even if the old label survives', () => {
  assert.equal(applePlanningRoute(profile, plain), 'planner')
  assert.equal(applePlanningRoute({ ...profile, decisionId: 'a1' }, plain), 'shared')
  assert.equal(applePlanningRoute({ ...profile, decisionId: '', decision: 'mini' }, plain), 'chat')
  assert.equal(applePlanningRoute({ ...profile, decisionId: undefined, decision: undefined }, plain), 'chat')
  assert.equal(applePlanningRoute({ ...profile, decisionId: undefined, decision: 'mini' }, plain), 'planner')
  assert.equal(applePlanningRoute({ ...profile, enabled: 'no' }, plain), 'chat')
  assert.equal(applePlanningRoute({ ...profile, model: '' }, plain), 'chat')
})

test('iOS special inputs stay on the chat route, including plans with a document or a private skill', () => {
  for (const decision of ['mini', 'gpt-6-luna']) {
    const chosen = { ...profile, decision }
    for (const mode of ['ask', 'actions', 'rewrite', 'summary'] as const)
      assert.equal(applePlanningRoute(chosen, { ...plain, mode }), 'chat')
    for (const field of ['attachment', 'revision', 'manualSkill'] as const)
      assert.equal(applePlanningRoute(chosen, { ...plain, [field]: true }), 'chat')
  }
})

test('iOS rechecks classifier eligibility after a correction and keeps dictated text off the choice endpoint', () => {
  const selected = { ...profile, decision: 'OpenAI/gpt-6-luna:latest' }
  assert.equal(applePlanningRoute(selected, plain), 'classifier')
  for (const field of ['spoken', 'hasContext'] as const) {
    const input = { ...plain, [field]: true }
    assert.equal(applePlanningRoute(selected, input), 'chat')
    assert.equal(applePlanningRoute(profile, input), 'planner')
  }
})

test('a separate planner sees skill descriptors without the answer style, memory or saved instructions', () => {
  const skill = {
    id: 'custom-1',
    name: 'Compare',
    brief: 'Compare quantities',
    starter: '',
    instructions: 'private instructions',
  }
  const book = {
    scope: 'test',
    revision: 1,
    auto: false,
    remember: false,
    patterns: [],
    custom: [skill],
    disabled: [],
  }
  const main = assistantPolicy('plan', true, book, undefined, undefined, true, 'private memory')
  const fast = assistantPolicy('plan', true, book, undefined, undefined, true, 'private memory', true)
  assert.ok(fast.system.length < main.system.length)
  assert.ok(fast.system.includes('Compare quantities'))
  assert.doesNotMatch(fast.system, /private memory|private instructions/)
  assert.ok(main.system.includes('private memory'))
})

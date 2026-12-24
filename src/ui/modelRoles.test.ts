import test from 'node:test'
import assert from 'node:assert/strict'
import { assignmentValue, automaticLightLabel, phoneModels, planningLabels, roleGroups } from './modelRoles'

const device = { id: 'd', model: 'qwen', endpoint: 'device' }
const team = { id: 'a', service: 'work', name: 'Studio', model: 'shared', endpoint: 'https://a.invalid/v1' }
const personal = { id: 'b', service: 'home', name: 'Family', model: 'shared', endpoint: 'https://b.invalid/v1' }
const mini = { ...team, id: 'c', model: 'mini' }
const profiles = [device, team, personal, mini]
const base = {
  profile: 'a',
  profiles,
  prefs: { decisionProfile: 'b', lightProfile: 'c' },
  modelInstalled: false,
}

test('all three roles use the same saved groups and distinguish identical model ids', () => {
  const choices = phoneModels(base)
  for (const role of ['chat', 'decision', 'light'] as const) {
    const groups = roleGroups(choices, role)
    assert.deepEqual(
      groups.map((g) => [g.name, g.models.map((m) => m.id)]),
      [
        ['Studio', ['a', 'c']],
        ['Family', ['b']],
      ],
    )
  }
  assert.deepEqual(roleGroups(choices, 'decision', ' MINI ')[0].models, [mini])
  assert.deepEqual(roleGroups(choices, 'chat', 'family')[0].models, [personal])
  assert.deepEqual(roleGroups(choices, 'light', 'not present'), [])
})
test('independent planning is off by default, light follows chat and pinned roles survive switching chats', () => {
  const update = { ...base, profile: 'b', prefs: { decisionProfile: 'a', lightProfile: 'c' } }
  const pinned = phoneModels(update)
  assert.equal(assignmentValue(pinned, 'chat').item, personal)
  assert.equal(assignmentValue(pinned, 'decision').item, team)
  assert.equal(assignmentValue(pinned, 'light').item, mini)
  const implicit = phoneModels({ ...update, prefs: {} })
  assert.deepEqual(assignmentValue(implicit, 'decision'), { mode: 'off' })
  assert.deepEqual(assignmentValue(implicit, 'light'), { mode: 'auto', item: personal })
})
test('a disabled or removed lightweight provider never becomes an implicit selection', () => {
  const deleted = phoneModels({ ...base, profiles: [device, team, personal] })
  assert.deepEqual(assignmentValue(deleted, 'light'), { mode: 'missing' })
  assert.deepEqual(assignmentValue(phoneModels({ ...base, prefs: { lightProfile: 'off' } }), 'light'), {
    mode: 'off',
  })
  const local = phoneModels({ ...base, profile: 'd', prefs: {} })
  assert.equal(assignmentValue(local, 'chat').mode, 'tools')
  assert.equal(assignmentValue(local, 'light').item, undefined)
  assert.equal(roleGroups({ ...local, installed: true }, 'decision')[0].models[0], device)
  assert.equal(roleGroups({ ...local, installed: true }, 'light').length, 2)
})

test('Luna is selectable for light work on Android and remains unavailable for chat', () => {
  const luna = { ...team, id: 'route', model: 'gpt-6-luna' }
  const choices = phoneModels({ ...base, decisionOnly: [luna] })
  assert.equal(roleGroups(choices, 'chat', 'luna').length, 0)
  assert.deepEqual(roleGroups(choices, 'light', 'luna')[0].models, [luna])
  for (const alias of ['decision', 'Luna', '决策']) {
    assert.deepEqual(roleGroups(choices, 'decision', alias)[0]?.models.map((m) => m.id), ['route'])
  }
})

const zh = (text: string) => text
const en = (_: string, text: string) => text

test('turning off the extra model leaves chat planning active and identifies duplicate names', () => {
  const original = phoneModels({ ...base, prefs: {} })
  const next = phoneModels({ ...base, profile: 'b', prefs: {} })
  assert.equal(planningLabels(original, zh).summary, '关闭 · 由 shared · Studio 规划')
  assert.equal(planningLabels(next, zh).whenOff, '由对话模型 shared · Family 规划')
  assert.equal(planningLabels(next, en).summary, 'Off · shared · Family handles planning')
  assert.match(planningLabels(next, en).detail, /chat model can retry/)
  assert.equal(next.assignments.decision, '')
})

test('pinning the chat profile differs from using an independent planner with fallback', () => {
  const pinned = phoneModels({ ...base, prefs: { decisionProfile: 'a' } })
  const separate = phoneModels(base)
  assert.match(planningLabels(pinned, zh).summary, /固定.*Studio/)
  assert.match(planningLabels(pinned, en).detail, /keeps this planner/)
  assert.match(planningLabels(separate, zh).summary, /已启用.*Family/)
  assert.match(planningLabels(separate, zh).detail, /Family.*允许重试.*Studio/)
  assert.match(planningLabels(separate, en).detail, /Family.*recoverable.*Studio/)
  assert.equal(separate.assignments.decision, 'b')
})

test('a pinned lightweight Luna profile is independent from classification and planning', () => {
  const luna = { ...team, id: 'route', model: 'vendor/GPT-6-Luna:latest' }
  const choices = phoneModels({ ...base, decisionOnly: [luna], prefs: { decisionProfile: 'route', lightProfile: 'route' } })
  const before = JSON.stringify(choices)
  assert.match(planningLabels(choices, zh).summary, /已启用分类.*GPT-6-Luna.*shared.*Studio.*规划/)
  assert.match(planningLabels(choices, en).detail, /only classifies.*shared.*Studio.*plans and replies/)
  assert.deepEqual(assignmentValue(choices, 'light'), { mode: 'fixed', item: luna })
  assert.equal(JSON.stringify(choices), before)
  const invalid = phoneModels({ ...base, profile: 'route', decisionOnly: [luna], prefs: {} })
  assert.equal(assignmentValue(invalid, 'chat').item, undefined)
  assert.equal(assignmentValue(invalid, 'decision').item, undefined)
  assert.equal(planningLabels(invalid, zh).summary, '关闭 · 暂无可用对话模型')
})

test('an unavailable local chat or missing planner cannot claim a successful planning path', () => {
  const noModel = phoneModels({ ...base, profile: 'd', prefs: {} })
  assert.match(planningLabels(noModel, zh).summary, /关闭.*暂无可用对话模型/)
  assert.doesNotMatch(planningLabels(noModel, en).whenOff, /qwen/)
  assert.match(planningLabels(phoneModels({ ...base, profile: 'd' }), en).summary, /Planning unavailable/)
  assert.equal(planningLabels({ ...noModel, installed: true }, zh).summary, '关闭 · 由 qwen 规划')
  const missing = phoneModels({ ...base, prefs: { decisionProfile: 'deleted' } })
  assert.equal(planningLabels(missing, zh).summary, '已选模型不可用')
  assert.match(planningLabels(missing, en).detail, /Select another/)
})

test('iOS reports actual Apple Intelligence availability independently of the device picker filter', () => {
  const local = phoneModels({ ...base, profile: 'd', profiles: [{ ...device, model: 'Apple Intelligence' }, personal] })
  for (const installed of [true, false]) {
    const choices = { ...local, installed, appleIntelligence: true }
    assert.equal(planningLabels(choices, en).summary, 'Online only · Apple Intelligence plans locally')
    assert.match(planningLabels(choices, zh).detail, /仅在使用在线对话时生效/)
    assert.doesNotMatch(planningLabels(choices, zh).summary, /Family|shared/)
    assert.equal(planningLabels({ ...choices, assignments: { ...choices.assignments, decision: '' } }, en).summary,
      'Off · Apple Intelligence handles planning')
    const unavailable = { ...choices, appleIntelligence: false }
    assert.equal(planningLabels(unavailable, zh).summary, '已选择 · 当前无法规划')
    assert.match(planningLabels(unavailable, en).detail, /Enable Apple Intelligence/)
  }
  assert.match(planningLabels({ ...phoneModels(base), appleIntelligence: false }, zh).summary, /已启用.*Family/)
})

test('Luna aliases use the exact saved profile and no accidental opt-in on iOS', () => {
  const a = { ...team, id: 'luna-a', model: 'vendor/GPT-6-Luna:latest' }
  const b = { ...personal, id: 'luna-b', model: a.model }
  const android = phoneModels({ ...base, decisionOnly: [a, b, a],
    prefs: { lightProfile: b.id, decisionProfile: a.id } })
  assert.deepEqual(roleGroups(android, 'light', 'Luna').flatMap((g) => g.models), [a, b])
  assert.equal(assignmentValue(android, 'light').item, b)
  assert.equal(assignmentValue(android, 'decision').item, a)
  assert.equal(assignmentValue(android, 'chat').item, team)
  const ios = { ...android, lunaLight: undefined }
  assert.deepEqual(roleGroups(ios, 'light', 'Luna'), [])
  assert.equal(assignmentValue(ios, 'light').mode, 'missing')
  assert.equal(assignmentValue(ios, 'decision').item, a)
  assert.equal(assignmentValue({ ...android, profiles: [team, a] }, 'light').mode, 'missing')
})

test('automatic light label identifies the actual chat profile or on-device fallback', () => {
  assert.equal(automaticLightLabel(phoneModels(base), zh), 'shared · Studio')
  assert.equal(automaticLightLabel(phoneModels({ ...base, profile: 'b' }), en), 'shared · Family')
  assert.equal(automaticLightLabel(phoneModels({ ...base, profile: 'd' }), zh), '本机整理')
  assert.equal(automaticLightLabel(phoneModels({ ...base, profile: 'missing' }), zh), '本机整理')
})

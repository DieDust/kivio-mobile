import test from 'node:test'
import assert from 'node:assert/strict'
import {
  canSwitchChatMode, chatDisplayTurn, createPhoneChatMode, phoneStartRequest,
} from './phoneChatMode'

const blank = { bot: '', profile: 'model', draftGroup: 'folder', turns: [] }
const first = {
  ...blank, id: 'A', draftGroup: '', turns: [{ prompt: 'Question', chatOnly: true, text: 'Answer' }],
}
const active = { active: false, device: {} }

test('skipping saved memory is restricted to the selected prompt in either composer mode', () => {
  for (const chatOnly of [true, false]) {
    const once = phoneStartRequest(chatOnly, 'read', 'local', undefined, { deviceOnly: false, skipRecall: true })
    assert.equal('skipRecall' in once && once.skipRecall, true)
    const next = phoneStartRequest(chatOnly, 'read', 'local', undefined, { deviceOnly: false })
    assert.equal('skipRecall' in next, false)
  }
})

test('chat-only is per active conversation, including the first transition from an unsaved draft', () => {
  const mode = createPhoneChatMode()
  assert.equal(mode.snapshot().selected, undefined)
  mode.choose(blank)
  assert.deepEqual(mode.snapshot().selected, { id: undefined, profile: 'model', bot: '', draftGroup: 'folder' })
  mode.starting(blank)
  mode.refresh({ ...blank })
  mode.refresh(first)
  assert.equal(mode.snapshot().selected?.id, first.id)
  const scope = mode.snapshot().selected
  mode.refresh({ ...first, turns: [...first.turns, { prompt: 'Follow-up', chatOnly: true, text: '' }] })
  mode.refresh({ ...first, turns: [] })
  assert.equal(mode.snapshot().selected, scope)
  mode.refresh({ ...first, id: 'B' })
  assert.equal(mode.snapshot().selected, undefined)
  mode.refresh(first)
  assert.equal(mode.snapshot().selected, undefined)
})

test('returning to Auto or starting over cannot be overridden by an old chat-only marker', () => {
  const mode = createPhoneChatMode()
  let changes = 0
  const unsubscribe = mode.subscribe(() => { changes++ })
  mode.choose(first)
  mode.refresh(first)
  unsubscribe()
  assert.equal(changes, 1)
  assert.equal(mode.snapshot().selected?.id, first.id)
  mode.choose()
  mode.refresh(first)
  assert.equal(mode.snapshot().selected, undefined)
  mode.choose(blank)
  mode.starting(blank)
  mode.choose()
  mode.refresh(first)
  assert.equal(mode.snapshot().selected, undefined)
  assert.equal(changes, 1)
})

test('stale confirmations lose their original mode even when switching back to Auto', () => {
  const mode = createPhoneChatMode()
  const auto = mode.snapshot()
  mode.choose(blank)
  const chat = mode.snapshot()
  mode.choose()
  assert.notEqual(mode.snapshot(), auto)
  assert.notEqual(mode.snapshot(), chat)
  const empty = mode.snapshot()
  mode.choose()
  assert.notEqual(mode.snapshot(), empty)
  mode.choose(blank)
  const staleFailure = mode.starting(blank)
  mode.starting(blank)
  staleFailure()
  mode.refresh(first)
  assert.equal(mode.snapshot().selected?.id, first.id)
})

test('no mode leak on a rejected start, historical selection, bot, project or provider switch', () => {
  const mode = createPhoneChatMode()
  mode.choose(blank)
  mode.refresh(first)
  assert.equal(mode.snapshot().selected, undefined)
  mode.choose(blank)
  const failed = mode.starting(blank)
  failed()
  mode.refresh(blank)
  assert.ok(mode.snapshot().selected)
  mode.refresh(first)
  assert.equal(mode.snapshot().selected, undefined)
  for (const next of [
    { ...first, bot: 'other' }, { ...first, profile: 'other' }, { ...blank, draftGroup: 'other' },
    { ...first, turns: [{ prompt: 'Question', chatOnly: false, text: '' }] },
    { ...first, turns: [...first.turns, ...first.turns] },
  ]) {
    mode.choose(blank)
    mode.starting(blank)
    mode.refresh(next)
    assert.equal(mode.snapshot().selected, undefined)
  }
})

test('chat-only sends only text and user-selected documents, no device, skill or wake parameters', () => {
  const options = { clientTurn: 'origin', skill: 'manual', ticket: 'screen', voiceFrom: 2, deviceOnly: false }
  const doc = { name: 'notes.md', text: 'Reviewed attachment' }
  for (const question of ['  /click ', '/background', '请给朋友发条消息', 'What do you think?']) {
    const request = phoneStartRequest(true, question, 'service', undefined, options)
    assert.deepEqual(JSON.parse(JSON.stringify(request)), {
      prompt: question.trim(), endpoint: 'service', chatOnly: true,
    })
  }
  assert.deepEqual(phoneStartRequest(true, 'Read', 'service', doc, options), {
    prompt: 'Read', endpoint: 'service', chatOnly: true, file: doc.name, document: doc.text,
  })
  assert.throws(() => phoneStartRequest(true, 'Inspect', 'service', undefined, { deviceOnly: true }))
  assert.deepEqual(JSON.parse(JSON.stringify(phoneStartRequest(false, 'Run', 'service', undefined, options))), {
    prompt: 'Run', endpoint: 'service', ...options,
  })
})

test('a running task, queue or pending handoff cannot be reclassified by changing modes', () => {
  assert.equal(canSwitchChatMode(active), true)
  for (const change of [
    { active: true }, { researching: true }, { revising: true }, { desktopPending: true },
    { guiding: 'guide' }, { queue: [{ id: 'one', text: 'queued' }] }, { device: { background: 'task' } },
  ]) assert.equal(canSwitchChatMode({ ...active, ...change }), false)
})

test('chat-only keeps previous answers but never offers a tool action or retry from history', () => {
  const turn = {
    prompt: 'Open', text: 'Result', retryTask: true,
    action: { kind: 'background', label: 'Retry', value: 'task' },
  }
  const displayed = chatDisplayTurn(turn, true)
  assert.equal(displayed.text, turn.text)
  assert.equal(displayed.action, undefined)
  assert.equal(displayed.retryTask, undefined)
  assert.equal(chatDisplayTurn(turn, false), turn)
  assert.equal(turn.action.value, 'task')
})

import test from 'node:test'
import assert from 'node:assert/strict'
import type { PhoneView } from '../../modules/kivio-agent'
import { appendTranscript, createPhoneSession, pruneDrafts, readDraft, voiceOffset, writeDraft } from './phoneDrafts'

const inbox = { bot: '', profile: 'offline', draftGroup: '' }
const a = { ...inbox, id: 'a' }
const b = { ...inbox, id: 'b' }
const file = { name: 'sample.txt', text: 'sample text' }

test('only final dictation in the same unedited composer carries a speech cue', () => {
  const partial = appendTranscript([], a, '', '', '给知', false)
  assert.equal(voiceOffset(partial, a, '给知'), undefined)
  const input = '给芝盟发消息'
  const spoken = appendTranscript(partial, a, '', '给知', input, true)
  assert.equal(voiceOffset(spoken, a, input), 0)
  for (const other of [b, { ...a, profile:'remote' }, { ...a, bot:'other' }, { ...a, draftGroup:'other' }])
    assert.equal(voiceOffset(spoken, other, input), undefined)
  assert.equal(voiceOffset(spoken, a, '其他指令'), undefined)
  assert.equal(voiceOffset(writeDraft(spoken, a, { attachment:file }), a, input), undefined)
  const typed = writeDraft(spoken, a, {input:'给之萌发消息'})
  assert.equal(voiceOffset(writeDraft(typed, a, {input}), a, input), undefined)
  assert.equal(appendTranscript(typed, a, '', input, '过期的听写', true), typed)
})

test('a dictated suffix preserves a typed prefix and never leaves a truncated command', () => {
  const prefix = '📷 QQ  给之萌'
  const drafts = writeDraft([], a, {input:prefix})
  const input = prefix + ' 发消息说早安'
  const next = appendTranscript(drafts, a, prefix, prefix, ' 发消息说早安 ', true)
  assert.equal(readDraft(next,a)?.input, input)
  assert.equal(input.slice(voiceOffset(next,a,input)), '发消息说早安')
  assert.equal(appendTranscript(next, a, input, input, '你'.repeat(8000), true), next)
  const manual = appendTranscript([], b, '', '', '手工编辑后转到聊天', false)
  assert.equal(voiceOffset(manual,b,'手工编辑后转到聊天'), undefined)
})

test('unsent text and attachments follow only the originating local chat', () => {
  let drafts = writeDraft([], { ...a, history: ['never store history'] } as typeof a, { input: 'left' })
  drafts = writeDraft(drafts, a, { attachment: file })
  drafts = writeDraft(drafts, b, { input: 'right' })
  assert.equal(readDraft(drafts, b)?.attachment, undefined)
  assert.deepEqual(readDraft(drafts, a), { scope: a, input: 'left', attachment: file })
  assert.equal(readDraft(drafts, inbox), undefined)
  drafts = writeDraft(drafts, a, { input: (before) => (before === 'left' ? '' : before) })
  assert.equal(readDraft(drafts, a)?.attachment, file)
  drafts = writeDraft(drafts, a, { attachment: (before) => (before === file ? undefined : before) })
  assert.equal(readDraft(drafts, a), undefined)
  assert.equal(readDraft(drafts, b)?.input, 'right')
})

test('new chat scopes isolate model, project and digital employee drafts', () => {
  const drafts = writeDraft([], inbox, { input: 'draft' })
  for (const change of [
    { bot: 'helper' },
    { draftGroup: 'project' },
    { profile: 'online' },
    { id: 'sent' },
  ]) {
    assert.equal(readDraft(drafts, { ...inbox, ...change }), undefined)
  }
})

test('deletion drops orphan drafts and idle drafts have a bounded lifetime', () => {
  let drafts = writeDraft([], a, { input: 'a' })
  drafts = writeDraft(drafts, b, { input: 'b' })
  drafts = writeDraft(drafts, { ...inbox, bot: 'gone' }, { attachment: file })
  drafts = writeDraft(drafts, { ...inbox, draftGroup: 'gone' }, { input: 'group' })
  drafts = writeDraft(drafts, { ...inbox, profile: 'gone' }, { input: 'profile' })
  drafts = pruneDrafts(drafts, {
    history: [{ id: 'b' }],
    groups: [],
    bots: {},
    profile: 'offline',
    profiles: [],
  } as unknown as PhoneView)
  assert.equal(drafts.length, 1)
  assert.equal(readDraft(drafts, b)?.input, 'b')
  for (let i = 0; i < 30; i++) drafts = writeDraft(drafts, { ...inbox, id: String(i) }, { input: String(i) })
  assert.equal(drafts.length, 24)
  assert.equal(readDraft(drafts, b), undefined)
  assert.equal(readDraft(drafts, { ...inbox, id: '29' })?.input, '29')
})

test('only the same recreated window and composer can recover library input, with no pending action', () => {
  const session = createPhoneSession()
  const state = { ...a, groups: [], history: [] }
  const fields = { name: 'Draft', rules: 'Rules', focus: 'rules' as const }
  const target = { kind: 'project' as const }
  const first = session.library.start(state, target, fields)!
  first.update({ name: 'New title' })
  assert.equal(session.library.restore(state, false), undefined)
  for (const other of [b, { ...a, profile: 'other' }, { ...a, bot: 'bot' }])
    assert.equal(session.library.restore({ ...state, ...other }, true), undefined)
  const draft = session.library.restore(state, true)!
  assert.deepEqual(draft, { target, fields: { ...fields, name: 'New title' } })
  const next = session.library.start(state, target, draft.fields)!
  next.update({ rules: 'New instructions' })
  first.update({ rules: 'Old window' })
  first.discard()
  assert.equal(session.library.restore(state, true)?.fields.rules, 'New instructions')
  next.discard()
  assert.equal(session.library.restore(state, true), undefined)
  session.library.start(state, { kind: 'set' }, fields)
  session.close()
  assert.equal(session.library.restore(state, true), undefined)
})

test('removed or changed targets invalidate retained rename drafts', () => {
  const session = createPhoneSession()
  const state = {
    ...a,
    history: [{ id: 'a', title: 'Before' }],
    groups: [{ id: '1', name: 'First', kind: 'project', instructions: 'Some rules' }],
  } as unknown as PhoneView
  const fields = { name: 'New', rules: 'Updated', focus: 'name' as const }
  session.library.start(state, { kind: 'project', id: '1' }, fields)
  assert.ok(session.library.restore(state, true))
  assert.equal(session.library.restore({ ...state, groups: [] }, true), undefined)
  state.groups[0].instructions = 'Edited elsewhere'
  assert.equal(session.library.restore(state, true), undefined)
  session.library.start(state, { kind: 'chat', id: 'a' }, fields)
  assert.ok(session.library.restore(state, true))
  state.history[0].title = 'After'
  assert.equal(session.library.restore(state, true), undefined)
})

test('a new activity picks up live drafts without replaying a terminal or action', () => {
  const session = createPhoneSession()
  const observed: string[] = []
  const oldRoot = session.subscribe(() => observed.push('old'))
  session.visit('bots')
  session.update((drafts) => writeDraft(drafts, a, { input: 'fold' }))
  session.update((drafts) => writeDraft(drafts, a, { attachment: file }))
  const nextRoot = session.subscribe(() => observed.push('new'))
  assert.equal(session.landing(), 'bots')
  assert.equal(readDraft(session.snapshot(), a)?.input, 'fold')
  assert.equal(readDraft(session.snapshot(), a)?.attachment, file)
  assert.equal(readDraft(session.snapshot(), b), undefined)
  session.update((drafts) => writeDraft(drafts, a, { input: (s) => s + 'ed' }))
  oldRoot()
  assert.equal(readDraft(session.snapshot(), a)?.input, 'folded')
  session.update((s) => s)
  for (const page of ['draft', 'handoff', 'attach', 'terminal', 'rename', 'browser', 'confirm']) {
    session.visit('settings')
    session.visit(page)
    assert.equal(session.landing(), 'chat')
  }
  session.visit('tasks')
  session.close()
  assert.equal(session.landing(), 'chat')
  assert.equal(session.snapshot().length, 0)
  assert.deepEqual(observed, ['old', 'old', 'old', 'new', 'new'])
  nextRoot()
})

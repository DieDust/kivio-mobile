import test from 'node:test'
import assert from 'node:assert/strict'
import type { AppleThread } from './applePreferences'
import { prepareAppleTurn, type AppleTurn } from './appleTurn'
import { appleRevisionInput, reviseAppleThread } from './appleRevision'
const make = (id: number): AppleTurn => ({
  id,
  scope: 'a',
  question: 'query ' + id,
  reply: { text: 'answer ' + id, actions: [] },
  applied: [],
})
const old: AppleThread = {
  id: 'one',
  bot: 'work',
  folder: 'f',
  title: 'Project',
  turns: [make(1), make(2), make(3)],
  copied: { source: 's', version: 'v' },
}
const applied: AppleTurn = {
  ...make(4),
  reply: { text: 'saved', actions: [{ kind: 'project' }] },
  applied: [{ kind: 'project' }],
}
test('iOS deletes only a local pair, cleans the last empty thread, and rejects stale records', () => {
  assert.deepEqual(
    reviseAppleThread(old, 2, 'deleteTurn', 'id', 'branch')?.turns.map((t) => t.id),
    [1, 3],
  )
  assert.equal(reviseAppleThread({ ...old, turns: [make(1)] }, 1, 'deleteTurn', 'id', 'branch'), null)
  assert.equal(reviseAppleThread(old, 9, 'branch', 'id', 'branch'), undefined)
  assert.equal(old.turns.length, 3)
})
test('iOS fork cuts off future context, pending actions and source identity, retaining Bot and project', () => {
  const branch = reviseAppleThread(
    { ...old, turns: [applied, ...old.turns] },
    2,
    'branch',
    'other',
    'Branch · ',
  )!
  assert.equal(branch.id, 'other')
  assert.equal(branch.folder, 'f')
  assert.equal(branch.bot, 'work')
  assert.equal(branch.copied, undefined)
  assert.deepEqual(
    branch.turns.map((v) => v.id),
    [4, 1, 2],
  )
  assert.deepEqual(branch.turns[0].applied, [])
  assert.deepEqual(branch.turns[0].reply.actions, [])
})
test('a fork, a second fork and an explicit rewrite keep private results out of future prompts', () => {
  for (const source of [
    { ...make(1), attachment: 'private' },
    { ...make(1), reply: { text: '12345', actions: [{ kind: 'sms' as const, phone: '12345', text: 'hi' }] } },
  ]) {
    const thread = { ...old, turns: [source] }
    const fork = reviseAppleThread(thread, 1, 'branch', 'f1', 'Branch · ')!
    const again = reviseAppleThread(fork, 1, 'branch', 'f2', 'Branch · ')!
    const rewritten = reviseAppleThread(thread, 1, 'regenerate', 'r', 'Branch · ', make(5))!
    for (const saved of [fork, again, rewritten]) {
      const row = JSON.parse(JSON.stringify(saved.turns.at(-1)))
      assert.equal(row.privateResult, true)
      assert.deepEqual(row.reply.actions, [])
      assert.equal(row.attachment, undefined)
      assert.equal(prepareAppleTurn('next', undefined, 'a', row)?.input, 'next')
      assert.equal(appleRevisionInput([row], row, 'a')?.mode, 'rewrite')
    }
  }
})
test('repeated forks do not turn imports, actions or interrupted instructions into ordinary memory', () => {
  const changed = { ...make(4), question: 'old operation\n\ncurrent', currentRequest: 'current' }
  const original = { ...old, turns: [{ ...make(1), imported: true }, { ...applied, id: 2 },
    { ...make(3), procedure: ['a'] }, changed] }
  const branch = reviseAppleThread(original, 4, 'branch', 'other', 'Branch · ')!
  const again = reviseAppleThread(branch, 4, 'branch', 'new', 'Branch · ')!
  assert.equal(again.turns[0].imported, true)
  assert.equal(again.turns[1].privateResult, true)
  assert.equal(again.turns[2].privateResult, true)
  assert.equal(again.turns[3].currentRequest, 'current')
  assert.equal(appleRevisionInput(again.turns, again.turns[3], 'a')!.input, 'current')
  const next = prepareAppleTurn('query?', undefined, 'a', again.turns[3], again.turns)!
  assert.doesNotMatch(next.input, /old operation|query [123]|answer [123]/)
})

test('iOS re-roll only replaces latest text, makes a branch for older answers, rejects actions and scope changes', () => {
  assert.equal(reviseAppleThread(old, 3, 'regenerate', 'other', 'Branch · ', make(5))?.id, 'one')
  assert.equal(reviseAppleThread(old, 2, 'regenerate', 'other', 'Branch · ', make(5))?.id, 'other')
  assert.equal(reviseAppleThread(old, 3, 'regenerate', 'other', 'Branch · ', applied), undefined)
  assert.equal(appleRevisionInput(old.turns, old.turns[1], 'other'), undefined)
  const input = appleRevisionInput(old.turns, old.turns[1], 'a')!
  assert.equal(input.mode, 'ask')
  assert.ok(
    input.input.includes('answer 1') && !input.input.includes('answer 2') && !input.input.includes('answer 3'),
  )
  assert.deepEqual(appleRevisionInput([applied], applied, 'a'), { mode: 'rewrite', input: 'saved' })
})

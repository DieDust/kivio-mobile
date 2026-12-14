import test from 'node:test'
import assert from 'node:assert/strict'
import { compareMemory, keepMemoryOpen } from './memoryDraft'

const base = { content: 'initial', signature: '1' }
const theirs = { content: 'desktop', signature: '2' }
const draft = { base, text: 'phone' }

test('a changed remote version requires review before saving, including a second concurrent edit', () => {
  assert.equal(compareMemory(base).state, 'clean')
  assert.deepEqual(compareMemory(base, draft), {
    state: 'edited',
    write: { content: 'phone', signature: '1' },
  })
  assert.deepEqual(compareMemory(theirs, draft), { state: 'conflict' })
  const reviewed = { base: theirs, text: 'desktop and phone' }
  assert.deepEqual(compareMemory(theirs, reviewed), {
    state: 'edited',
    write: { content: 'desktop and phone', signature: '2' },
  })
  assert.deepEqual(compareMemory({ content: 'new', signature: '3' }, reviewed), { state: 'conflict' })
  assert.equal(draft.text, 'phone')
})

test('a read after ambiguous delivery converges on identical content without replay', () => {
  assert.deepEqual(compareMemory({ content: draft.text, signature: '2' }, draft), { state: 'clean' })
  assert.deepEqual(compareMemory({ content: base.content, signature: '4' }, draft), {
    state: 'edited',
    write: { content: draft.text, signature: '4' },
  })
  assert.equal(compareMemory({ content: '', signature: '2' }, draft).state, 'conflict')
})

test('memory stays mounted across transient losses but not loss of authorization, capability or version', () => {
  for (const status of ['offline', 'connecting'] as const)
    assert.ok(keepMemoryOpen({ status, full: false }))
  assert.ok(keepMemoryOpen({ status: 'online', full: true }))
  assert.equal(keepMemoryOpen({ status: 'online', full: false }), false)
  for (const status of ['revoked', 'login', 'approval', 'upgrade'] as const)
    assert.equal(keepMemoryOpen({ status, full: true }), false)
})

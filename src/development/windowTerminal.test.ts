import assert from 'node:assert/strict'
import test from 'node:test'
import { terminalWindows, type TerminalTarget } from './windowTerminal'

const target: TerminalTarget = {
  phoneDock: 'terminal',
  hostId: 'pc',
  phoneEnvironment: 'workspace',
  phonePeer: 'host-key',
  conversationId: 'thread',
}
const view = { target, workdir: '/src', sessionId: 'old-pty', font: 16 }

test('recreation carries only a scoped PTY and view settings; no commands in the navigation payload', () => {
  const open = terminalWindows()
  const first = open('first')
  const teardown = first.attach()
  const remove = first.display(view)
  teardown()
  remove?.()
  const transitional = open('first')
  transitional.attach()
  assert.ok(transitional.restoring())
  const next = open('first')
  assert.ok(next.recreated)
  assert.deepEqual(next.initial, target)
  assert.deepEqual(next.prior({ ...target }, '/src'), view)
  assert.equal(next.prior(target, '/other'), undefined)
  assert.equal(next.prior(undefined, '/src'), undefined)
  for (const field of ['hostId', 'phoneEnvironment', 'phonePeer', 'conversationId'])
    assert.equal(next.prior({ ...target, [field]: 'different' }, '/src'), undefined)
  next.cancel()
  assert.equal(next.prior(target, '/src'), undefined)
})

test('a fresh window, process launch, Back and a missing peer never reopen the previous shell', () => {
  const open = terminalWindows()
  const first = open('window')
  first.attach()
  first.workspace(true)
  const back = first.display(view)
  assert.equal(open().initial, undefined)
  assert.equal(open('other').initial, undefined)
  assert.equal(terminalWindows()('window').initial, undefined)
  back?.()
  assert.equal(open('window').initial, undefined)
  assert.equal(open('window').desktop, true)
  assert.equal(open('new').desktop, false)
  first.workspace(false)
  assert.equal(open('window').desktop, false)
  first.display({ ...view, target: { ...target, phonePeer: '' } })
  assert.equal(open('window').initial, undefined)
})

test('a resized Android window only resumes its own mobile conversation, never a different window', () => {
  const open = terminalWindows()
  const first = open('one')
  first.attach()
  first.workspace(true)
  const chat = { hostId: 'pc', phoneEnvironment: 'test', phonePeer: 'peer', conversationId: 'thread' }
  first.observePage(chat)
  assert.equal(open('another').mobile, undefined)
  assert.equal(terminalWindows()('one').mobile, undefined)
  const resized = open('one')
  assert.deepEqual(resized.mobile, chat)
  assert.equal(resized.initial, undefined)
  resized.attach()
  first.workspace(false)
  assert.deepEqual(open('one').mobile, chat)
  resized.workspace(false)
  assert.equal(open('one').mobile, undefined)
})

test('overlapping React roots cannot clear the new session; consume only on the first matching visit', () => {
  const open = terminalWindows()
  const first = open('activity')
  const close = first.attach()
  const remove = first.display(view)
  const next = open('activity')
  next.attach()
  next.display({ ...view, sessionId: 'new-pty' })
  close()
  remove?.()
  assert.equal(next.prior(target, '/src'), undefined)
  assert.equal(open('activity').prior(target, '/src')?.sessionId, 'new-pty')
})

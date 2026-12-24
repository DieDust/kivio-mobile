import test from 'node:test'
import assert from 'node:assert/strict'
import type { Host, Thread } from '../core/types'
import { agentSessions } from './phonePlaces'
import { localWork, makeWorkSnapshot, openSavedWork, savedTarget } from './savedWork'

const fixture = () =>
  ({
    key: 'route',
    hostKeyId: 'peer',
    environmentId: 'host',
    status: 'offline',
    threads: ['draft', 'queued', 'review'].map((id, i) => ({ id, updatedAt: i })),
    chats: { draft: { id: 'draft' }, queued: { id: 'queued' }, review: { id: 'review' } },
    drafts: { draft: 'not for display', other: 'not downloaded', review: 'still typing' },
    deliveries: [
      { conversationId: 'queued', state: 'queued', command: 'chat_send_message' },
      { conversationId: 'review', state: 'paused', command: 'chat_send_message', text: 'await confirmation' },
      { conversationId: 'review', state: 'queued', command: 'chat_send_message' },
      { conversationId: 'unknown', state: 'unknown', command: 'chat_send_message' },
      { conversationId: 'admin', state: 'paused', command: 'other', text: 'never retry' },
    ],
  }) as unknown as Host

test('phone shows only recovery status for local material on this computer', () => {
  const host = fixture()
  assert.deepEqual(
    [...localWork(host)],
    [
      ['draft', 'draft'],
      ['review', 'review'],
      ['queued', 'queued'],
    ],
  )
  const target = savedTarget(host, 'review')
  assert.deepEqual(openSavedWork(host, target), {
    name: 'chat',
    hostId: 'route',
    phonePeer: 'peer',
    phoneEnvironment: 'host',
    conversationId: 'review',
  })
  assert.equal(openSavedWork(host, savedTarget(host, 'unrelated')), undefined)
  assert.equal(openSavedWork({ ...host, drafts: {} }, savedTarget(host, 'draft')), undefined)
  for (const status of ['approval', 'login', 'mismatch', 'upgrade', 'revoked'] as const) {
    assert.equal(localWork({ ...host, status }).size, 0)
    assert.equal(openSavedWork({ ...host, status }, target), undefined)
  }
  for (const changed of [
    { key: 'else' },
    { environmentId: 'other' },
    { hostKeyId: 'other' },
    { hostKeyId: undefined },
    { threads: [{ id: 'review', archived: true } as Thread] },
    { chats: {} },
  ]) {
    assert.equal(openSavedWork({ ...host, ...changed }, target), undefined)
  }
  for (const extra of [
    { phoneDock: 'terminal' as const },
    { phoneBotId: 'bot' },
    { phoneNew: true },
    { interactionId: 'approve' },
    { runId: 'run' },
  ])
    assert.equal(openSavedWork(host, { ...target, ...extra }), undefined)
})

test('new tokens and keystrokes do not rerender the workspace list', () => {
  const read = makeWorkSnapshot(),
    host = fixture()
  const first = read(host)
  assert.equal(first, read({ ...host, drafts: { ...host.drafts, draft: 'changed' } }))
  assert.equal(first, read({ ...host, chats: { ...host.chats } }))
  const next = read({ ...host, drafts: {} })
  assert.notEqual(next, first)
  assert.equal(next.has('draft'), false)
  assert.equal(read(undefined).size, 0)
})

test('reviews precede drafts, and do not claim to be desktop approvals', () => {
  const h = fixture()
  h.status = 'online'
  h.pending = []
  const rows = agentSessions(h, h.threads, localWork(h))
  assert.equal(rows[0].thread.id, 'review')
  assert.equal(rows[0].request, undefined)
})

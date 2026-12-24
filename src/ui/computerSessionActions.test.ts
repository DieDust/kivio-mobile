import test from 'node:test'
import assert from 'node:assert/strict'
import type { Host, State, Thread } from '../core/types'
import { applyComputerSessionAction, computerSession, computerSessionTarget } from './computerSessionActions'

function setup(changes: Partial<Thread> = {}, grant: Partial<Host> = {}) {
  const thread: Thread = {
    id: 'chat', title: 'Release', createdAt: 10, updatedAt: 12, projectId: 'app', ...changes,
  }
  const host = {
    key: 'direct', kind: 'direct', environmentId: 'one', hostKeyId: 'A', label: 'Studio',
    status: 'online', directoryReady: true, writable: true, full: true,
    capabilities: { commandReceipts: true, commandStatusLookup: true },
    bots: [], threads: [thread], pending: [], chats: {}, drafts: {}, uploads: {}, deliveries: [],
    ...grant,
  } as Host
  const state: State = { ready: true, hosts: [host], account: null }
  const calls: unknown[][] = []
  const record = (action: string) => async (...args: unknown[]) => { calls.push([action, ...args]) }
  const api = {
    snapshot: () => state,
    renameConversation: record('rename'),
    pinConversation: record('pin'),
    archiveConversation: record('archive'),
    deleteConversation: record('delete'),
  }
  const target = computerSessionTarget(host, thread)
  return { api, target, state, host, thread, calls }
}

test('dispatches the selected remote session and waits for a successful receipt', async () => {
  const { api, target, calls } = setup()
  assert.equal(await applyComputerSessionAction(api, target, { type: 'rename', title: '  发布计划  ' }), true)
  assert.equal(await applyComputerSessionAction(api, target, { type: 'pin' }), true)
  assert.equal(await applyComputerSessionAction(api, target, { type: 'archive', confirmed: true }), true)
  assert.equal(await applyComputerSessionAction(api, target, { type: 'delete', confirmed: true }), true)
  assert.deepEqual(calls, [
    ['rename', 'direct', 'chat', '发布计划'],
    ['pin', 'direct', 'chat', true],
    ['archive', 'direct', 'chat', true],
    ['delete', 'direct', 'chat'],
  ])
  api.pinConversation = async () => { throw new Error('REJECTED') }
  await assert.rejects(applyComputerSessionAction(api, target, { type: 'pin' }), /REJECTED/)
})

test('unpins set conversations, requires a project or set for pinning and never copies fallback titles', async () => {
  const { api, target, calls } = setup({ projectId: undefined, setId: 'board', pinned: true })
  assert.equal(await applyComputerSessionAction(api, target, { type: 'pin' }), true)
  assert.deepEqual(calls, [['pin', 'direct', 'chat', false]])
  const loose = setup({ projectId: undefined, title: ' ' })
  assert.equal(computerSession(loose.state, loose.target, loose.api)?.copy, false)
  assert.equal(await applyComputerSessionAction(loose.api, loose.target, { type: 'pin' }), false)
  assert.deepEqual(loose.calls, [])
})

test('never sends invalid or unconfirmed edits, including to Bot home conversations', async () => {
  const { api, host, target, calls } = setup()
  for (const title of ['   ', '  Release', 'A'.repeat(241)])
    assert.equal(await applyComputerSessionAction(api, target, { type: 'rename', title }), false)
  for (const type of ['archive', 'delete'] as const)
    assert.equal(await applyComputerSessionAction(api, target, { type, confirmed: false }), false)
  host.bots.push({ id: 'bot', name: 'Home', homeConversationId: target.id, updatedAt: 2 })
  for (const type of ['archive', 'delete'] as const)
    assert.equal(await applyComputerSessionAction(api, target, { type, confirmed: true }), false)
  assert.deepEqual(calls, [])
})

test('rechecks identity and online state without following a replacement connection', async () => {
  const { api, state, host, target, calls } = setup()
  state.routes = [host]
  for (const change of [
    { key: 'other' }, { kind: 'link' }, { environmentId: 'two' }, { hostKeyId: 'B' }, { hostKeyId: undefined },
    { status: 'connecting' }, { status: 'offline' }, { status: 'revoked' }, { directoryReady: false }, { threads: [] },
  ] satisfies Partial<Host>[]) {
    state.hosts = [{ ...host, ...change }]
    assert.equal(computerSession(state, target, api), undefined)
    assert.equal(await applyComputerSessionAction(api, target, { type: 'delete', confirmed: true }), false)
  }
  state.hosts = [host]
  state.ready = false
  assert.equal(computerSession(state, target, api), undefined)
  assert.deepEqual(calls, [])
})

test('a moved, replaced, archived or edited thread cannot inherit an open confirmation', async () => {
  const { api, host, thread, target, calls } = setup()
  for (const change of [
    { id: 'copy' }, { createdAt: 11 }, { archived: true }, { projectId: 'elsewhere' },
    { setId: 'set' }, { botId: 'bot' }, { title: 'Updated' }, { pinned: true },
  ]) {
    host.threads = [{ ...thread, ...change }]
    assert.equal(await applyComputerSessionAction(api, target, { type: 'archive', confirmed: true }), false)
  }
  assert.deepEqual(calls, [])
})

test('read-only views retain the title while losing writes and the terminal; scoped writers can rename', async () => {
  const { api, state, host, target, calls } = setup()
  assert.equal(computerSession(state, target, api)?.terminal, true)
  assert.equal(computerSession(state, target, {})?.rename, false)
  for (const change of [
    { writable: false }, { capabilities: { commandReceipts: true } }, { capabilities: { commandStatusLookup: true } },
  ]) {
    state.hosts = [{ ...host, ...change }]
    const menu = computerSession(state, target, api)
    assert.equal(menu?.copy, true)
    assert.equal(menu?.terminal, false)
    assert.equal(menu?.rename, false)
    assert.equal(menu?.pin, false)
    assert.equal(menu?.archive, false)
    assert.equal(menu?.delete, false)
    assert.equal(await applyComputerSessionAction(api, target, { type: 'pin' }), false)
  }
  assert.deepEqual(calls, [])
  const scoped = setup({}, { full: false, hostKeyId: undefined })
  assert.equal(computerSession(scoped.state, scoped.target, scoped.api)?.terminal, false)
  assert.equal(await applyComputerSessionAction(scoped.api, scoped.target, { type: 'rename', title: 'New' }), true)
})

test('protects in-flight work and drafts created after the menu opened', async () => {
  const { api, state, host, thread, target, calls } = setup()
  for (const change of [
    { threads: [{ ...thread, status: 'running' }] },
    { drafts: { chat: 'Draft' } },
    { uploads: { chat: [{ name: 'image', mimeType: 'image/png', base64: 'data' }] } },
    { pending: [{ conversationId: 'chat', kind: 'input', interactionId: 'ask', runId: 'run', createdAt: 1 }] },
    ...(['queued', 'sending', 'paused', 'unknown'] as const).map((state) => ({
      deliveries: [{ id: 'd', command: 'chat_send_message', createdAt: 3, conversationId: 'chat', state }],
    })),
  ] satisfies Partial<Host>[]) {
    state.hosts = [{ ...host, ...change }]
    for (const type of ['archive', 'delete'] as const)
      assert.equal(await applyComputerSessionAction(api, target, { type, confirmed: true }), false)
  }
  assert.deepEqual(calls, [])
})

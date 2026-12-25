import assert from 'node:assert/strict'
import test from 'node:test'
import type { Delivery, Host, State } from '../core/types'
import { initialApplePrefs, restoreApplePrefs, type ApplePrefs } from './applePreferences'
import { reserveProject, settleProject, watchProjectSend } from './appleProjectReceipt'
import { prepareAppleTurn } from './appleTurn'
import { reviseAppleThread } from './appleRevision'
import {
  appendShortcutText, createIntentDrafts, draftLifetime, shortcutScope,
  type DraftDispatch, type DraftListener, type DraftReview,
} from './intentDrafts'

const at = 1000
const key = { thread: 'thread', scope: 'scope', turn: 1, token: 'token' }
const item = { kind: 'project' } as const
const prompt = '在电脑项目里检查构建'
const draft = { action: 'new', draft: prompt }
const page = { name: 'new' as const, projectId: 'private-project', hostId: 'private-host' }
const host = { key: page.hostId, environmentId: 'env', hostKeyId: 'key', writable: true, status: 'online' as const }
const target: DraftDispatch = {
  kind: 'sending', hostId: page.hostId, projectId: page.projectId, scope: shortcutScope(host, page),
  conversationId: 'desktop-chat', messageId: 'desktop-message',
}
const entry: Delivery = {
  id: 'entry', command: 'chat_send_message', state: 'accepted', createdAt: at,
  conversationId: target.conversationId, messageId: target.messageId,
}
const first = (prefs: ApplePrefs) => prefs.threads[0].turns[0]
function initial(): ApplePrefs {
  return { ...initialApplePrefs(), threads: [{ id: key.thread, title: 'local', bot: '', turns: [
    { id: key.turn, scope: key.scope, question: prompt, reply: { text: '', actions: [item] }, applied: [] },
  ] }] }
}
function editor(report: DraftListener, now = () => at) {
  const drafts = createIntentDrafts(now)
  const ticket = drafts.open(draft, report)!.draftTicket!
  assert.equal(drafts.takeForDevice(ticket), undefined)
  assert.ok(drafts.bind(ticket, host, page))
  let tracked!: DraftReview
  assert.equal(drafts.take(ticket, host, page, value => { tracked = value }), prompt)
  assert.equal(drafts.take(ticket, host, page), undefined)
  return tracked
}
function desktop() {
  const current = { ...host, chats: {}, deliveries: [] } as unknown as Host
  const listeners = new Set<() => void>()
  return {
    current, listeners,
    snapshot: () => ({ hosts: [current] } as State),
    subscribe(fn: () => void) { listeners.add(fn); return () => { listeners.delete(fn) } },
    events(...entries: Delivery[]) {
      current.deliveries = entries
      for (const listener of listeners) listener()
    },
  }
}

test('a tracked ticket stays local, cancels once, expires and cannot change computer', () => {
  let time = at
  const drafts = createIntentDrafts(() => time)
  const events: string[] = []
  const report: DraftListener = event => { events.push(event.kind) }
  assert.equal(drafts.open({ ...draft, action: 'device' }, report), undefined)
  const start = () => {
    const route = drafts.open(draft, report)!
    assert.deepEqual(Object.keys(route).sort(), ['draftTicket', 'quick'])
    return route.draftTicket!
  }
  const id = start()
  drafts.cancel(id)
  drafts.cancel(id)
  const changed = start()
  assert.ok(drafts.bind(changed, host, page))
  assert.equal(drafts.take(changed, { ...host, hostKeyId: 'new' }, page, () => assert.fail()), undefined)
  const expired = start()
  time += draftLifetime
  assert.equal(drafts.pending(expired), false)
  assert.deepEqual(events, ['cancelled', 'changed', 'expired'])
})

test('keep original, unrelated send, changed text or destination cannot submit the phone card', () => {
  const states: string[] = []
  const record: DraftListener = event => { states.push(event.kind) }
  const keep = editor(record)
  keep.discard()
  keep.loaded(prompt)
  keep.sending(prompt, target)
  editor(record).sending('other', target)
  for (const [text, scope] of [['other', target.scope], [prompt, 'other']]) {
    const current = editor(record)
    current.loaded(prompt)
    current.sending(text, { ...target, scope })
    current.sending(prompt, target)
  }
  let time = at
  const late = editor(record, () => time)
  late.loaded(prompt)
  time += draftLifetime
  late.sending(prompt, target)
  assert.deepEqual(states, ['cancelled', 'cancelled', 'loaded', 'changed', 'loaded', 'changed', 'loaded', 'expired'])
})

test('replacement in the same project never lets old controls or timer settle the new card', () => {
  const tickets = createIntentDrafts(() => at)
  const events: string[] = []
  function load(label: string) {
    const id = tickets.open(draft, event => events.push(label + '-' + event.kind))!.draftTicket!
    assert.ok(tickets.bind(id, host, page))
    let review!: DraftReview
    tickets.take(id, host, page, incoming => { review = incoming })
    return review
  }
  const previous = load('old')
  const latest = load('new')
  assert.notEqual(previous.id, latest.id)
  previous.discard('changed')
  latest.loaded(prompt)
  previous.discard('expired')
  previous.sending(prompt, target)
  latest.sending(prompt, target)
  assert.deepEqual(events, ['old-changed', 'new-loaded', 'new-sending'])
})

test('only a real matching journal receipt applies a merged handoff, even if it was offline first', () => {
  const pc = desktop()
  let prefs = reserveProject(initial(), key, item, at)
  const record = (next: Parameters<typeof settleProject>[2]) => { prefs = settleProject(prefs, key, next, at) }
  const current = editor(event => {
    if (event.kind !== 'sending') return record(event.kind)
    record('checking')
    watchProjectSend(pc, event, at, record, () => at)
  })
  const merged = appendShortcutText('private desktop draft', prompt)!
  assert.equal(first(prefs).project?.state, 'choosing')
  current.loaded(merged)
  assert.equal(first(prefs).project?.state, 'loaded')
  assert.deepEqual(first(prefs).applied, [])
  current.sending(merged, target)
  current.sending(merged, target)
  assert.equal(pc.listeners.size, 1)
  for (const state of ['queued', 'paused', 'sending', 'unknown'] as const) {
    pc.events({ ...entry, state }, { ...entry, messageId: 'other' },
      { ...entry, conversationId: 'other' }, { ...entry, command: 'chat_create_conversation' })
    assert.equal(first(prefs).project?.state, 'checking')
    assert.equal(first(prefs).applied.length, 0)
  }
  pc.events(entry)
  assert.equal(pc.listeners.size, 0)
  assert.equal(first(prefs).project?.state, 'submitted')
  assert.deepEqual(first(prefs).applied, [item])
  assert.doesNotMatch(JSON.stringify(prefs), /private-|desktop-|private desktop draft/)
  assert.equal(prepareAppleTurn('next', undefined, key.scope, first(prefs))?.input, 'next')
  const fork = reviseAppleThread(prefs.threads[0], key.turn, 'branch', 'new', '')!
  assert.equal(fork.turns[0].project, undefined)
  assert.deepEqual(fork.turns[0].applied, [])
  assert.deepEqual(prefs.books, {})
})

test('the server user message can confirm a send without a journal, never an assistant echo', () => {
  const pc = desktop()
  const result: string[] = []
  const messages = [{ role: 'assistant', id: target.messageId }]
  pc.current.chats = { [target.conversationId]: { messages } } as unknown as Host['chats']
  watchProjectSend(pc, target, at, value => result.push(value), () => at)
  assert.deepEqual(result, [])
  messages[0].role = 'user'
  pc.events()
  assert.deepEqual(result, ['submitted'])
  assert.equal(pc.listeners.size, 0)
})

test('changed host, rejected message, clock reversal and expiry close the observer without a resend', () => {
  for (const event of ['host', 'rejected', 'past', 'expired']) {
    let time = at
    const pc = desktop()
    const result: string[] = []
    watchProjectSend(pc, target, at, value => result.push(value), () => time)
    if (event === 'host') pc.current.environmentId = 'other'
    if (event === 'past') time--
    if (event === 'expired') time += draftLifetime
    pc.events({ ...entry, state: event === 'rejected' ? 'rejected' : 'accepted' })
    pc.events(entry)
    assert.deepEqual(result, ['unknown'])
    assert.equal(pc.listeners.size, 0)
  }
})

test('a receipt belongs to a single original card and cannot be replayed or revived after restart', () => {
  const state = initial()
  assert.equal(reserveProject(state, key, { ...item }, at), state)
  const imported = initial()
  first(imported).imported = true
  assert.equal(reserveProject(imported, key, item, at), imported)
  const choosing = reserveProject(state, key, item, at)
  assert.equal(first(restoreApplePrefs(JSON.stringify(choosing))).project?.state, 'cancelled')
  assert.equal(reserveProject(choosing, { ...key, token: 'again' }, item, at), choosing)
  assert.equal(settleProject(choosing, key, 'submitted', at), choosing)
  const loaded = settleProject(choosing, key, 'loaded', at)
  assert.equal(settleProject(loaded, key, 'submitted', at), loaded)
  const checking = settleProject(loaded, key, 'checking', at)
  for (const other of [{ token: 'new' }, { thread: 'new' }, { turn: 2 }, { scope: 'new' }])
    assert.equal(settleProject(checking, { ...key, ...other }, 'submitted', at), checking)
  const unknown = restoreApplePrefs(JSON.stringify(checking))
  assert.equal(first(unknown).project?.state, 'unknown')
  assert.equal(settleProject(unknown, key, 'submitted', at), unknown)
  assert.equal(reserveProject(unknown, { ...key, token: 'new' }, first(unknown).reply.actions[0], at), unknown)
  assert.equal(first(settleProject(checking, key, 'submitted', at + draftLifetime)).project?.state, 'unknown')
  const sent = restoreApplePrefs(JSON.stringify(settleProject(checking, key, 'submitted', at)))
  assert.equal(first(sent).applied[0], first(sent).reply.actions[0])
  assert.equal(reserveProject(sent, { ...key, token: 'new' }, first(sent).reply.actions[0], at), sent)
  assert.equal(settleProject(sent, key, 'unknown', at), sent)
})

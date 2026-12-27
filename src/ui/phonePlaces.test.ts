import test from 'node:test'
import assert from 'node:assert/strict'
import type { Host, Pending, Thread } from '../core/types'
import { applyDirectory } from '../core/directory'
import {
  afterRemovingRoute,
  agentSessions,
  computerRows,
  readDirectory,
  savedWorkspaceSections,
  folderToggles,
  writableDirectory,
  sessionPreview,
  defaultPlace,
  deviceChoices,
  switchedDevice,
  homeFor,
  hostFor,
  launchPhone,
  newDesktopChat,
  place,
  readPlace,
  rootTab,
  samePlace,
  workspaceChoices,
  workspaceSections,
  workspaceCounts,
  workspaceIndexChange,
  workspacePhase,
  workspaces,
} from './phonePlaces'
import { mobileWindowPage, resolveTarget } from './routes'
import { localWork, openSavedWork, savedTarget } from './savedWork'

test('workspace reconnect hides stale controls while identity and directory are pending', () => {
  const status = (s: Host['status'], ready = false) => computer({ status: s, directoryReady: ready })
  assert.equal(workspacePhase(undefined, true), 'removed')
  assert.equal(workspacePhase(status('connecting'), true), 'connecting')
  assert.equal(workspacePhase(status('offline'), false, true), 'connecting')
  assert.equal(workspacePhase(status('offline'), false), 'offline')
  assert.equal(workspacePhase(status('online'), true), 'syncing')
  assert.equal(workspacePhase(status('online', true), true), 'missing')
  assert.equal(workspacePhase(status('online', true), false), 'ready')
  for (const s of ['mismatch', 'revoked', 'approval', 'login', 'upgrade'] as const) {
    assert.equal(workspacePhase(status(s, true), true, true), 'attention')
  }
})

test('tablet workspace search omits empty computers, handles aliases and does not leak offline results', () => {
  const hosts = [computer(), computer({ key: 'test', status: 'offline', label: 'QA' })]
  const entries = workspaceSections(hosts, 'All', 'studio kIvIo')
  assert.equal(entries.length, 1)
  assert.deepEqual(
    entries[0].items.map((x) => x.at.id),
    ['s', 'a', 'b'],
  )
  assert.equal(workspaceSections(hosts, 'All', 'QA kivio').length, 0)
  assert.equal(workspaceSections(hosts, 'All', 'no-match').length, 0)
  assert.equal(workspaceSections(hosts, 'All', 'QA')[0].items.length, 1)
  assert.equal(workspaceSections([computer({ directoryReady: false })], 'All', 'kivio').length, 0)
})

test('All chats in the tablet index resets grouped tabs, including on the same computer', () => {
  const first = computer({ threads: [thread('loose', 1, { projectId: undefined })] })
  const second = computer({ key: 'two', environmentId: 'other', hostKeyId: 'second' })
  const all = place(first)
  assert.equal(workspaceIndexChange(all, all), undefined)
  for (const kind of ['project', 'set'] as const) {
    const folder = place(first, kind, kind === 'project' ? 'a' : 's')
    assert.equal(workspaceIndexChange(folder, folder, kind), undefined)
    assert.deepEqual(workspaceIndexChange(folder, all, 'recent'), { workspace: folder, computerDirectory: kind })
    assert.deepEqual(workspaceIndexChange(place(second), folder, kind), {
      workspace: place(second), computerDirectory: 'recent',
    })
    assert.deepEqual(ids(computerList(first, kind)), [])
    const next = workspaceIndexChange(all, all, kind)
    assert.deepEqual(next, { workspace: all, computerDirectory: 'recent' })
    assert.deepEqual(ids(computerList(first, next.computerDirectory, next.workspace)), ['loose'])
  }
})

test('workspace counts omit archives and unavailable computer metadata', () => {
  const host = computer({
    threads: [
      { projectId: 'app', setId: 'work' },
      { archived: true, projectId: 'app' },
    ] as Thread[],
  })
  const n = workspaceCounts(host)
  assert.equal(n(place(host)), 1)
  assert.equal(n(place(host, 'project', 'app')), 1)
  assert.equal(n(place(host, 'set', 'work')), 1)
  for (const unavailable of [
    computer({ status: 'revoked' }),
    computer({ status: 'offline' }),
    computer({ status: 'connecting' }),
    computer({ directoryReady: false }),
  ]) assert.equal(workspaceCounts(unavailable)(place(unavailable)), 0)
})

test('tablet counts match full recent, project and set lists, excluding bots and their home chats', () => {
  const host = computer({
    sets: [{ id: 'a', name: 'Same' }, { id: 'b', name: 'Only bots' }],
    bots: [{ id: 'team', homeConversationId: 'home' }] as Host['bots'],
    threads: [
      ...Array.from({ length: 6 }, (_, i) => thread('regular' + i, i)),
      thread('dual', 7, { setId: 'a' }),
      thread('loose', 8, { projectId: undefined }),
      thread('set', 9, { setId: 'a', projectId: undefined }),
      thread('bot', 10, { botId: 'team', projectId: 'b', setId: 'b' }),
      thread('home', 11, { projectId: 'b', setId: 'b' }),
      thread('archived', 12, { archived: true, setId: 'a' }),
    ],
  })
  const count = workspaceCounts(host)
  assert.equal(count(place(host)), 9)
  assert.equal(count(place(host)), ids(computerList(host)).length)
  assert.equal(count(place(host, 'project', 'a')), 7)
  assert.equal(count(place(host, 'set', 'a')), 2)
  for (const kind of ['project', 'set'] as const) {
    assert.equal(count(place(host, kind, 'b')), 0)
    for (const row of computerList(host, kind)) {
      if (row.type !== 'folder') continue
      assert.equal(count(row.at), row.count)
      assert.equal(count(row.at), ids(computerList(host, 'recent', row.at)).length)
    }
  }
})

test('offline projects and sets omit bot work while all saved work retains a separate bot section', () => {
  const host = computer({
    bots: [{ id: 'team', homeConversationId: 'home' }] as Host['bots'],
    threads: [
      thread('ordinary', 1, { projectId: 'a', setId: 's' }),
      thread('bot', 2, { projectId: 'a', setId: 's', botId: 'team' }),
      thread('home', 3, { projectId: 'a', setId: 's' }),
      thread('archived', 4, { archived: true }),
      thread('missing', 5),
    ],
    chats: {}, drafts: {}, directoryReady: false,
  })
  for (const row of host.threads) {
    host.drafts[row.id] = 'saved locally'
    if (row.id !== 'missing') host.chats[row.id] = {
      ...row, messages: [], hasMore: false, subagents: [], revision: 1,
    }
  }
  const read = (at = place(host)) => savedWorkspaceSections(workspaces([host], at), localWork(host))
    .map(({ key, data }) => [key, data.map((row) => row.id)])
  for (const status of ['offline', 'connecting'] as const) {
    host.status = status
    assert.deepEqual(read(place(host, 'project', 'a')), [['chats', ['ordinary']]])
    assert.deepEqual(read(place(host, 'set', 's')), [['chats', ['ordinary']]])
    assert.deepEqual(read(place(host, 'project', 'b')), [])
    assert.deepEqual(read(), [['chats', ['ordinary']], ['bots', ['home', 'bot']]])
    delete host.drafts.ordinary
    assert.deepEqual(read(place(host, 'project', 'a')), [])
    assert.deepEqual(read(), [['bots', ['home', 'bot']]])
    for (const id of ['home', 'bot']) {
      assert.equal(openSavedWork(host, savedTarget(host, id))?.name, 'chat')
      assert.equal(host.drafts[id], 'saved locally')
    }
    host.drafts.ordinary = 'saved locally'
  }
  host.status = 'revoked'
  assert.deepEqual(read(), [])
})

test('a Link bot update and a repeated desktop snapshot keep both directory panes in sync', () => {
  const snapshot = {
    snapshotSequence: 1,
    projects: [{ id: 'project', name: 'Desktop' }],
    sets: [{ id: 'set', name: 'Work' }],
    bots: [],
    threads: ['chat', 'home'].map(id => thread(id, 3, { projectId: 'project', setId: 'set' })),
  }
  const initial = applyDirectory(undefined, { type: 'shell_snapshot', snapshot })
  const bot = { id: 'assistant', name: 'Helper', homeConversationId: 'home', updatedAt: 5 }
  const changed = applyDirectory(initial, {
    type: 'shell_event',
    event: { sequence: 2, aggregateKind: 'bot', aggregateId: bot.id, eventType: 'bot.updated', payload: bot },
  })
  const refreshed = applyDirectory(changed, {
    type: 'shell_snapshot',
    snapshot: { ...snapshot, snapshotSequence: 3, bots: [bot] },
  })
  for (const state of [initial, changed, refreshed]) {
    const host = computer(state)
    const count = workspaceCounts(host)
    const expected = state === initial ? ['chat', 'home'] : ['chat']
    for (const tab of ['recent', 'project', 'set'] as const) {
      const at = tab === 'recent' ? place(host) : place(host, tab, tab)
      assert.deepEqual(ids(computerList(host, tab)), expected)
      assert.equal(count(at), expected.length)
    }
  }
})

test('desktop chat titles avoid duplicate excerpts without hiding different answers', () => {
  assert.equal(sessionPreview(' 任务 ', '任务'), undefined)
  assert.equal(sessionPreview('已完成本轮测试，项目中的修改…','已完成本轮测试，项目中的修改可查看。'), undefined)
  assert.equal(sessionPreview('重试…','重试成功'), '重试成功')
  assert.equal(sessionPreview('Report for December', 'Updated'), 'Updated')
})

function computer(patch: Partial<Host> = {}): Host {
  return {
    key: 'desktop',
    hostKeyId: 'fingerprint',
    environmentId: 'one',
    machine: 'Studio',
    label: 'Mac',
    status: 'online',
    writable: true,
    full: true,
    directoryReady: true,
    projects: [
      { id: 'a', name: 'Kivio' },
      { id: 'b', name: 'Kivio' },
    ],
    sets: [{ id: 's', name: 'Kivio' }],
    threads: [
      thread('a1', 1),
      thread('b1', 12, { projectId: 'b', setId: 's' }),
      thread('a2', 55, { archived: true }),
    ],
    pending: [],
    ...patch,
  } as Host
}
function thread(id: string, n: number, values: Partial<Thread> = {}): Thread {
  return { id, projectId: 'a', title: 'Test', createdAt: 1, updatedAt: n, ...values }
}

test('resizing a remote conversation restores only a verified peer and never replays an action', () => {
  const h = computer()
  const origin = { hostId: h.key, phoneEnvironment: h.environmentId, phonePeer: h.hostKeyId }
  const chat = { name: 'chat' as const, hostId: h.key, conversationId: 'a1' }
  assert.deepEqual(mobileWindowPage(h, chat), { ...origin, conversationId: 'a1' })
  assert.deepEqual(mobileWindowPage(h, { name: 'new', hostId: h.key, setId: 's' }), {
    ...origin,
    phoneSetId: 's',
  })
  assert.deepEqual(mobileWindowPage(h, { name: 'tools', hostId: h.key, id: 'a1', initial: 'terminal' }), {
    ...origin,
    conversationId: 'a1',
  })
  assert.equal(mobileWindowPage(h, { ...chat, phonePeer: 'other' }), undefined)
  assert.equal(mobileWindowPage(h, { ...chat, phoneEnvironment: 'other' }), undefined)
  assert.equal(mobileWindowPage(h, { ...chat, fromEvent: true }), undefined)
  assert.equal(mobileWindowPage(h, { ...chat, interactionId: 'approve' }), undefined)
  assert.equal(mobileWindowPage(h, { ...chat, conversationId: 'a2' }), undefined)
  const direct = { name: 'new' as const, hostId: h.key }
  assert.deepEqual(mobileWindowPage(h, direct), { ...origin, phoneNew: true })
  for (const invalid of [{ projectId: '' }, { setId: '' }, { projectId: 'a', setId: 's' }, { projectId: 'removed' }])
    assert.equal(mobileWindowPage(h, { ...direct, ...invalid }), undefined)
  assert.equal(mobileWindowPage(h, { name: 'new', hostId: h.key, draftTicket: 42 }), undefined)
  const carried = mobileWindowPage(h, chat)!
  for (const next of [
    computer({ status: 'offline' }),
    computer({ hostKeyId: 'new' }),
    computer({ environmentId: 'other' }),
  ]) {
    assert.equal(resolveTarget(next, carried), undefined)
  }
})

test('only the four phone destinations can resume, never a modal, terminal, approval or draft', () => {
  for (const key of Object.values(homeFor)) assert.equal(homeFor[rootTab(launchPhone(true, key))], key)
  for (const invalid of [
    'terminal',
    'tasks',
    'connections',
    'permission',
    undefined,
    { prompt: 'hello' },
    '__proto__',
  ])
    assert.equal(launchPhone(true, invalid), 'chat')
  assert.equal(launchPhone(false, 'computers'), 'chat')
})

test('first visit opens the computer overview, an explicit project is restored across recency changes', () => {
  const h = computer()
  const first = defaultPlace([h])
  assert.deepEqual(first, place(h))
  const hot = computer({ threads: [thread('a3', 500), ...h.threads] })
  assert.deepEqual(
    workspaces([hot], first)?.chats.map((t) => t.id),
    ['a3', 'b1', 'a1'],
  )
  assert.deepEqual(
    workspaces([hot], place(h, 'project', 'b'))?.chats.map((t) => t.id),
    ['b1'],
  )
  assert.deepEqual(
    workspaces([hot], place(h, 'project', 'a'))?.chats.map((t) => t.id),
    ['a3', 'a1'],
  )
  assert.deepEqual(
    workspaces([hot], place(h, 'set', 's'))?.chats.map((t) => t.id),
    ['b1'],
  )
  assert.deepEqual(
    workspaces([h], place(h))?.chats.map((t) => t.id),
    ['b1', 'a1'],
  )
  assert.equal(workspaces([]), undefined)
  assert.deepEqual(
    defaultPlace([computer({ projects: [], threads: [thread('s1', 3, { setId: 's' })] })]),
    place(h),
  )
})
test('computer switcher contains devices only, independent of folder count, locked data or repeated names', () => {
  const first = computer()
  const second = computer({ key: 'work', hostKeyId: 'work-key', status: 'offline' })
  const hosts = [first, second]
  const menu = deviceChoices(hosts, h => h.status)
  assert.deepEqual(menu.map(x => x.at), [place(first), place(second)])
  assert.deepEqual(menu.map(x => x.detail), ['Studio · online', 'Studio · offline'])
  assert.ok(!JSON.stringify(menu).includes('Kivio'))
  for (const kind of ['project', 'set'] as const) {
    const saved = place(first, kind, kind === 'set' ? 's' : 'a')
    assert.deepEqual(switchedDevice(hosts, saved, menu[0].at), saved)
    assert.deepEqual(switchedDevice(hosts, saved, menu[1].at), place(second))
    assert.equal(switchedDevice(hosts, saved, place(second, kind, saved.id)), undefined)
    assert.equal(switchedDevice([first], saved, menu[1].at), undefined)
    assert.equal(switchedDevice([first, { ...second, hostKeyId: 'new' }], saved, menu[1].at), undefined)
  }
})
test('restore never jumps to a similarly named device, deleted project or changed identity', () => {
  const h = computer(),
    saved = place(h, 'project', 'a')
  for (const other of [
    computer({ environmentId: 'two' }),
    computer({ hostKeyId: 'different' }),
    computer({ projects: [] }),
  ]) {
    const w = workspaces([other], saved)
    assert.equal(w?.ready, false)
    assert.equal(w?.missing, true)
    assert.deepEqual(w?.chats, [])
    assert.equal(newDesktopChat(other, saved), undefined)
  }
  const offline = computer({ status: 'offline' }),
    other = computer({ key: 'other', hostKeyId: 'other' })
  assert.equal(workspaces([other, offline], saved)?.host, offline)
  assert.equal(workspaces([other, offline], saved)?.ready, false)
  assert.equal(defaultPlace([offline, other])?.host, 'other')
  for (const status of ['revoked', 'login', 'mismatch', 'upgrade', 'approval'] as const) {
    const stale = computer({ status })
    assert.equal(workspaces([stale], saved)?.group, undefined)
    assert.deepEqual(workspaces([stale], saved)?.chats, [])
    assert.equal(workspaceChoices([stale], 'All').length, 1)
  }
})
test('explicitly removing the saved connection forgets it unless its authenticated peer still has a route', () => {
  const pc = computer(),
    saved = place(pc, 'set', 's')
  const clone = computer({ key: 'other', hostKeyId: 'clone' })
  const relay = computer({ key: 'relay', kind: 'link' })
  assert.equal(afterRemovingRoute(saved, clone, [pc]), saved)
  assert.equal(afterRemovingRoute(saved, pc, []), undefined)
  assert.equal(afterRemovingRoute(saved, pc, [clone]), undefined)
  assert.deepEqual(afterRemovingRoute(saved, pc, [relay, clone]), place(relay, 'set', 's'))
  assert.equal(afterRemovingRoute(undefined, pc, [clone]), undefined)
})
test('a trusted direct/relay route change requires one unambiguous authenticated peer', () => {
  const saved = place(computer()),
    alias = computer({ key: 'alias' })
  assert.equal(hostFor([alias], saved), alias)
  assert.equal(hostFor([alias], { ...saved, peer: undefined }), undefined)
  assert.equal(hostFor([alias, computer({ key: 'third' })], saved), undefined)
  assert.ok(samePlace(saved, readPlace({ ...saved, command: 'ignored' })))
  assert.deepEqual(readPlace({ ...saved, command: 'ignored' }), saved)
  for (const bad of [
    null,
    {},
    { ...saved, peer: 42 },
    { ...saved, environment: '' },
    { ...saved, id: 'x' },
    { ...saved, kind: 'project' },
    { ...saved, kind: 'shell' },
    { ...saved, host: 'ab\0cd' },
  ])
    assert.equal(readPlace(bad), undefined)
})
test('compose and switch use device, project or set ids. Recheck on the final route', () => {
  const h = computer(),
    choices = workspaceChoices([h], 'All')
  assert.equal(choices.length, 4)
  assert.deepEqual(
    choices.map((c) => c.at.id),
    ['', 's', 'a', 'b'],
  )
  for (const { at } of choices) {
    const target = newDesktopChat(h, at)!
    assert.deepEqual(resolveTarget(h, target), {
      name: 'new',
      hostId: h.key,
      ...(at.kind === 'all' ? {} : at.kind === 'project' ? { projectId: at.id } : { setId: at.id }),
    })
    for (const stale of [
      computer({ hostKeyId: 'different' }),
      computer({ environmentId: 'changed' }),
      computer({ directoryReady: false }),
      computer({ writable: false }),
      computer({ status: 'offline' }),
    ]) {
      assert.equal(newDesktopChat(stale, at), undefined)
      assert.equal(resolveTarget(stale, target), undefined)
    }
  }
  const target = {
    hostId: h.key,
    conversationId: 'a1',
    phoneEnvironment: h.environmentId,
    phonePeer: h.hostKeyId,
    interactionId: 'approval',
  }
  assert.equal(resolveTarget(h, target)?.name, 'chat')
  assert.equal(resolveTarget(computer({ hostKeyId: 'wrong' }), target), undefined)
  assert.equal(resolveTarget(computer({ threads: [] }), target), undefined)
})
test('session triage is per workspace. Open approvals precede running, pinned and recent chats', () => {
  const chats = [
    thread('recent', 90),
    thread('pinned', 88, { pinned: true }),
    thread('active', 22, { status: 'running' }),
    thread('ask', 1, { status: 'running' }),
  ]
  const pending = [
    { conversationId: 'ask', interactionId: 'later', createdAt: 8 },
    { conversationId: 'ask', interactionId: 'first', createdAt: 3 },
    { conversationId: 'elsewhere', createdAt: 2 },
  ] as Pending[]
  const rows = agentSessions(computer({ pending }), chats)
  assert.deepEqual(
    rows.map((r) => r.thread.id),
    ['ask', 'active', 'pinned', 'recent'],
  )
  assert.equal(rows[0].request?.interactionId, 'first')
  assert.equal(
    agentSessions(computer({ pending, inboxReady: false }), chats).some((x) => x.request),
    false,
  )
  assert.equal(chats[0].id, 'recent')
})

function computerList(host: Host, tab: 'recent' | 'project' | 'set' = 'recent', at = place(host), query = '', folded: string[] = [], selected?: string) {
  return computerRows(host, at, agentSessions(host, host.threads), query, new Set(folded), selected, tab)
}
const ids = (entries: ReturnType<typeof computerList>) => entries.flatMap((r) => r.type === 'chat' ? [r.thread.id] : [])

test('recent includes each regular chat once, projects and sets independently include both memberships', () => {
  const host = computer({
    projects: [{ id: 'a', name: 'Same' }, { id: 'empty', name: 'Empty' }],
    sets: [{ id: 'a', name: 'Same' }],
    threads: [
      thread('dual', 1, { setId: 'a' }),
      thread('pinned', 0, { pinned: true }),
      thread('other', 3, { projectId: 'unknown', setId: 'a' }),
      thread('none', 9, { projectId: undefined }),
      thread('deleted', 6, { projectId: 'orphan' }),
      thread('hidden', 10, { archived: true }),
      thread('bot', 11, { botId: 'team' }),
      thread('home', 12),
    ],
    bots: [{ id: 'team', homeConversationId: 'home' }] as Host['bots'],
  })
  const list = computerList(host)
  assert.equal(new Set(list.map((r) => r.key)).size, list.length)
  assert.deepEqual(ids(list), ['pinned', 'none', 'deleted', 'other', 'dual'])
  assert.ok(list.every(r => r.type === 'chat' && !r.nested))
  const inProject = computerList(host, 'project')
  assert.deepEqual(inProject.map(r => r.type === 'folder' ? [r.at.kind, r.group.id, r.count] :
    r.type === 'chat' ? r.thread.id : r.type), [
    ['project', 'a', 2], 'pinned', 'dual', ['project', 'empty', 0],
  ])
  const set = computerList(host, 'set')
  assert.deepEqual(ids(set), ['other', 'dual'])
  assert.notEqual(inProject[0].key, set[0].key)
  const inSet = computerList(host, 'recent', place(host, 'set', 'a'))
  assert.deepEqual(ids(inSet), ['other', 'dual'])
  assert.ok(inSet.every((r) => r.type === 'chat' && !r.nested))
  assert.deepEqual(computerList(host, 'project', place(host, 'project', 'empty')), [])
  assert.deepEqual(computerList(host, 'project', place(host, 'project', 'orphan')), [])
})

test('a set with only dual membership has its own preview and count', () => {
  const host = computer()
  const list = computerList(host, 'set')
  const set = list.find(r => r.type === 'folder' && r.at.kind === 'set')
  assert.ok(set?.type === 'folder')
  assert.equal(set.count, 1)
  assert.equal(set.expandable, true)
  assert.deepEqual(ids(list), ['b1'])
  assert.deepEqual(ids(computerList(host, 'set', set.at)), ['b1'])
})

test('folding and search are scoped to one route, match across fields and preserve explicit folder state', () => {
  const host = computer({
    projects: [{ id: 'a', name: '项目 One' }],
    sets: [{ id: 'a', name: 'Release' }],
    threads: [
      thread('A', 1, { title: 'Review', preview: 'Apple' }),
      thread('B', 2, { title: 'Other', projectId: undefined, setId: 'a' }),
      thread('C', 3, { title: 'Plan', projectId: undefined }),
    ],
  })
  const list = computerList(host, 'project')
  const hidden = [list[0].key]
  assert.deepEqual(ids(computerList(host, 'project', place(host), '', hidden)), [])
  assert.deepEqual(ids(computerList(host, 'project', place(host), '项目 ｏｎｅ apPLE', hidden)), ['A'])
  assert.deepEqual(ids(computerList(host, 'recent', place(host), 'release', hidden)), ['B'])
  assert.deepEqual(ids(computerList(host, 'project', place(host), '', hidden)), [])
  assert.deepEqual(ids(computerList(host, 'set', place(host), '', hidden)), ['B'])
  assert.deepEqual(computerList(host, 'project', place(host), 'not found'), [])
  const peer = { ...host, key: 'other', hostKeyId: 'other' }
  assert.deepEqual(ids(computerList(peer, 'project', place(peer), '', hidden)), ['A'])
  assert.deepEqual(computerList(peer, 'recent', place(host)), [])
  for (const status of ['offline', 'connecting', 'login', 'mismatch', 'approval', 'upgrade', 'revoked'] as const) {
    assert.deepEqual(computerList({ ...host, status }), [])
  }
  assert.deepEqual(computerList({ ...host, directoryReady: false }), [])
})

test('five row folder preview keeps pending work and pins, search and selected rows open older results', () => {
  const host = computer({
    projects: [{ id: 'a', name: 'Docs' }], sets: [],
    threads: [
      thread('recent', 44), thread('old', 5), thread('pinned', 4, { pinned: true }),
      thread('pending', 3), thread('other', 1), thread('a', 18), thread('b', 10),
    ],
    pending: [
      { conversationId: 'pending', title: 'Check results', createdAt: 1 },
      { conversationId: 'old', title: 'Foreign', ownerKey: 'another', createdAt: 1 },
    ] as Pending[],
  })
  const list = computerList(host, 'project')
  const more = list.find((r) => r.type === 'more')!
  assert.equal(more.count, 2)
  assert.deepEqual(ids(list), ['pending', 'pinned', 'recent', 'a', 'b'])
  assert.deepEqual(ids(computerList(host, 'project', place(host), '', [more.key])), ['pending', 'pinned', 'recent', 'a', 'b', 'old', 'other'])
  assert.equal(ids(computerList(host, 'project', place(host), '', [], 'other')).length, 7)
  assert.equal(ids(computerList(host, 'project', place(host), 'docs')).length, 7)
  assert.deepEqual(ids(computerList(host, 'project', place(host), 'Check results')), ['pending'])
  assert.deepEqual(computerList(host, 'project', place(host), 'Foreign'), [])
})

test('collapse all toggles only groups on the visible device and category', () => {
  const host = computer()
  const before = new Set(['preserve'])
  const fold = folderToggles(computerList(host, 'project'))
  assert.ok(fold.available && fold.collapse)
  const after = fold.apply(before)
  assert.equal(after.size, 3)
  assert.equal(before.size, 1)
  const hidden = computerList(host, 'project', place(host), '', [...after])
  assert.deepEqual(ids(hidden), [])
  assert.deepEqual(ids(computerList(host, 'set', place(host), '', [...after])), ['b1'])
  assert.deepEqual(folderToggles(hidden).apply(after), before)
  assert.equal(folderToggles(computerList(host)).available, false)
})

test('stored categories cannot bind a project or authorize creation on a replacement host', () => {
  const h = computer()
  for (const invalid of [undefined, null, 'other', { kind: 'set' }, 1]) assert.equal(readDirectory(invalid), 'recent')
  for (const value of ['recent', 'project', 'set']) assert.equal(readDirectory(value), value)
  assert.ok(writableDirectory(h, place(h)))
  assert.ok(writableDirectory({ ...h, full: false }, place(h)))
  assert.equal(writableDirectory({ ...h, hostKeyId: '' }, place({ ...h, hostKeyId: '' })), false)
  for (const patch of [{ hostKeyId: 'changed' }, { key: 'changed' }, { environmentId: 'other' },
    { writable: false }, { directoryReady: undefined }, { directoryReady: false }, { status: 'offline' as const }])
    assert.equal(writableDirectory({ ...h, ...patch }, place(h)), false)
  assert.equal(writableDirectory(h, place(h, 'set', 's')), false)
})

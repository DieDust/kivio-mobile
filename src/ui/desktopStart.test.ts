import assert from 'node:assert/strict'
import test from 'node:test'
import type { Host } from '../core/types'
import { agentTap, catalogThumb, orderedAgents } from './agentChoice'
import { firstTargets, projectRecents, starterTarget } from './desktopStart'

const single = { id: 'one', name: 'One', models: [{ id: 'only', name: 'One' }] }
const multiple = { id: 'builtin', name: 'Kivio', models: [...single.models, { id: 'other', name: 'Other' }] }
const cli = { id: 'cli', name: 'CLI', models: [] }
const unavailable = { ...single, id: 'hidden', unavailable: 'Offline' }

test('only unambiguous agent choices are applied directly', () => {
  assert.equal(agentTap(cli, 'builtin', false, false), 'default')
  assert.equal(agentTap(single, 'builtin', false, false), 'single')
  assert.equal(agentTap(multiple, 'cli', false, false), 'models')
  assert.equal(agentTap(multiple, 'builtin', false, false), 'current')
  assert.equal(agentTap(unavailable, 'cli', false, false), 'disabled')
  assert.equal(agentTap(single, 'builtin', true, false), 'disabled')
  assert.equal(agentTap(cli, 'builtin', false, true), 'disabled')
})

test('the selected agent stays visible and unavailable tools follow the enabled ones', () => {
  const agents = [single, unavailable, cli, multiple]
  assert.deepEqual(orderedAgents(agents, cli.id), [cli, single, multiple, unavailable])
  assert.equal(agents[0], single)
})

test('catalog thumb stays inset and travels to the last row only for overflowing menus', () => {
  assert.equal(catalogThumb(120, 120.4), undefined)
  assert.equal(catalogThumb(32, 333), undefined)
  assert.equal(catalogThumb(480, 0), undefined)
  for (const view of [48, 75, 184, 375]) {
    for (const height of [view + 10, view * 3, 99991]) {
      const thumb = catalogThumb(view, height)!
      assert.equal(thumb.range, height - view)
      assert.ok(thumb.height >= 22 && thumb.travel > 0)
      assert.ok(Math.abs(2 * thumb.top + thumb.height + thumb.travel - view) < 1e-5)
    }
  }
})

const sample = { id: 'a', name: 'Alpha' }
const group = { id: 'b', name: 'Beta' }
const row = { id: 'chat', title: 'Work', updatedAt: 20, createdAt: 1, projectId: 'b' }
const host = {
  projects: [sample, group],
  sets: [group],
  threads: [
    row,
    { ...row, id: 'other', setId: 'b', updatedAt: 16 },
    { ...row, id: 'new', updatedAt: 21 },
    { ...row, id: 'older', updatedAt: 12 },
    { ...row, id: 'archived', projectId: 'a', archived: true, updatedAt: 801 },
    { ...row, id: 'bot', projectId: 'a', botId: 'bot', updatedAt: 802 },
  ],
}
test('start page keeps sets, projects, bots and archived chats separate', () => {
  assert.deepEqual(
    projectRecents(host, 'b').map((x) => x.id),
    ['new', 'chat'],
  )
  assert.deepEqual(
    projectRecents(host, 'b', true).map((x) => x.id),
    ['other'],
  )
  assert.deepEqual(projectRecents(host, 'a'), [])
  assert.deepEqual(projectRecents(host), [])
  assert.equal(host.threads[0].id, 'chat')
})

test('initial choices put active work first, preserve equal names and leave the original catalog untouched', () => {
  assert.deepEqual(firstTargets(host), [
    { group, set: false },
    { group, set: true },
    { group: sample, set: false },
  ])
  assert.equal(host.projects[0].id, 'a')
  assert.equal(firstTargets({ ...host, projects: Array(20).fill(group) }).length, 5)
})

test('bot home and moved chats cannot promote a project or appear as recent work', () => {
  const dirty = {
    ...host,
    bots: [{ id: 'bot', homeConversationId: 'home' }] as Host['bots'],
    chats: {
      moved: { ...row, id: 'moved', messages: [], hasMore: false, subagents: [], revision: 1 },
    },
    threads: [
      ...host.threads,
      { ...row, id: 'home', projectId: 'a', updatedAt: 999 },
      { ...row, id: 'moved', projectId: 'a', updatedAt: 998 },
    ],
  }
  assert.deepEqual(firstTargets(dirty), firstTargets(host))
  assert.deepEqual(projectRecents(dirty, 'a'), [])
  assert.deepEqual(projectRecents(dirty, 'b'), projectRecents(host, 'b'))
})

test('a delayed starter tap is valid for only its original online device, editor and assistant', () => {
  const pc = { key: 'pc', environmentId: 'home', hostKeyId: 'paired', status: 'online' as const, writable: true }
  const original = starterTarget(pc, 'chat', 'codex', 'bot', 'p')
  assert.ok(original)
  for (const patch of [{ key: 'pc2' }, { environmentId: 'work' }, { hostKeyId: 'new' }]) {
    assert.notEqual(starterTarget({ ...pc, ...patch }, 'chat', 'codex', 'bot', 'p'), original)
  }
  assert.notEqual(starterTarget(pc, 'another', 'codex', 'bot', 'p'), original)
  assert.notEqual(starterTarget(pc, 'chat', 'chat', 'bot', 'p'), original)
  assert.notEqual(starterTarget(pc, 'chat', 'codex', 'other', 'p'), original)
  assert.notEqual(starterTarget(pc, 'chat', 'codex', 'bot', undefined, 'p'), original)
  for (const patch of [{ writable: false }, { status: 'offline' as const }, { directoryReady: false }]) {
    assert.equal(starterTarget({ ...pc, ...patch }, 'chat', 'codex', 'bot', 'p'), '')
  }
})

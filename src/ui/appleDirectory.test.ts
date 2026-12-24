import assert from 'node:assert/strict'
import test from 'node:test'
import { appleDirectory } from './appleDirectory'
import { initialApplePrefs, type ApplePrefs, type AppleThread } from './applePreferences'

const chat = (id: string, folder?: string): AppleThread =>
  ({ id, folder, title: 'Task ' + id, bot: '', turns: [] })

const prefs: ApplePrefs = {
  ...initialApplePrefs(),
  folders: [
    { source: 'pc-1', name: 'Studio', kind: 'project' },
    { source: 'pc-2', name: 'Studio', kind: 'set' },
    { source: 'pc-3', name: 'Empty', kind: 'project' },
  ],
  threads: [
    chat('standalone'), chat('alpha', 'pc-1'), chat('beta', 'pc-2'), chat('orphan', 'missing'),
  ],
}
const ids = ({ rows }: ReturnType<typeof appleDirectory>) => rows.flatMap((item) =>
  item.type === 'chat' ? [item.thread.id] : [])

test('Apple recent preserves shelf order including imported, unfiled and missing-parent chats', () => {
  const all = appleDirectory(prefs, 'recent', '', new Set())
  assert.deepEqual(ids(all), ['standalone', 'alpha', 'beta', 'orphan'])
  assert.equal(all.rows.length, prefs.threads.length)
  assert.deepEqual(all.folders, [])
  assert.deepEqual(ids(appleDirectory(prefs, 'recent', 'studio', new Set())), ['alpha', 'beta'])
})

test('Apple matching names never merge project and set sources or hide an empty folder', () => {
  const projects = appleDirectory(prefs, 'project', '', new Set())
  assert.deepEqual(ids(projects), ['alpha'])
  assert.deepEqual(projects.rows.map((r) => r.type), ['folder', 'chat', 'folder'])
  assert.equal(projects.folders.length, 1)
  const folded = new Set(projects.folders)
  assert.equal(appleDirectory(prefs, 'project', '', folded).allClosed, true)
  assert.deepEqual(ids(appleDirectory(prefs, 'project', '', folded)), [])
  assert.deepEqual(ids(appleDirectory(prefs, 'set', '', folded)), ['beta'])
  assert.deepEqual(ids(appleDirectory(prefs, 'set', 'ＳＴＵＤＩＯ betA', folded)), ['beta'])
  assert.equal(appleDirectory(prefs, 'project', 'beta', new Set()).rows.length, 0)
})

test('Apple nested rows reveal the current thread or complete search results beyond five', () => {
  const many = { ...prefs, threads: Array.from({ length: 7 }, (_, n) => chat(String(n), 'pc-1')) }
  const result = appleDirectory(many, 'project', '', new Set())
  const more = result.rows.find((it) => it.type === 'more')
  assert.ok(more?.type === 'more')
  assert.equal(more.count, 2)
  assert.deepEqual(ids(result), ['0', '1', '2', '3', '4'])
  assert.equal(ids(appleDirectory(many, 'project', '', new Set([more.key]))).length, 7)
  assert.equal(ids(appleDirectory(many, 'project', '', new Set(), '6')).length, 7)
  assert.equal(ids(appleDirectory(many, 'project', 'studio', new Set())).length, 7)
  assert.equal(many.threads.length, 7)
})

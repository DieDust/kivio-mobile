import assert from 'node:assert/strict'
import test from 'node:test'
import { editorFrame, editorLayout, folderPreview, menuPlacement, organize, remoteFolders, type Thread } from './phoneLibrary'
import { navDrag } from './phoneSelection'
import type { Host } from '../core/types'
import { resolveTarget } from './routes'

test('the project dialog centers on the available display and avoids a book hinge', () => {
  for (const width of [280, 320, 360, 395, 448, 736, 1200]) {
    for (const height of [0, 90, 135, 400, 800]) {
      for (const pane of [undefined, 294]) {
        const {left, width: card, height: room} = editorFrame(width, height, pane)
        const usable = Math.min(width, pane ?? width)
        assert.equal(left * 2 + card, usable)
        assert.ok(left >= 12 && card <= (height < 220 ? 572 : 414))
        assert.equal(room, height)
        if (height === 90) assert.ok(editorLayout(card + 24, room, 2).inline)
      }
    }
  }
})

test('a 140dp landscape drawer fits both project fields alongside fixed actions', () => {
  for (const width of [270, 320, 368, 490]) {
    const { side, column, inset, gap, showTitle } = editorLayout(width, 140, 2)
    assert.equal(side, true)
    assert.equal(showTitle, false)
    assert.ok(width - 24 - 2 * inset - gap - column > 128)
    assert.ok(2 * inset + gap + 48 * 2 <= Math.floor(140 * 0.96) - 1)
  }
})

test('very short keyboard layouts fit every edit and action target on one line', () => {
  for (const width of [238, 270, 320, 368]) for (const height of [48, 66, 81, 100, 123]) {
    for (const count of [1, 2]) {
      const form = editorLayout(width, height, count)
      assert.ok(form.inline && form.side && !form.showTitle)
      assert.ok(44 + form.inset * 2 <= Math.floor(height * 0.96) - 1)
      assert.ok(form.column >= 2 * 44 + form.gap)
      assert.ok(width - 24 - 2 * form.inset - form.column - count * form.gap >= count * 44)
    }
    assert.ok(!editorLayout(width, height, 0).inline)
  }
})

test('project forms react to actual drawer room without changing short prompts or hiding warnings', () => {
  assert.equal(editorLayout(368, 510, 2).compact, false)
  assert.equal(editorLayout(368, 250, 2).side, false)
  assert.equal(editorLayout(238, 134, 2).side, false)
  assert.equal(editorLayout(368, 140, 1).side, false)
  assert.equal(editorLayout(368, 140, 0).showTitle, true)
  assert.equal(editorLayout(0, 0, 2).showTitle, true)
})

const chat = (id: string, folder = '', archived = false, pinned = false): Thread => ({
  id,
  title: 'Chat ' + id,
  updated: Number(id),
  bot: '',
  folder,
  archived,
  pinned,
  model: 'qa',
})
const source = {
  history: [
    chat('1', 'a', false, true),
    chat('2', 'a'),
    chat('3', 'b'),
    chat('4', 'a', true),
    chat('5'),
    chat('6', 'missing'),
  ],
  bots: {},
  groups: [
    { id: 'a', name: 'Pixel', kind: 'project' as const, collapsed: true, pinned: true, instructions: '' },
    { id: 'b', name: 'Blog', kind: 'set' as const, collapsed: false, pinned: false, instructions: '' },
  ],
}
test('recent includes all unarchived chats once, with pinned first and missing folders retained', () => {
  const recent = organize(source, '', 'recent')
  assert.deepEqual(recent.flat.map((t) => t.id), ['1', '6', '5', '3', '2'])
  assert.deepEqual(recent.folders, [])
  assert.equal(recent.children.size, 0)
  assert.equal(recent.archived, 1)
  assert.deepEqual(organize(source, '', 'archived').flat.map((t) => t.id), ['4'])
  assert.deepEqual(organize(source, 'pixel', 'recent').flat.map((t) => t.id), ['1', '2'])
  assert.deepEqual(organize(source, 'blog', 'archived').flat, [])
})

test('projects and sets each show only their own groups, including empty folders', () => {
  const withEmpty = {
    ...source,
    groups: [...source.groups, { ...source.groups[0], id: 'new', name: 'Empty' }],
  }
  const projects = organize(withEmpty, '', 'project')
  assert.deepEqual(projects.folders.map((g) => g.id), ['a', 'new'])
  assert.deepEqual(projects.children.get('a')?.map((t) => t.id), ['1', '2'])
  assert.ok(!projects.children.has('b'))
  assert.deepEqual(projects.flat, [])
  const sets = organize(withEmpty, '', 'set')
  assert.deepEqual(sets.folders.map((g) => g.id), ['b'])
  assert.deepEqual(sets.children.get('b')?.map((t) => t.id), ['3'])
  assert.ok(!sets.children.has('a'))
  assert.deepEqual(sets.flat, [])
})

test('search combines folder and title terms, with empty matches and no persistent collapse changes', () => {
  const project = organize(source, '  ＰｉＸｅＬ ２ ', 'project')
  assert.deepEqual(project.children.get('a')?.map((t) => t.id), ['2'])
  assert.deepEqual(organize(source, 'CHAT 3', 'set').folders.map((g) => g.name), ['Blog'])
  assert.deepEqual(organize(source, 'chat 3', 'project').folders, [])
  assert.deepEqual(organize(source, 'pixel', 'set').folders, [])
  assert.deepEqual(organize(source, '   ', 'project').folders.map((g) => g.collapsed), [true])
  assert.equal(organize(source, '  ', 'set').term, false)
})

test('long folders preview five chats and keep active, searched and selected rows reachable', () => {
  const chats = Array.from({ length: 7 }, (_, n) => chat(String(n)))
  const brief = folderPreview(chats, false, false)
  assert.equal(brief.more, 2)
  assert.deepEqual(brief.rows, chats.slice(0, 5))
  assert.deepEqual(folderPreview(chats, false, true), { rows: chats, more: 2 })
  assert.deepEqual(folderPreview(chats, true, false), { rows: chats, more: 0 })
  assert.deepEqual(folderPreview(chats, false, false, '5'), { rows: chats, more: 0 })
  assert.deepEqual(folderPreview(chats, false, false, '4'), brief)
  assert.equal(folderPreview(chats.slice(0, 5), false, false).more, 0)
})

test('popup stays within the drawer, opens below the first row and flips above the last', () => {
  const a = menuPlacement(320, 700, { top: 70, bottom: 112, right: 309 }, 260)
  assert.equal(a.top, 117)
  assert.equal(a.left + a.width, 309)
  assert.equal(a.flip, false)
  const b = menuPlacement(260, 460, { top: 350, bottom: 395, right: 259 }, 270)
  assert.equal(b.top + 270, 345)
  assert.equal(b.flip, true)
  const c = menuPlacement(192, 190, { top: 30, bottom: 72, right: 300 }, 420)
  assert.equal(c.top, 8)
  assert.equal(c.top + c.maxHeight, 182)
  assert.equal(c.left + c.width, 184)
})
test('horizontal and vertical navigation glide across cells with elastic bounds and outside cancellation', () => {
  for (const step of [48, 65, 84]) {
    const x = [0.5, 1, 1.25, 1.5, 2.75, 3.5].map((f) => navDrag(f * step, 20, 48, step, 4))
    assert.deepEqual(
      x.map((q) => q.index),
      [0, 1, 1, 1, 2, 3],
    )
    assert.ok(x.every((q, i) => !i || q.offset > x[i - 1].offset))
    assert.equal(navDrag(step, -50, 48, step, 4).index, -1)
    assert.equal(navDrag(6 * step, 15, 48, step, 4).index, -1)
    assert.ok(navDrag(6 * step, 15, 48, step, 4).offset <= 3 * step + 3)
  }
})
test('projects and sets with colliding IDs never share conversation routes or cross devices', () => {
  const host = {
    key: 'a',
    environmentId: 'mac',
    writable: true,
    status: 'online',
    projects: [{ id: 'same', name: 'Code' }],
    sets: [{ id: 'same', name: 'Reading' }],
    threads: [
      { id: 'p', title: 'One', projectId: 'same' },
      { id: 's', title: 'Two', setId: 'same' },
      { id: 'z', setId: 'same', archived: true },
    ],
  } as unknown as Host
  const groups = remoteFolders(host, '')
  assert.notEqual(groups[0].token, groups[1].token)
  assert.deepEqual(
    groups.map((g) => g.threads.map((t) => t.id)),
    [['p'], ['s']],
  )
  assert.equal(remoteFolders(host, 'Two')[0].kind, 'set')
  assert.deepEqual(resolveTarget(host, groups[1].target!), { name: 'new', hostId: 'a', setId: 'same' })
  assert.equal(resolveTarget({ ...host, key: 'b' }, groups[1].target!), undefined)
  assert.equal(resolveTarget({ ...host, sets: [] }, groups[1].target!), undefined)
  assert.equal(resolveTarget({ ...host, writable: false }, groups[1].target!), undefined)
  assert.equal(resolveTarget(host, { hostId: 'a', phoneSetId: 'same', phoneProjectId: 'same' }), undefined)
  assert.ok(remoteFolders({ ...host, writable: false }, '').every((group) => !group.target))
  assert.deepEqual(remoteFolders({ ...host, status: 'offline' }, ''), [])
  assert.deepEqual(remoteFolders({ ...host, directoryReady: false }, ''), [])
  assert.deepEqual(remoteFolders(host, 'code ＯＮＥ', 'project').map((g) => g.group.id), ['same'])
  assert.deepEqual(remoteFolders(host, 'reading two', 'project'), [])
  assert.notEqual(remoteFolders({ ...host, hostKeyId: 'replacement' }, '')[0].token, groups[0].token)
  const dual = { ...host, threads: [{ ...host.threads[0], setId: 'same' }] }
  const inProject = remoteFolders(dual, '', 'project')
  const inSet = remoteFolders(dual, '', 'set')
  assert.equal(inProject.length, 1)
  assert.equal(inSet.length, 1)
  assert.equal(inProject[0].threads[0].id, 'p')
  assert.equal(inSet[0].threads[0].id, 'p')
  assert.notEqual(inProject[0].token, inSet[0].token)
})

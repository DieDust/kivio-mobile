import test from 'node:test'
import assert from 'node:assert/strict'
import {
  appendBotMemory,
  bindRole,
  canWriteBot,
  desktopBots,
  editedBot,
  linkedBot,
  needsFollow,
  nameForPhone,
} from './libraryBots'
import type { PhoneBot } from '../../modules/kivio-agent'
import type { Snapshot, Collection } from './librarySync'

const role: Snapshot = {
  kind: 'bot',
  key: 'bot-a',
  name: '日报',
  group: 'Bot',
  botId: 'a',
  revision: 'v',
  size: 18,
  date: 1000,
  blob: 's1',
  pages: 1,
}
const memory: Snapshot = { ...role, kind: 'memory', key: 'memory-a', blob: 'm1' }
const book: Collection = {
  device: 'pc',
  label: '电脑',
  records: [{ current: role }, { current: memory }],
  config: { auto: true, kinds: ['bot', 'memory'], append: true, policy: 'ask' },
  blocked: [],
  trash: [],
}
const initial = bindRole('pc', role, '角色', undefined, true)
const person: PhoneBot = {
  ...initial,
  id: 'phone',
  role: '角色',
  name: '日报',
  memory: '偏好',
  items: '下周',
  paused: true,
}
const all = { phone: person }
test('devices with the same Bot ID have separate roles and memory, and archived copies do not replace live Bots', () => {
  const rows = desktopBots(
    [
      book,
      { ...book, device: 'other' },
      { ...book, device: 'old', records: [{ current: role, archived: true }] },
    ],
    all,
  )
  assert.equal(rows.length, 2)
  assert.equal(rows[0].memory, memory)
  assert.equal(rows[0].local, person)
  assert.equal(rows[1].local, undefined)
  assert.equal(linkedBot(all, 'other', 'a'), undefined)
  assert.ok(canWriteBot({}, initial))
  assert.ok(!canWriteBot(all, initial))
  assert.throws(() => bindRole('other', role, '内容', person, true), /STALE/)
  assert.throws(() => appendBotMemory('other', memory, '新行', person), /STALE/)
})
test('only accepted role changes follow, keeping local items, memory, paused state and the same chat identity', () => {
  const [source] = desktopBots([book], all)
  assert.ok(!needsFollow(source))
  const next = { ...source, role: { ...role, blob: 's2' } }
  assert.ok(!needsFollow({ ...next, review: true }))
  assert.ok(needsFollow(next))
  const patch = bindRole('pc', next.role, '新角色', person, true)
  assert.ok(canWriteBot(all, patch))
  assert.equal(patch.id, person.id)
  assert.equal(patch.role, '新角色')
  assert.equal(patch.items, person.items)
  assert.equal(patch.memory, person.memory)
  assert.equal(patch.paused, true)
  assert.ok(!canWriteBot({ phone: { ...person, paused: false } }, patch))
  assert.ok(!canWriteBot({}, patch))
})
test('editing a role forks it; changing only phone Bot memory keeps the role linked', () => {
  const edit = editedBot({ ...person, role: '我的版本' }, person)
  assert.ok(canWriteBot(all, edit))
  assert.equal(edit.origin?.follow, false)
  assert.equal(edit.origin?.version, '')
  const local = appendBotMemory('pc', memory, '偏好\n新内容', person)
  assert.ok(canWriteBot(all, local))
  assert.equal(local.memory, '偏好\n\n新内容')
  assert.equal(local.origin?.follow, true)
  assert.equal(local.role, '角色')
  assert.ok(!canWriteBot({ phone: { ...person, memory: '同时编辑' } }, local))
  assert.throws(() => appendBotMemory('pc', memory, 'x'.repeat(12000), person), /SIZE/)
  assert.equal(nameForPhone('x'.repeat(31) + '📖'), 'x'.repeat(31))
})

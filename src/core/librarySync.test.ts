import test from 'node:test'
import assert from 'node:assert/strict'
import { createHash, randomUUID } from 'node:crypto'
import { setTimeout as delay } from 'node:timers/promises'
import { textSection, LibrarySync, appendMemory, newcomers, planStats, recordOf, sizeOf } from './librarySync'
import { binaryPages, documentPages, libraryDevice, type LibraryKind, type ReadLibrary } from './libraryRemote'
import type { Host, State } from './types'

const online = {
  key: 'direct',
  environmentId: 'office',
  hostKeyId: 'identity',
  label: '演示电脑',
  machine: 'win',
  status: 'online',
  full: true,
  bots: [{ id: 'bot_writer', name: '写作搭档', updatedAt: 1 }],
} as Host
const mockDigest = async (s: string) => createHash('sha256').update(s).digest('hex')
function fixture() {
  const data = new Map<string, string>(),
    listeners = new Set<() => void>()
  const calls: string[] = []
  const source = {
    text: '电脑第一版',
    date: '2026-12-21',
    version: 1,
    mem: '爱用中文\n简短回答',
    legacy: false,
    gone: false,
    breakPage: false,
    failIndex: false,
    paused: false,
    legacyData: 'YWJjZA==',
    hash: 'digest',
  }
  const files = {
    async read(k: string) {
      return data.get(k) ?? null
    },
    async write(k: string, v: string) {
      if (source.failIndex && k === 'paired-local-library-v1') throw Object.assign(Error(), { code: 'STORAGE' })
      data.set(k, v)
    },
    async removeFile(k: string) {
      data.delete(k)
    },
  }
  let current = online
  const set = (h: Host) => {
    current = h
    listeners.forEach((cb) => cb())
  }
  const read: ReadLibrary = async (cmd, args = {}) => {
    calls.push(cmd)
    switch (cmd) {
      case 'mobile_catalog':
        return {
          models: [{ id: 'model-A', providerId: 'p', token: 'never-sync' }],
          ...(!source.legacy && {
            libraryVersion: 1,
            preferences: {
              theme: 'light',
              color: 'paper',
              key: 'never-sync',
              providers: [{ id: 'p', name: 'Provider', models: ['alpha'], apiKey: 'never-sync' }],
            },
          }),
        }
      case 'notes_list':
        return source.gone
          ? []
          : [
              {
                id: 'n1',
                title: '笔记',
                folder: '项目',
                updatedAt: source.date,
                preview: source.text.slice(0, 4),
              },
            ]
      case 'notes_read':
        return { id: 'n1', title: '笔记', folder: '项目', updatedAt: source.date, content: source.text }
      case 'bots_read_home_doc':
        return { content: args.fileName === 'SOUL.md' ? '擅长改写文章' : '只对该 Bot 有效', signature: '1' }
      case 'chat_memory_get':
        return { success: true, l1: { content: source.mem }, l2: { content: '短途出行' }, dir: 'never-sync' }
      case 'kb_list_libraries':
        return [{ id: 'kb_1', name: '周刊' }]
      case 'kb_list_documents':
        return [
          { id: 'doc_a', name: '试验.txt', hash: source.hash, status: 'ready', sizeBytes: 10, chunkCount: 2 },
        ]
      case 'media_station_read':
        assert.deepEqual(args, { id: 'job', index: 0 })
        return { __rawBase64: source.legacyData }
      case 'media_station_list':
        return [
          {
            id: 'job',
            request: { prompt: 'never-sync' },
            outputs: [{ name: '媒体.png', mimeType: 'image/png', preview: 'never-sync' }],
          },
        ]
      case 'mobile_library_read': {
        const item = args.item as { kind: string }
        const i = Number(args.offset ?? 0)
        if (args.info) return { total: 4, revision: 'v' }
        if (item.kind !== 'document')
          return { offset: i, total: 4, revision: 'v', next: i ? null : 3, base64: i ? 'ZA==' : 'YWJj' }
        if (source.paused) await delay(20)
        const chunks = i
          ? [{ index: 1, start: 2, end: 6, text: '甲乙世界' }]
          : [{ index: 0, start: 0, end: 4, text: '✨📖甲乙' }]
        return {
          offset: i,
          total: 2,
          revision: source.breakPage && i ? 'changed' : 'v',
          next: i ? null : 1,
          chunks,
        }
      }
      default:
        throw Error('unexpected route ' + cmd)
    }
  }
  const mobile = {
    snapshot: () => ({ hosts: [current], routes: [current] }) as State,
    subscribe: (fn: () => void) => {
      listeners.add(fn)
      return () => listeners.delete(fn)
    },
    library: (key: string) => {
      assert.equal(key, current.key)
      return {
        read,
        file: async (args: Record<string, unknown>) => {
          const i = Number(args.offset ?? 0)
          return {
            content: i ? 'code' : 'my ',
            size: 7,
            next: i ? 7 : 3,
            binary: false,
            modified: String(source.version),
          }
        },
      }
    },
  }
  const make = () => new LibrarySync(mobile, files, randomUUID, mockDigest)
  const sync = make()
  const view = () => sync.shelf(online)
  const entry = (kind: LibraryKind) => view().records.find((e) => e.current.kind === kind)!
  return { make, source, sync, view, calls, data, entry, set, read }
}
test('one authenticated session imports distinct roles, L1/L2, bot memory, notes, indexed text, originals and media', async () => {
  const { make, sync, view, data, calls, entry, set } = fixture()
  const kinds: LibraryKind[] = ['bot', 'memory', 'knowledge', 'note', 'source', 'media', 'preferences']
  const preview = await sync.preview(online, kinds)
  assert.equal(planStats(view(), preview).added, 10)
  assert.equal(view().records.length, 0)
  assert.equal(calls.includes('notes_read'), false)
  const result = await sync.sync(online, { only: kinds })
  assert.equal(result.added, 10)
  assert.deepEqual(result.issues, [])
  assert.equal(await sync.text(entry('knowledge').current), '✨📖甲乙世界')
  assert.equal(await sync.text(entry('bot').current), '擅长改写文章')
  assert.equal(view().records.filter((r) => r.current.kind === 'memory').length, 3)
  assert.equal(entry('media').current.size, 4)
  assert.equal(entry('source').current.pages, 2)
  assert.equal(sizeOf(view()), result.bytes)
  assert.ok(!JSON.stringify([...data.values()]).includes('never-sync'))
  const repeat = await sync.sync(online, { only: kinds })
  assert.equal(repeat.skipped, 10)
  assert.equal(calls.filter((s) => s === 'notes_read').length, 1)
  const reopened = make()
  set({ ...online, status: 'offline' })
  await reopened.init()
  const items = reopened.shelf(online).records.map((r) => r.current)
  assert.equal((await reopened.search(items, '乙世'))[0].name, '试验.txt')
  assert.equal(await reopened.text(items.find((x) => x.kind === 'note')!), '电脑第一版')
  await assert.rejects(() => reopened.sync(online), /OFFLINE/)
})
for (const choice of ['keep', 'replace', 'both', 'append'] as const)
  test('conflict resolution: ' + choice, async () => {
    const { sync, entry, source, view } = fixture()
    const run = () => sync.sync(online, { only: ['note'] })
    await run()
    const first = entry('note').current
    await sync.edit(view().device, first, '手机编辑')
    source.date = 'later'
    source.text = '电脑第二版'
    assert.equal((await run()).pending, 1)
    const row = entry('note')
    assert.equal(await sync.text(row.current), '手机编辑')
    assert.equal(await sync.text(row.pending!), '电脑第二版')
    await assert.rejects(() => sync.resolve(view().device, row.current.key, choice, 'stale'), /STALE/)
    await sync.resolve(view().device, row.current.key, choice, row.pending!.blob)
    assert.equal(newcomers(view()).length, 0)
    assert.equal((await run()).skipped, 1)
    assert.equal(view().records.length, choice === 'both' ? 2 : 1)
    assert.equal(
      await sync.text(entry('note').current),
      choice === 'append' ? '手机编辑\n\n电脑第二版' : choice === 'keep' ? '手机编辑' : '电脑第二版',
    )
    if (choice === 'both') assert.equal(await sync.text(view().records[1].current), '手机编辑')
  })
test('local memory can be kept separate, appended without duplicates, and never emptied by remote deletion', async () => {
  const { sync, view, source, entry } = fixture()
  assert.equal(appendMemory('不改\r\n原文', '原文\n 新增\n新增\n原文'), '不改\r\n原文\n\n 新增')
  const run = () => sync.sync(online, { only: ['memory'] })
  await run()
  await sync.configure(online, { append: true })
  source.mem = '简短回答\n新偏好\n爱用中文'
  assert.equal((await run()).changed, 1)
  assert.equal(await sync.text(entry('memory').current), '爱用中文\n简短回答\n\n新偏好')
  assert.equal(entry('memory').current.appended, true)
  assert.ok(!entry('memory').current.edited)
  source.mem = ''
  await run()
  assert.equal(view().records.length, 3)
  assert.ok((await sync.text(entry('memory').current)).includes('新偏好'))
})
test('failed writes and obsolete pages do not publish incomplete contents or corrupt the old copy', async () => {
  const { sync, source, view, data } = fixture()
  source.breakPage = true
  const first = await sync.sync(online, { only: ['knowledge', 'note'] })
  assert.equal(first.added, 1)
  assert.equal(first.issues[0].issue, 'changed')
  assert.equal(view().records.length, 1)
  assert.equal([...data.keys()].filter((k) => k.includes('blob')).length, 1)
  source.failIndex = true
  await assert.rejects(() => sync.sync(online, { only: ['bot'] }))
  assert.equal(view().records.length, 1)
  assert.equal([...data.keys()].filter((k) => k.includes('blob')).length, 1)
  source.failIndex = false
  source.gone = true
  await sync.sync(online, { only: ['note'] })
  assert.equal(view().records.length, 1)
  await sync.forget(view().device)
  assert.equal(sync.snapshot().shelves.length, 0)
  assert.equal([...data.keys()].filter((k) => k.includes('blob')).length, 0)
})
test('automatic import is opt-in and verified routes deduplicate; another key cannot inherit a subscription', async () => {
  const { sync, view, set, calls, source, entry } = fixture()
  const reconnect = { ...online, key: 'link' }
  try {
    sync.foregrounded(true)
    await sync.start()
    assert.equal(calls.length, 0)
    await sync.configure(online, { kinds: ['note'], auto: true })
    for (let i = 0; i < 40 && !view().last; i++) await delay(3)
    assert.equal(await sync.text(entry('note').current), '电脑第一版')
    assert.equal(libraryDevice(online), libraryDevice(reconnect))
    const other = { ...online, hostKeyId: 'different' }
    set(other)
    source.text = '第二版'
    source.date = 'next'
    await delay(10)
    assert.equal(sync.shelf(other).records.length, 0)
    set(reconnect)
    for (let i = 0; i < 40 && !entry('note').pending; i++) await delay(3)
    assert.equal(await sync.text(entry('note').pending!), '第二版')
    assert.equal(sync.snapshot().shelves.length, 1)
    await sync.configure(online, { auto: false })
    const count = calls.length
    set(online)
    await delay(15)
    assert.equal(calls.length, count)
  } finally {
    sync.stop()
  }
})

test('cancel between two pages; legacy hosts still import available collections', async () => {
  const { sync, source, data, view } = fixture()
  source.paused = true
  const op = sync.sync(online, { only: ['knowledge'] })
  await delay(8)
  sync.cancel(view().device)
  assert.equal((await op).cancelled, true)
  assert.equal(view().records.length, 0)
  assert.equal([...data.keys()].filter((k) => k.includes('blob')).length, 0)
  source.legacy = true
  const result = await sync.sync(online)
  assert.equal(result.added, 5)
  assert.ok(result.issues.some((i) => i.kind === 'knowledge' && i.issue === 'upgrade'))
})
test('locally removed records do not come back on the next sync without restoring', async () => {
  const { sync, view, entry } = fixture()
  const run = () => sync.sync(online, { only: ['note'] })
  await run()
  const item = entry('note').current
  await sync.remove(view().device, item.key)
  assert.equal((await run()).skipped, 1)
  assert.equal(recordOf(view(), item.key), undefined)
  await sync.restore(view().device)
  assert.equal((await run()).added, 1)
})
test('project sync only follows the exact file selected on the phone', async () => {
  const { sync, entry, source } = fixture()
  const project = { workdir: '/test', path: 'doc/plan.md' }
  await sync.sync(online, { project })
  assert.equal(await sync.text(entry('file').current), 'my code')
  source.version = 2
  assert.equal((await sync.sync(online, { only: ['file'] })).pending, 1)
  await assert.rejects(() => sync.sync(online, { project: { ...project, path: '../other' } }))
})

test('an immediate foreground return retries an interrupted sync even with the same route key', async () => {
  const { sync, view, source, calls } = fixture()
  source.paused = true
  sync.foregrounded(true)
  await sync.start()
  try {
    await sync.configure(online, { kinds: ['knowledge'], auto: true })
    for (let i = 0; i < 80 && !calls.includes('mobile_library_read'); i++) await delay(2)
    assert.ok(calls.includes('mobile_library_read'))
    sync.foregrounded(false)
    sync.foregrounded(true)
    for (let i = 0; i < 120 && !view().records.length; i++) await delay(3)
    assert.equal(view().records.length, 1)
    assert.equal(await sync.text(view().records[0].current), '✨📖甲乙世界')
  } finally {
    sync.stop()
  }
})
test('review decisions and removal cannot overwrite a later edit, even if the incoming snapshot is unchanged', async () => {
  const { sync, source, view, entry } = fixture()
  const run = () => sync.sync(online, { only: ['note'] })
  await run()
  source.date = 'other'
  source.text = '新版'
  await run()
  const { current, pending } = entry('note')
  await sync.edit(view().device, current, '手机刚改')
  await assert.rejects(
    sync.resolve(view().device, current.key, 'replace', pending!.blob, current.blob),
    /STALE/,
  )
  await assert.rejects(sync.remove(view().device, current.key, current.blob), /STALE/)
  assert.equal(await sync.text(entry('note').current), '手机刚改')
})
test('keep is scoped to one change; reverting a note then revisiting it is a new decision', async () => {
  const { sync, source, view, entry } = fixture()
  const run = () => sync.sync(online, { only: ['note'] })
  const original = { ...source }
  await run()
  const next = { text: '变动', date: 'next' }
  Object.assign(source, next)
  await run()
  const { current, pending } = entry('note')
  await sync.resolve(view().device, current.key, 'keep', pending!.blob, current.blob)
  await run()
  assert.equal(entry('note').pending, undefined)
  Object.assign(source, original)
  await run()
  Object.assign(source, next)
  await run()
  assert.ok(entry('note').pending)
})
test('large files are readable section by section without splitting emoji or bridging two file versions', async () => {
  const { sync, entry, source } = fixture()
  const edge = 'x'.repeat(5999) + '📖'
  source.text = edge + '中'.repeat(96 * 1024 - edge.length - 1) + '🪷' + edge.repeat(22)
  await sync.sync(online, { only: ['note'] })
  const note = entry('note').current
  assert.ok(note.pages >= 2)
  assert.equal((await sync.text(note, 6000)).length, 5999)
  for (const item of [note, { ...note, offsets: undefined }]) {
    let joined = ''
    for (let i = 0; i < 200; i++) {
      const { text, hasNext } = await sync.section(item, i)
      assert.equal(text, textSection(source.text, i))
      assert.equal(text, Buffer.from(text).toString())
      joined += text
      if (!hasNext) break
    }
    assert.equal(joined === source.text, true)
  }
})

test('legacy media is read on demand, chunked locally and not downloaded again', async () => {
  const { sync, source, calls, entry } = fixture()
  source.legacy = true
  const bytes = Buffer.alloc(197258, 170)
  source.legacyData = bytes.toString('base64')
  await sync.preview(online, ['media'])
  assert.ok(!calls.includes('media_station_read'))
  for (let i = 0; i < 2; i++) await sync.sync(online, { only: ['media'] })
  const saved = entry('media').current
  assert.equal(saved.pages, 2)
  assert.equal(saved.size, bytes.length)
  assert.equal(calls.filter((c) => c === 'media_station_read').length, 1)
  let stored = ''
  for await (const part of sync.pages(saved)) stored += part
  assert.ok(Buffer.from(stored, 'base64').equals(bytes))
})
test('a changed original with the same byte length cannot replace the verified local original', async () => {
  const { sync, source, entry } = fixture()
  source.hash = await mockDigest('abcd')
  const run = () => sync.sync(online, { only: ['source'] })
  assert.equal((await run()).added, 1)
  const prior = entry('source').current
  source.hash = await mockDigest('abce')
  source.version++
  const stale = await run()
  assert.ok(stale.issues.some((i) => i.issue === 'changed'))
  assert.equal(entry('source').current.blob, prior.blob)
  assert.equal(entry('source').pending, undefined)
})
test('malformed ranges cannot create infinite loops or bad binary copies', async () => {
  const read: ReadLibrary = async () => ({
    offset: 0,
    total: 1,
    revision: 'v',
    base64: 'XX==',
    next: 0,
    chunks: [],
  })
  const bad = async () => {
    for await (const p of binaryPages(read, { kind: 'media', id: 'a', index: 0 }, 'v', 1)) assert.fail(p)
  }
  await assert.rejects(bad)
  await assert.rejects(async () => {
    for await (const p of documentPages(read, { kind: 'document', kbId: 'a', docId: 'b', hash: 'c' }))
      assert.fail(p)
  })
})

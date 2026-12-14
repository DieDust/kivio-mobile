import { test } from 'node:test'
import assert from 'node:assert/strict'
import {
  contextLines,
  parsePatch,
  previewAddress,
  appendPage,
  codeSelection,
  reviewQuote,
  canUseDock,
  workspaceAccess,
} from './diff'
test('unified hunks keep both line numbers including header-like content', () => {
  const [first, second] = parsePatch(
    'diff --git a/file b/file\n--- a/file\n+++ b/file\n@@ -2,2 +2,2 @@\n--- text\n+++ text\n same\n@@ -12 +12 @@\n-old\n+new\ndiff --git a/img b/img\nBinary files a/img and b/img differ',
  )
  assert.deepEqual([first.path, first.adds, first.deletes, second.binary], ['file', 2, 2, true])
  assert.deepEqual(
    first.lines.map((x) => [x.left, x.right]),
    [
      [undefined, undefined],
      [2, undefined],
      [undefined, 2],
      [3, 3],
      [undefined, undefined],
      [12, undefined],
      [undefined, 12],
    ],
  )
  assert.equal(
    new Set(
      contextLines(first.lines, Array(15).fill('x'))
        .map((l) => l.right)
        .filter(Boolean),
    ).size,
    15,
  )
})
test('development preview accepts only explicit host loopback without credentials or tickets', () => {
  assert.equal(previewAddress('5173'), 'http://localhost:5173')
  for (const url of [
    'https://example.com',
    'http://localhost@target',
    'http://localhost:65536',
    'http://localhost/?token=test',
    'http://localhost.evil',
  ])
    assert.throws(() => previewAddress(url))
})
test('quoted Git paths survive Chinese names, deletion and metadata-only changes', () => {
  const files = parsePatch(
    'diff --git "a/\\344\\270\\255.txt" "b/\\344\\270\\255.txt"\n--- "a/\\344\\270\\255.txt"\n+++ /dev/null\n@@ -1 +0,0 @@\n-hello\ndiff --git a/old name b/new name\nrename from old name\nrename to new name',
  )
  assert.deepEqual(
    files.map((x) => x.path),
    ['中.txt', 'new name'],
  )
  assert.equal(files[1].lines.length, 0)
})
test('pure deletion at a high line has local context only', () => {
  const [file] = parsePatch('diff --git a/f b/f\n@@ -91,1 +90,0 @@\n-gone')
  const lines = contextLines(file.lines, Array(110).fill('x'), 2)
  assert.deepEqual(lines.map((x) => x.right).filter(Boolean), [89, 90, 91, 92])
})
test('selection quotes the actual line and preserves nested markup', () => {
  const [file] = parsePatch('diff --git a/f b/f\n@@ -10 +10 @@\n-old\n+```')
  assert.equal(codeSelection(file.lines, 'f', 2, 2).quote, 'f:10\n````\n```\n````')
  assert.throws(() => codeSelection(file.lines, 'f', 1, 4), /STALE/)
})
test('file continuations require the same version and forward progress', () => {
  const page = { text: 'aa', binary: false, version: '42', size: 4, next: 2 }
  const next = { ...page, text: 'bb', next: 4 }
  assert.deepEqual(appendPage([page], next), [page, next])
  for (const mismatch of [page, { ...next, version: '43' }, { ...next, size: 8 }, { ...next, next: 7 }])
    assert.throws(() => appendPage([page], mismatch), /STALE/)
  assert.throws(() => appendPage([page, next], next), /STALE/)
})
test('interactive workspace panels require stage, full control and an explicit grant per action', () => {
  const cap = { projectPreview: true, terminal: true }
  for (const mode of ['preview', 'terminal'] as const) {
    assert.equal(canUseDock(mode, cap, 3, true), true)
    assert.equal(canUseDock(mode, cap, 3, false), false)
    assert.equal(canUseDock(mode, cap, 2, true), false)
    assert.equal(canUseDock(mode, {}, 3, true), false)
  }
  assert.equal(canUseDock('terminal', { projectPreview: true }, 3, true), false)
})

test('menu grants are scoped to the resolved host and conversation and validated before use', async () => {
  const calls: unknown[] = []
  const access = await workspaceAccess(
    async (host, cmd, args) => {
      calls.push([host, cmd, args])
      return cmd === 'dock_resolve_cwd' ? '/project' : { terminal: true, projectPreview: 'true' }
    },
    'one',
    'chat',
  )
  assert.deepEqual(calls, [
    ['one', 'dock_resolve_cwd', { conversationId: 'chat' }],
    ['one', 'dock_capabilities', { workdir: '/project', conversationId: 'chat' }],
  ])
  assert.equal(canUseDock('terminal', access.cap, 3, true), true)
  assert.equal(canUseDock('preview', access.cap, 3, true), false)
  await assert.rejects(workspaceAccess(async () => '', 'one', 'chat'))
  await assert.rejects(
    workspaceAccess(async (_, cmd) => (cmd === 'dock_resolve_cwd' ? '/dir' : []), 'one', 'chat'),
  )
})

test('block review preserves original diff signs and fences, never unselected context or stale blocks', () => {
  const [file] = parsePatch(
    'diff --git a/f b/f\n@@ -1 +1 @@\n-before\n+after\n@@ -20 +20 @@\n-old\n+```\n@@ -25 +25 @@\n-hidden\n+omit',
  )
  const quote = reviewQuote(file.path, file.lines, new Set([1, 0]))
  assert.equal(quote, 'f\n````diff\n@@ -1 +1 @@\n-before\n+after\n@@ -20 +20 @@\n-old\n+```\n````')
  assert.throws(() => reviewQuote(file.path, file.lines, new Set([3])), /STALE/)
  assert.throws(() => reviewQuote(file.path, file.lines, new Set()), /STALE/)
})

test('file changes restart from the beginning, and binary continuations stop at their original offset', async () => {
  const { continueFile } = await import('./diff')
  const page = { text: '界', binary: false, version: '42', size: 6, next: 3 }
  for (const changed of [
    { ...page, version: '43', next: 6 },
    { ...page, next: 5, size: 5 },
    { ...page, next: 3, size: 3 },
  ]) {
    const offsets: number[] = []
    const result = await continueFile([page], async (offset) => {
      offsets.push(offset)
      return offset === 0 ? { ...changed, text: 'new' } : changed
    })
    assert.deepEqual(offsets, [3, 0])
    assert.equal(result.length, 1)
    assert.equal(result[0].text, 'new')
  }
  const binary = { ...page, text: '', binary: true }
  assert.deepEqual(await continueFile([page], async () => binary), [page, binary])
  await assert.rejects(
    continueFile([page, binary], async () => {
      throw Error('unexpected read')
    }),
    /STALE/,
  )
})

test('the byte cursor must come from the Host, including rejected seeks after truncation', async () => {
  const { filePage, continueFile } = await import('./diff')
  const row = { binary: false, content: '界', modified: '42', size: 6, next: 3 }
  const first = filePage(row, true)
  assert.equal(first.next, 3)
  assert.throws(() => filePage({ ...row, next: undefined }, true))
  assert.throws(() => filePage({ ...row, modified: null }, true))
  const result = await continueFile([first], async (offset) => {
    if (offset === 3) throw Object.assign(Error('offset past EOF'), { code: 'REJECTED' })
    return filePage({ ...row, size: 1, next: 1, content: 'a', modified: '43' }, true)
  })
  assert.equal(result.length, 1)
  assert.equal(result[0].text, 'a')
})

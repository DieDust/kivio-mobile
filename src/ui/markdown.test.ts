import test from 'node:test'
import assert from 'node:assert/strict'
import { createReader, fileLink, relativePathInRoot, tableRows, webLink } from './markdown'
import { cleanPreviewText } from './catalog'

const fence = '\x60'.repeat(3)
test('every streamed prefix produces the same text blocks as a cold parse, including partial fence and emoji', () => {
  const input = [
    '# 标题',
    '**Bold** 💬',
    '',
    '> 引用',
    '',
    '|a|b|',
    '|---|---|',
    '|1|2|',
    '',
    fence + 'ts',
    'const value=1;',
    '',
    fence,
    'after',
    '',
    '~~~shell',
    'echo foo',
    '~~~',
    'fin',
  ].join('\r\n')
  const stream = createReader()
  for (let i = 0; i <= input.length; i++) {
    const prefix = input.slice(0, i)
    assert.deepEqual(stream(prefix), createReader()(prefix))
  }
  const parsed = stream(input)
  assert.deepEqual(
    parsed.map((b) => b.kind),
    ['heading', 'text', 'quote', 'table', 'code', 'text', 'code', 'text'],
  )
  assert.equal(parsed[4].language, 'ts')
  assert.equal(parsed[4].body, 'const value=1;\r\n')
  assert.deepEqual(stream('replaced'), createReader()('replaced'))
})
test('incremental parser reuses sealed blocks, handles corrected tails and never discards an unmatched fence', () => {
  const stream = createReader()
  const initial = 'A\n\nB\n\nC'
  const before = stream(initial)
  const after = stream(initial + 'D')
  assert.equal(before[0], after[0])
  assert.equal(before[1], after[1])
  assert.equal(after[2].body, 'CD')
  assert.deepEqual(stream(initial), createReader()(initial))
  const code = stream(fence + 'js\nalert(1)')
  assert.equal(code[0]?.body, 'alert(1)')
})
test('tables fall back to raw text for complex layouts, links require a plain HTTPS origin', () => {
  assert.deepEqual(tableRows('| a | b |\n| --- | :---: |\n| 10 | 20 |'), [
    ['a', 'b'],
    ['10', '20'],
  ])
  assert.equal(tableRows('a|b\n---|---\nbroken'), undefined)
  assert.equal(tableRows('a|b\n---|---\n1\\|2|3'), undefined)
  assert.equal(webLink('[x](javascript:alert(1))'), undefined)
  assert.equal(webLink('[x](https://user:secret@example.org/path)'), undefined)
  assert.equal(webLink('[x](file:///example.txt)'), undefined)
  assert.equal(webLink('[Docs](https://example.org/docs)')?.url, 'https://example.org/docs')
})

test('fileLink parses file://, sandbox:/, POSIX and Windows links with line ranges and URL encoding', () => {
  const vault = fileLink(
    '[INDEX.md](file:///Users/zmair/Library/Application%20Support/com.zmair.kivio/bots/bot/prompt-master-vault/INDEX.md)',
  )
  assert.deepEqual(vault, {
    label: 'INDEX.md',
    path: '/Users/zmair/Library/Application Support/com.zmair.kivio/bots/bot/prompt-master-vault/INDEX.md',
    displayName: 'INDEX.md',
    isDir: false,
    line: undefined,
    endLine: undefined,
    rawTarget: 'file:///Users/zmair/Library/Application%20Support/com.zmair.kivio/bots/bot/prompt-master-vault/INDEX.md',
  })

  const ranged = fileLink('[**kit.tsx**](file:///tmp/demo/kit.tsx#L10-L24)')
  assert.equal(ranged?.displayName, 'kit.tsx')
  assert.equal(ranged?.path, '/tmp/demo/kit.tsx')
  assert.equal(ranged?.line, 10)
  assert.equal(ranged?.endLine, 24)

  const win = fileLink('[app.ts](file:///C:/Work/app.ts:42:5)')
  assert.equal(win?.path, 'C:/Work/app.ts')
  assert.equal(win?.line, 42)

  const dir = fileLink('[portal/src/](file:///Users/zmair/portal/src/)')
  assert.equal(dir?.isDir, true)
  assert.equal(dir?.displayName, 'portal/src/')

  const sandbox = fileLink('[guide.md](sandbox:/notes/guide.md)')
  assert.equal(sandbox?.path, '/notes/guide.md')

  // Reject web/script schemes so webLink and fileLink stay strictly disjoint.
  assert.equal(fileLink('[Docs](https://example.org/docs)'), undefined)
  assert.equal(fileLink('[XSS](javascript:alert(1))'), undefined)
})

test('relativePathInRoot maps host paths inside workdir and rejects outside or traversal paths', () => {
  assert.equal(
    relativePathInRoot(
      '/Users/zmair/Library/Application Support/com.zmair.kivio/bots/bot/prompt-master-vault/INDEX.md',
      '/Users/zmair/Library/Application Support/com.zmair.kivio/bots/bot/',
    ),
    'prompt-master-vault/INDEX.md',
  )
  assert.equal(relativePathInRoot('C:/Work/App/src/a.ts', 'c:\\work\\app'), 'src/a.ts')
  assert.equal(relativePathInRoot('/etc/passwd', '/Users/zmair/project'), undefined)
  assert.equal(relativePathInRoot('/Users/zmair/project/../secret', '/Users/zmair/project'), undefined)
})

test('cleanPreviewText strips both complete and truncated file:// markdown links', () => {
  assert.equal(
    cleanPreviewText('已通读本地 [portal/src/](file:///Users/zmair/very/long/path...'),
    '已通读本地 portal/src/',
  )
  assert.equal(
    cleanPreviewText('更新 [INDEX.md](file:///Users/zmair/INDEX.md) 与 **摘要**'),
    '更新 INDEX.md 与 摘要',
  )
})

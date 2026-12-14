import test from 'node:test'
import assert from 'node:assert/strict'
import { createReader, tableRows, webLink } from './markdown'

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

import test from 'node:test'
import assert from 'node:assert/strict'
import { compareText } from './libraryDiff'

test('the change view reconstructs both versions exactly, including duplicate or blank lines', () => {
  for (const [a, b] of [
    ['首行\n相同\n尾行', '首行\n新增\n相同\n尾行'],
    ['', '开头'],
    ['abc', ''],
    ['A\nA\nB', 'A\nB\nA'],
    ['1\r\n\r\n2\r\n', '\n2\n3'],
  ]) {
    const lines = compareText(a, b)!
    assert.equal(
      lines
        .filter((x) => x.mark !== '+')
        .map((x) => x.text)
        .join('\n'),
      a.replaceAll('\r\n', '\n'),
    )
    assert.equal(
      lines
        .filter((x) => x.mark !== '-')
        .map((x) => x.text)
        .join('\n'),
      b,
    )
  }
  assert.equal(compareText('a\n'.repeat(300), 'b'), undefined)
  assert.equal(compareText('x'.repeat(48000), '1'), undefined)
})

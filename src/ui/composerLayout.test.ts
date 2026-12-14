import assert from 'node:assert/strict'
import test from 'node:test'
import { composerLayout } from './composerLayout'

const phone = {
  text: '请检查这个改动',
  wrapped: false,
  tools: true,
  touch: 48,
  lineHeight: 24,
  viewport: 720,
  occupied: 28,
}

test('inline editor reserves three touch targets, not a character count', () => {
  for (const touch of [44, 48]) {
    const inline = composerLayout({ ...phone, touch, text: 'i'.repeat(40) })
    assert.equal(inline.measure, true)
    assert.equal(inline.stacked, false)
    assert.equal(inline.start, touch)
    assert.equal(inline.end, touch * 2)
    assert.equal(inline.minHeight, touch)
    assert.equal(inline.maxHeight, touch)
    assert.equal(inline.toolbar, 0)
    const wide = composerLayout({ ...phone, touch, wrapped: true })
    assert.equal(wide.start, wide.end)
    assert.equal(wide.toolbar, touch)
    assert.equal(wide.stacked, true)
    assert.ok(wide.start + wide.end < inline.start + inline.end)
  }
})

test('soft wrap uses inline width after expansion and retracts only when there is headroom', () => {
  // In a 360dp window the composer has 324dp inside its frame. Model native
  // glyph widths, including several IME replacements either side of 180dp.
  let wrapped = false
  const transitions = [179, 181, 180, 176, 179, 173, 178].map((width) => {
    const before = composerLayout({ ...phone, wrapped })
    wrapped = width > 324 - before.probeStart - before.probeEnd
    return composerLayout({ ...phone, wrapped }).stacked
  })
  assert.deepEqual(transitions, [false, true, true, true, true, false, false])
  const cleared = composerLayout({ ...phone, text: '', wrapped: true })
  assert.equal(cleared.stacked, false)
  assert.equal(cleared.measure, false)
})

test('pasted code, quoted lines and line separators expand immediately without a measuring copy', () => {
  for (const text of ['x\n', 'src/a.ts:1\r\nreturn x', 'a\rb', 'a\u2028b', 'a\u2029b']) {
    const result = composerLayout({ ...phone, text })
    assert.equal(result.measure, false)
    assert.equal(result.stacked, true)
    assert.equal(result.maxHeight, 6 * 24 + 16)
  }
})

test('keyboard, attachment strip and large fonts limit growth without shrinking touch targets', () => {
  const keyboard = composerLayout({ ...phone, wrapped: true, viewport: 320 })
  assert.equal(keyboard.maxHeight, 3 * 24 + 16)
  const crowded = composerLayout({ ...phone, wrapped: true, viewport: 320, occupied: 160 })
  assert.equal(crowded.maxHeight, 2 * 24 + 16)
  const large = composerLayout({ ...phone, text: '一\n二', lineHeight: 48 })
  assert.equal(large.minHeight, 64)
  assert.equal(large.maxHeight, 4 * 48 + 16)
  const keyboardZoom = composerLayout({
    ...phone,
    text: 'retry(id)\nreturn reconcile(id)',
    lineHeight: 48,
    viewport: 237,
  })
  assert.equal(keyboardZoom.maxHeight, 2 * 48 + 16)
  assert.ok(keyboardZoom.maxHeight + keyboardZoom.toolbar + phone.occupied + phone.touch <= 237)
  const narrow = composerLayout({ ...phone, text: '一\n二', lineHeight: 48, viewport: 135 })
  assert.equal(narrow.stacked, false)
  assert.equal(narrow.toolbar, 0)
  assert.equal(narrow.minHeight, 64)
  assert.equal(narrow.maxHeight, 64)
})

test('send-only builds retain a growing editor without allocating absent tools', () => {
  const result = composerLayout({ ...phone, tools: false, text: 'x\ny' })
  assert.equal(result.toolbar, 0)
  assert.equal(result.end, phone.touch)
  assert.ok(result.start < phone.touch)
  assert.ok(result.maxHeight > result.minHeight)
})

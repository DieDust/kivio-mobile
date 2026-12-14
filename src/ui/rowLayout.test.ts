import assert from 'node:assert/strict'
import test from 'node:test'
import { rowLayout } from './rowLayout'

test('a narrow directory places a pending action first, ahead of the title and preview', () => {
  const wide = rowLayout('attention', 411 - 20 - 54, 1, false, false)
  assert.equal(wide.stacked, false)
  const zoom = rowLayout('attention', 320 - 20 - 54, 2, true, false)
  assert.equal(zoom.actionFirst, true)
  assert.equal(zoom.compactPreview, true)
  assert.equal(zoom.unlimited, false)
})

test('an avatar and a device action leave space for a time but not a long status', () => {
  const available = 320 - 72 - 54
  assert.equal(rowLayout('attention', available, 1, true, false).actionFirst, true)
  assert.equal(rowLayout('recent', available, 1, true, false).stacked, false)
  assert.equal(rowLayout('recent', available, 2, true, false).actionFirst, false)
})

test('detail and settings rows can still show complete text at large type', () => {
  assert.equal(rowLayout(undefined, 180, 2, true, false).unlimited, true)
  assert.equal(rowLayout('attention', 300, 1, false, true).unlimited, true)
  assert.equal(rowLayout(undefined, 180, 1, true, false).stacked, true)
})

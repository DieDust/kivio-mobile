import test from 'node:test'
import assert from 'node:assert/strict'
import { fitWindow } from './adaptive'
import { foldInputPlan, foldPaste, foldRange, foldStep } from './foldInput'

const inset = { left: 0, right: 0, top: 24, bottom: 48 }
const table = fitWindow(882, 852, inset, { axis: 'y', start: 426, end: 426, extent: 852 })

test('the tabletop editor never occupies a normal phone or the reading pane of a book', () => {
  for (const axis of ['none', 'x'] as const) {
    const screen = fitWindow(880, 852, inset, { axis, start: 440, end: 440, extent: 880 })
    assert.equal(foldInputPlan(screen.tray, screen.height, screen.width), undefined)
  }
  assert.equal(foldInputPlan(table.tray, table.height, 260), undefined)
})

test('full area above the fold and a separate typing deck below it, including external keyboards', () => {
  const plan = foldInputPlan(table.tray, table.height, 882)!
  assert.equal(plan.keys, 'inline')
  assert.equal(plan.bottom, inset.bottom)
  assert.equal(plan.gap, 22)
  assert.ok(plan.dock > 300)
  assert.equal(plan.dock + plan.gap + plan.bottom + table.height, 852)
  assert.equal(plan.width, 760)
  assert.deepEqual(foldInputPlan(table.tray, table.height, 882, Number.NaN), plan)
  assert.deepEqual(foldInputPlan(table.tray, table.height, 882, 0), plan)
})

test('the tall Pixel keyboard overlaps the crease and requires a single row on the upper display', () => {
  const plan = foldInputPlan(table.tray, table.height, 882, 394, inset.top)!
  assert.equal(plan.keys, 'inline')
  assert.equal(plan.dock, 0)
  assert.equal(plan.shelf, 0)
  assert.equal(plan.bottom, 852 - 394)
})

test('a flip keyboard can place editing actions under the hinge and keep the transcript height', () => {
  const plan = foldInputPlan(table.tray, table.height, 402, 504, inset.top)!
  assert.equal(plan.keys, 'row')
  assert.equal(plan.dock, 0)
  assert.ok(plan.shelf >= plan.gap + 49)
  assert.equal(852 - plan.bottom - plan.shelf, table.height)
  assert.equal(foldInputPlan(table.tray, table.height, 324, 245, 24)?.keys, 'compact')
})

test('off-centre hinges, thick gaps, narrow screens and varying keyboards never bisect the controls', () => {
  for (const height of [680, 742, 853, 1028]) {
    for (const width of [320, 430, 571, 572, 720, 1400]) {
      const start = Math.round(height * 0.45)
      const end = start + 18
      const { tray, height: upper } = fitWindow(width, height, inset, { axis: 'y', start, end, extent: height })
      assert.ok(tray)
      for (let ime = 184; ime < height + 120; ime += 2) {
        const { dock, bottom, gap, shelf }: NonNullable<ReturnType<typeof foldInputPlan>> = foldInputPlan(tray, upper, width, ime, 24)!
        const edge: number = height - bottom
        assert.ok(edge <= ime && edge <= height - inset.bottom)
        if (shelf || dock) {
          assert.ok(upper + gap >= end + 6)
          assert.equal(edge - (shelf || dock + gap), upper)
          assert.ok(shelf ? shelf - gap >= 49 : dock >= 156)
        } else assert.ok(edge <= start - 6)
      }
    }
  }
})

test('moving the caret preserves Chinese, astral, joined emoji, regional pairs and combining marks', () => {
  const chunks = ['你', '👩🏽‍💻', '🇨🇳', 'a\u0308', '好']
  const text = chunks.join('')
  let position = 0
  for (const char of chunks) {
    const next = foldStep(text, { start: position, end: position }, 1)
    assert.equal(next, position + char.length)
    assert.equal(foldStep(text, { start: next, end: next }, -1), position)
    position = next
  }
  assert.equal(foldStep(text, undefined, 1), text.length)
  assert.equal(foldStep(text, { start: 0, end: 0 }, -1), 0)
  assert.equal(foldStep(text, { start: 1, end: text.length }, -1), 1)
  assert.equal(foldStep(text, { start: 1, end: text.length }, 1), text.length)
})

test('pasting replaces only the current range, handles stale offsets and bounds the draft', () => {
  assert.deepEqual(foldPaste('abXc', { start: 2, end: 3 }, '世界', 8), { text: 'ab世界c', caret: 4 })
  assert.deepEqual(foldPaste('hello', undefined, '!', 6), { text: 'hello!', caret: 6 })
  assert.deepEqual(foldRange('ab', { start: 21, end: 30 }), { start: 2, end: 2 })
  assert.equal(foldPaste('ab', undefined, '😄', 3), undefined)
  assert.equal(foldPaste('ab', undefined, '', 4), undefined)
  assert.deepEqual(foldPaste('ab', undefined, 'x😄', 4), { text: 'abx', caret: 3 })
})

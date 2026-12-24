import test from 'node:test'
import assert from 'node:assert/strict'
import { fitWindow, modalInsets } from './adaptive'
import { sheetTravel, switchAxis, switchLevel, releaseSwitch } from './motion'
import { popupPlacement } from './popupPlacement'

test('switch honours horizontal drag only and settles at a deliberate threshold', () => {
  assert.equal(switchAxis(3, 2), 'undecided')
  assert.equal(switchAxis(8, 25), 'y')
  assert.equal(switchAxis(-14, 2), 'x')
  assert.equal(switchAxis(21, 18), 'y')
  for (const on of [false, true]) {
    const direction = on ? -1 : 1
    assert.equal(switchLevel(on, 9.5 * direction), 0.5)
    assert.equal(releaseSwitch(on, 10 * direction), on)
    assert.equal(releaseSwitch(on, -85 * direction), on)
    assert.equal(releaseSwitch(on, 11 * direction), !on)
    assert.equal(switchLevel(on, 85 * direction), on ? 0 : 1)
  }
})
const safe = { left: 10, right: 9, top: 38, bottom: 24 }
test('measured exit is just outside each surface, independent of viewport and keyboard', () => {
  assert.equal(sheetTravel(175.2, 896), 190)
  assert.equal(sheetTravel(175.2, 420), 190)
  assert.equal(sheetTravel(0, 896), 910)
  assert.equal(sheetTravel(766, 800), 780)
})
test('book mode keeps each action menu in the panel with its control', () => {
  const frame = fitWindow(814, 725, safe, { axis: 'x', start: 390, end: 410, extent: 814 })
  for (const x of [20, 160, 338, 424, 565, 748]) {
    const button = { x, y: 610, width: 26, height: 33 }
    const insets = modalInsets(frame, safe, button)
    const pos = popupPlacement({ ...frame, insets }, button, 'actions', 510, 316)
    assert.ok(x < 390 ? pos.left + pos.width < 390 : pos.left > 410)
    assert.ok(pos.left > safe.left && pos.left + pos.width < 814 - safe.right)
    assert.ok(pos.flip)
  }
  assert.ok(modalInsets(frame, safe).left > 410)
})
test('portrait covers and stale rotation metrics do not split a sheet', () => {
  const intact = fitWindow(448, 996, safe, { axis: 'x', start: 390, end: 410, extent: 814 })
  assert.deepEqual(modalInsets(intact, safe), safe)
  const cover = fitWindow(700, 996, safe, { axis: 'x', start: 225, end: 241, extent: 700 })
  assert.equal(modalInsets(cover, safe).left, 247)
  const mirror = fitWindow(700, 996, safe, { axis: 'x', start: 488, end: 500, extent: 700 })
  assert.equal(modalInsets(mirror, safe).right, 218)
})
test('tabletop menus stay in the source half while a sheet fits in the usable tray', () => {
  const frame = fitWindow(790, 825, safe, { axis: 'y', start: 412, end: 433, extent: 825 })
  assert.equal(modalInsets(frame, safe).top, 439)
  for (const y of [50, 210, 330, 461, 687]) {
    const button = { x: 610, y, width: 36, height: 30 }
    const insets = modalInsets(frame, safe, button)
    const pos = popupPlacement({ width: 790, height: 825, insets }, button, 'details', 224, 182)
    assert.ok(y < 412 ? pos.top + Math.min(182, pos.maxHeight) < 412 : pos.top > 433)
  }
  const shallow = fitWindow(700, 640, safe, { axis: 'y', start: 492, end: 507, extent: 640 })
  assert.equal(modalInsets(shallow, safe).bottom, 154)
})

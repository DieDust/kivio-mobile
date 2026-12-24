import assert from 'node:assert/strict'
import test from 'node:test'
import { canStartPane, direction, fraction, paneWidth, shouldPan, shouldReveal } from './paneMotion'

test('menus leave part of the chat visible on phones and tablets', () => {
  assert.equal(paneWidth(400), 332)
  assert.equal(paneWidth(860), 368)
  assert.equal(shouldPan(6, 1), false)
  assert.equal(shouldPan(-28, 44), false)
  assert.equal(shouldPan(-25, 3), true)
})

test('both sides clamp drags, close on inward flings and support interrupted drags', () => {
  for (const side of ['drawer', 'right'] as const) {
    const sign = direction(side)
    const width = 320
    assert.equal(fraction(sign, -80 * sign, side, width), sign * 0.75)
    assert.equal(fraction(sign * 0.75, 800 * sign, side, width), sign)
    assert.equal(Math.abs(fraction(sign * 0.5, -680 * sign, side, width)), 0)
    assert.equal(shouldReveal(sign * 0.75, -0.85 * sign, side), false)
    assert.equal(shouldReveal(sign * 0.27, 0.85 * sign, side), true)
    assert.equal(shouldReveal(sign * 0.48, 0, side), false)
    assert.equal(shouldReveal(sign * 0.62, 0, side), true)
  }
})

test('a horizontal tab slide cannot steal the drawer gesture on either edge', () => {
  assert.equal(canStartPane(44, 770, 100, 395, 855, 48), false)
  assert.equal(canStartPane(377, 770, -100, 395, 855, 48), false)
  assert.equal(canStartPane(140, 698, 30, 395, 855, 48), false)
  assert.equal(canStartPane(140, 300, 30, 395, 855, 48), true)
  assert.equal(canStartPane(377, 300, -30, 395, 855, 48), true)
})

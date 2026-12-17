import assert from 'node:assert/strict'
import test from 'node:test'
import {
  computeIosKeyboardOverlap,
  normalizeKeyboardDuration,
  shouldUpdateViewportState,
} from './keyboardMath'

test('computeIosKeyboardOverlap handles standard iPhone keyboard, CJK candidate bar growth, floating iPad, and cross-fade mode', () => {
  // iPhone 16 Pro portrait (852pt): standard keyboard (screenY = 516 -> 336pt)
  assert.equal(computeIosKeyboardOverlap(852, { screenY: 516, height: 336 }), 336)

  // CJK Pinyin IME candidate bar appears (+44pt: screenY = 472 -> 380pt)
  assert.equal(computeIosKeyboardOverlap(852, { screenY: 472, height: 380 }), 380)

  // Keyboard hidden at bottom edge (screenY = 852 -> 0pt)
  assert.equal(computeIosKeyboardOverlap(852, { screenY: 852, height: 336 }), 0)

  // iPad external hardware keyboard shortcut bar (55pt)
  assert.equal(computeIosKeyboardOverlap(1024, { screenY: 969, height: 55 }), 55)

  // iPad floating/undocked keyboard positioned off-bottom
  assert.equal(computeIosKeyboardOverlap(1024, { screenY: 1080, height: 320 }), 0)

  // iOS Accessibility Prefer Cross-Fade Transitions (`screenY === 0` while visible)
  assert.equal(computeIosKeyboardOverlap(852, { screenY: 0, height: 336 }), 336)
})

test('normalizeKeyboardDuration preserves instant 0ms and clamps UIKit timings safely', () => {
  assert.equal(normalizeKeyboardDuration(0), 0)
  assert.equal(normalizeKeyboardDuration(250), 250)
  assert.equal(normalizeKeyboardDuration(undefined), 250)
  assert.equal(normalizeKeyboardDuration(40), 140)
  assert.equal(normalizeKeyboardDuration(900), 420)
})

test('shouldUpdateViewportState suppresses mid-animation re-renders above 420pt while tracking compact transitions', () => {
  // Modern iPhone portrait: 746pt -> 430pt across 30 animation frames triggers ZERO state updates
  assert.equal(shouldUpdateViewportState(746, 680, false), null)
  assert.equal(shouldUpdateViewportState(746, 520, false), null)
  assert.equal(shouldUpdateViewportState(746, 430, false), null)

  // Compact viewport (<420pt, e.g. iPhone SE or landscape) updates quantized buckets cleanly and recovers back >=420pt
  const compact = shouldUpdateViewportState(590, 286, false)
  assert.equal(compact, 288)
  const restored = shouldUpdateViewportState(compact!, 590, false)
  assert.equal(restored, 600)

  // When an interactive Question prompt is open, tracks 12pt+ changes
  assert.equal(shouldUpdateViewportState(600, 595, true), null)
  assert.equal(shouldUpdateViewportState(600, 440, true), 440)
})

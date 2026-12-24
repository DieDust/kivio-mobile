import assert from 'node:assert/strict'
import test from 'node:test'
import { cropPhoto, fitPhoto, resting, zoomPhoto, doubleTapPhoto } from './photoGeometry'
const tall = { width: 360, height: 700 },
  wide = { width: 960, height: 480 }
test('contain geometry preserves aspect and never creates a negative scroll extent', () => {
  assert.deepEqual(fitPhoto(tall, 2), { width: 360, height: 180 })
  assert.deepEqual(fitPhoto(wide, 0.5), { width: 240, height: 480 })
  assert.deepEqual(cropPhoto(tall, fitPhoto(tall, 2), { scale: 1, x: 50, y: -10 }), resting)
  assert.deepEqual(fitPhoto(wide, NaN), wide)
})
test('pinch preserves the pixel under both fingers when they translate', () => {
  const pose = { scale: 2, x: -40, y: 40 }
  const from = { x: 9, y: -13 },
    to = { x: -4, y: -22 }
  const moved = zoomPhoto(tall, tall, pose, 4, from, to)
  assert.equal((from.x - pose.x) / 2, (to.x - moved.x) / 4)
  assert.equal((from.y - pose.y) / 2, (to.y - moved.y) / 4)
})
test('double tap magnifies the tapped region then restores the original fit', () => {
  const zoom = doubleTapPhoto(tall, tall, resting, { x: -45, y: 93 })
  assert.equal(zoom.x, 45 * zoom.scale)
  assert.equal(zoom.y, -93 * zoom.scale)
  assert.deepEqual(doubleTapPhoto(tall, tall, zoom, { x: 0, y: 0 }), resting)
})
test('panning past the edge or min/max zoom cannot lose an image', () => {
  const view = fitPhoto(wide, 0.4)
  assert.deepEqual(cropPhoto(wide, view, { x: 9000, y: -9000, scale: 88 }), { x: 0, y: -960, scale: 5 })
  assert.deepEqual(zoomPhoto(wide, view, resting, 0.4, { x: 11, y: 3 }), resting)
})

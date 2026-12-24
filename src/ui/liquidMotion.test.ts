import test from 'node:test'
import assert from 'node:assert/strict'
import { EffortMotion, EndImpact, glints, crest, liquidPath } from './liquidMotion'
test('water rises after motion stops without changing the selected strength', () => {
  for (const held of [true, false])
    for (const ratio of [0.25, 0.5, 1]) {
      const input = { held: true, ratio: 0, reduced: false, burst: 0 }
      const motion = new EffortMotion(input)
      let f = motion.frame(input, 0)
      for (let i = 1; i <= 30; i++) f = motion.frame({ ...input, ratio: (ratio * i) / 30 }, i * 16)
      assert.ok(f.air > 0.9)
      for (let i = 31; i <= 115; i++) {
        const old = f.air
        f = motion.frame({ ...input, held, ratio }, i * 16)
        assert.ok(f.air <= old)
      }
      assert.equal(f.ratio, ratio)
      assert.equal(f.air, 0)
      assert.match(liquidPath(256, 220, f, 0), /^(?:[ML][0-9.]+ -15)+$/)
    }
})
test('the splash rises clear of a fingertip and breaks into separate beads', () => {
  assert.equal(crest(180, 0).length, 0)
  assert.equal(crest(320, 1).length, 0)
  assert.ok(crest(288, 0.18).every((j) => j.neck > 0 && j.body && j.light))
  assert.ok(crest(288, 0.38).some((j) => j.x < 204 && !j.body && !j.light))
  for (const w of [62, 124, 304, 540])
    for (let k = 0; k <= 120; k++) {
      for (const jet of crest(w, k / 120)) {
        assert.ok(jet.neck >= 0 && jet.neck <= 1)
        assert.ok(jet.y >= -76 && jet.y <= 27 && jet.x >= 0 && jet.x <= w + 12)
        assert.doesNotMatch(jet.body + jet.light, /NaN|Infinity/)
      }
    }
})
import { EffortGrip, effortPicker, effortStops, effortPosition } from './phoneSelection'
import { DockMotion } from './phoneDockMotion'

test('release at the nearest stop, including a leftward drag from MAX and sparse touch events', () => {
  const g = new EffortGrip(555, 416, 432, 5, 4)
  assert.equal(g.sample(216), 1)
  assert.equal(g.sample(205), 0)
  assert.equal(g.sample(Number.NaN), 0)
  assert.equal(g.sample(206), 1)
  assert.equal(g.sample(204), 0)
  assert.equal(g.sample(205), 1)
  assert.equal(g.sample(-20), 0)
  assert.equal(g.sample(830), 4)
  for (const count of [1, 2, 3, 4, 5, 6, 9]) {
    for (const width of [145, 240, 312, 480]) {
      const drag = new EffortGrip(72 + width - 16, width - 16, width, count, count - 1)
      for (let i = count - 1; i >= 0; i--)
        assert.equal(drag.sample(88 + ((width - 32) * i) / Math.max(1, count - 1)), i)
    }
  }
})

test('right and left pill motion have identical speed, reach and time on every frame', () => {
  for (const width of [240, 320, 424, 720])
    for (const hz of [30, 60, 90, 120]) {
      const a = new DockMotion(),
        b = new DockMotion()
      for (const mode of [0, -1, 1, 2, 3, 0, 2, -1, 0])
        for (let n = 0; n < hz / 4; n++) {
          const params = { width, mode, drag: -1, pressed: false, reduced: false }
          const l = a.frame({ ...params, left: true }, 1 / hz),
            r = b.frame({ ...params, left: false }, 1 / hz)
          const mirror = (x: number, y: number) => assert.ok(Math.abs(x + y - width) < 0.0001)
          mirror(l.shell.x, r.shell.x)
          mirror(l.button.x, r.button.x)
          assert.deepEqual(l.focus, r.focus)
          for (const [i, item] of l.items.entries()) {
            mirror(item.x, r.items[i].x)
            assert.equal(item.y, r.items[i].y)
            assert.equal(item.selected, r.items[i].selected)
          }
        }
    }
})

test('rail has only provider levels and every marker maps back to its original token', () => {
  const options = effortPicker({ values: ['max', 'X-High', 'high', 'low'], selected: '' }, () => {})
  const steps = effortStops(options.rows)
  assert.deepEqual(
    steps.map((s) => s.key),
    ['low', 'high', 'X-High', 'max'],
  )
  assert.equal(
    steps.some((s) => s.checked),
    false,
  )
  for (const count of [1, 2, 3, 4, 7, 24])
    for (const width of [141, 218, 311]) {
      for (let i = 0; i < count; i++)
        assert.equal(
          Math.round(effortPosition(16 + ((width - 32) * i) / Math.max(1, count - 1), width, count)),
          i,
        )
    }
  assert.deepEqual(effortStops(effortPicker({ values: [], selected: 'max' }, () => {}).rows), [])
})
test('only a fresh pass into the last stop releases the impulse', () => {
  const edge = new EndImpact(true)
  assert.equal(edge.sample(1, 56), false)
  assert.equal(edge.sample(0.7, 113), false)
  assert.equal(edge.sample(1, 145), true)
  assert.equal(edge.sample(1, 989), false)
  edge.sample(0.5, 1030)
  assert.equal(edge.sample(0.99, 1100), true)
})
test('water follows the hand, settles in bounded time and is still in reduced motion', () => {
  const t = { ratio: 0.2, held: false, burst: 0, reduced: false }
  const m = new EffortMotion(t)
  let f = m.frame(t, 0)
  assert.equal(f.splash, 1)
  f = m.frame({ ...t, held: true, ratio: 0.879 }, 18)
  assert.equal(f.ratio, 0.879)
  f = m.frame({ ...t, held: true, ratio: 1, burst: 1 }, 36)
  assert.ok(f.splash < 1)
  assert.ok(glints(256, { ...f, splash: 0.3 }).tinted)
  for (let ms = 52; ms <= 4000; ms += 16) {
    f = m.frame({ ...t, burst: 1, ratio: 0.67 }, ms)
    assert.ok(f.ratio >= 0.67 && f.ratio <= 1)
  }
  assert.equal(f.moving, false)
  assert.doesNotMatch(liquidPath(256, 0, f, 1), /undefined|NaN/)
  f = m.frame({ ...t, reduced: true, burst: 2, ratio: 1 }, 4100)
  assert.equal(f.moving, false)
  assert.equal(f.scale, 1)
  assert.equal(glints(256, f).tinted, '')
})
test('portable dock rotates all tabs in bounds, settles and honors handedness', () => {
  for (const width of [260, 335, 400, 735])
    for (const left of [true, false]) {
      const m = new DockMotion()
      const target = { width, left, mode: 0, reduced: false, pressed: false, drag: -1 }
      let f = m.frame(target, 0)
      assert.equal(f.items[0].x, left ? 28 : width - 28)
      for (const mode of [-1, 2, 1, 0]) {
        for (let i = 0; i < 102; i++) {
          f = m.frame({ ...target, mode }, 1 / 60)
          assert.ok(f.shell.length >= 56)
          assert.ok(f.items.every((v) => v.x >= 27.95 && v.x <= width - 27.95))
        }
        assert.equal(f.moving, false)
        assert.equal(f.items[Math.max(0, mode)].selected, 1)
      }
    }
})

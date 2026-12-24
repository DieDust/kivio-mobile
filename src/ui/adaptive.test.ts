import test from 'node:test'
import assert from 'node:assert/strict'
import {
  fitWindow,
  historyPanel,
  splitDesktop,
  linkedLayout,
  isShortLandscape,
  typingViewport,
  hideTypingHeader,
  welcomeLayout,
  projectWelcome,
  roleSplit,
} from './adaptive'

test('a landscape greeting never intrudes on the system bar, keyboard or composer', () => {
  assert.equal(welcomeLayout(20, 1, true), 'hidden')
  assert.equal(welcomeLayout(104, 1, true), 'inline')
  assert.equal(welcomeLayout(166, 1, false), 'inline')
  assert.equal(welcomeLayout(239, 1.6, false), 'inline')
  assert.equal(welcomeLayout(75, 1.4, true), 'hidden')
  assert.equal(welcomeLayout(255, 1, false), 'regular')
  assert.equal(welcomeLayout(405, 1, true), 'regular')
})

test('only a sufficiently wide and short chat pane places suggestions beside shortcuts', () => {
  assert.deepEqual(projectWelcome({ width: 760, height: 191 }, 1), {
    columns: true,
    compact: true,
    greeting: 'inline',
  })
  assert.deepEqual(projectWelcome({ width: 760, height: 271 }, 1), {
    columns: true,
    compact: true,
    greeting: 'regular',
  })
  assert.deepEqual(projectWelcome({ width: 544, height: 182 }, 1), {
    columns: false,
    compact: true,
    greeting: 'hidden',
  })
  assert.equal(projectWelcome({ width: 665, height: 281 }, 1.5).columns, false)
  assert.equal(projectWelcome({ width: 380, height: 307 }, 1).greeting, 'inline')
  assert.equal(projectWelcome({ width: 294, height: 285 }, 1).greeting, 'hidden')
  assert.equal(projectWelcome({ width: 294, height: 345 }, 1).greeting, 'inline')
  assert.equal(projectWelcome({ width: 380, height: 345 }, 1.4).greeting, 'hidden')
  assert.equal(projectWelcome({ width: 848, height: 586 }, 1.4).compact, false)
  assert.equal(projectWelcome(undefined, 1).columns, false)
})

test('role pickers use two vertical panes only when both remain usable', () => {
  for (const [w, h, scale, side] of [
    [997, 391, 1, true],
    [760, 311, 1, true],
    [900, 640, 1, true],
    [660, 310, 1.5, false],
    [550, 780, 1, false],
    [1000, 160, 1, false],
  ] as const)
    assert.equal(roleSplit(w, h, scale), side)
})
const padding = { left: 8, right: 6, top: 24, bottom: 18 }
test('cover, landscape, unfolded and larger type use the actual available size', () => {
  for (const [w, h, scale, split] of [
    [360, 780, 1, 0],
    [448, 996, 1, 0],
    [920, 412, 1, 0],
    [736, 960, 1, 272],
    [790, 912, 1.3, 0],
    [1100, 900, 1, 341],
    [1340, 980, 1.5, 376],
  ])
    assert.equal(historyPanel(w, h, scale), split)
  for (let width = 320; width < 1600; ++width) {
    const panel = historyPanel(width, 850, 1)
    if (panel) assert.ok(panel >= 272 && width - panel >= 440)
  }
})
test('wide phones keep one workspace, while tablets and separating folds share two panes', () => {
  for (const [w, h] of [
    [760, 368],
    [998, 448],
    [843, 393],
    [940, 490],
  ]) {
    assert.equal(isShortLandscape(w, h), true)
    assert.deepEqual(linkedLayout(w, h, 1, true), { rail: 0, sidebar: 0, gap: 0, wide: false })
  }
  for (const [w, h] of [
    [768, 1024],
    [960, 640],
    [1024, 768],
    [1280, 800],
    [850, 930],
  ]) {
    const p = linkedLayout(w, h, 1, true)
    assert.equal(p.wide, true)
    assert.equal(p.rail, 0)
    assert.ok(w - p.sidebar >= 440)
    assert.equal(linkedLayout(w, h, 1, false).wide, false)
  }
  assert.equal(linkedLayout(760, 1032, 1.45, true).wide, false)
  assert.deepEqual(linkedLayout(786, 448, 1.5, true, { panel: 374, gap: 18 }), {
    rail: 0,
    sidebar: 374,
    gap: 18,
    wide: true,
  })
})

test('a vertical hinge is not part of the project list or detail, even when the crease has zero width', () => {
  for (const end of [400, 421]) {
    const { divider } = fitWindow(808, 900, padding, { axis: 'x', start: 400, end, extent: 808 })
    assert.ok(divider)
    assert.equal(padding.left + historyPanel(794, 900, 1, divider), 394)
    for (const scale of [1, 1.4]) {
      const pc = splitDesktop(divider, scale)
      assert.equal(padding.left + pc.rail + pc.sidebar + pc.gap, end + 6)
    }
  }
})
test('invalid, stale and nonseparating hinge updates leave the bounds alone', () => {
  const original = fitWindow(798, 902, padding, { axis: 'none' })
  for (const [start, end, extent] of [
    [400, 410, 900],
    [300, 250, 798],
    [0, 0, 798],
    [1, Infinity, 798],
    [NaN, 3, 798],
    [1, 2, NaN],
  ]) {
    assert.deepEqual(fitWindow(798, 902, padding, { axis: 'x', start, end, extent }), original)
  }
})
test('short side windows choose a safe pane and tabletop gesture targets stay above the hinge', () => {
  const fold = { axis: 'x' as const, start: 250, end: 260, extent: 700 }
  assert.equal(fitWindow(700, 680, padding, fold).margin.left, 266)
  assert.equal(fitWindow(700, 680, padding, { ...fold, start: 450, end: 470 }).width, 444)
  assert.equal(fitWindow(700, 680, padding, { axis: 'y', start: 334, end: 346, extent: 680 }).height, 328)
})

test('a short keyboard viewport gives up the header before it covers Send', () => {
  const open = { open: true, screenY: 126, height: 0 }
  assert.equal(typingViewport(368, 24, open), 102)
  assert.equal(typingViewport(126, 24, open), 102)
  assert.equal(typingViewport(400, 24, { open: true, height: 274 }), 102)
  assert.equal(typingViewport(400, 24, { ...open, open: false }), undefined)
  assert.ok(hideTypingHeader(102, 1))
  assert.equal(hideTypingHeader(190, 1), false)
  assert.ok(hideTypingHeader(190, 1.4))
  assert.equal(hideTypingHeader(undefined, 2), false)
  assert.equal(hideTypingHeader(290, 1.7), false)
})

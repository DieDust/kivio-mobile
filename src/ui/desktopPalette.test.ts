import test from 'node:test'
import assert from 'node:assert/strict'
import { themes, desktopPalette, contrast, effortInk } from './desktopPalette'

for (const theme of themes) {
  for (const dark of [false, true]) {
    test('legible menu, selection and controls on ' + theme.id + (dark ? ' dark' : ' light'), () => {
      const c = desktopPalette(dark, theme.id)
      for (const surface of [c.bg, c.elevated, c.soft, c.surface]) {
        for (const label of [c.text, c.muted, c.accent])
          assert.ok(contrast(label, surface) >= 4.5, label + ' on ' + surface)
      }
      const inks = ['default', 'low', 'medium', 'high', 'xhigh', 'max', 'ultra'].map((s) =>
        effortInk(s, c, dark),
      )
      assert.equal(new Set(inks).size, inks.length)
      for (const surface of [c.bg, c.surface, c.soft, c.hover, c.elevated])
        for (const ink of inks) assert.ok(contrast(ink, surface) >= 4.5, ink + ' on ' + surface)
      assert.equal(effortInk('X-HIGH', c, dark), effortInk('xhigh', c, dark))
      assert.ok(contrast(c.accent, c.onAccent) >= 4.5)
      assert.ok(contrast(c.text, c.dockActive) >= 4.5)
      assert.notEqual(c.dockActive, c.glass.slice(0, 7))
    })
  }
}

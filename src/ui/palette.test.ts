import assert from 'node:assert/strict'
import test from 'node:test'
import { light, night } from './palette'

function luminance(hex: string) {
  const [r, g, b] = [1, 3, 5]
    .map((i) => parseInt(hex.slice(i, i + 2), 16) / 255)
    .map((v) => (v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4))
  return 0.2126 * r + 0.7152 * g + 0.0722 * b
}
function contrast(a: string, b: string) {
  const x = luminance(a),
    y = luminance(b)
  return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05)
}
for (const [name, c] of Object.entries({ light, night })) {
  test(name + ' palette enforces text, action and input boundary contrast', () => {
    for (const bg of [c.bg, c.surface, c.hover, c.soft]) {
      for (const text of [c.text, c.secondary, c.muted, c.accent, c.success, c.danger])
        assert.ok(contrast(text, bg) >= 4.5)
      assert.ok(contrast(c.strong, bg) >= 3)
    }
    assert.ok(contrast(c.accent, c.onAccent) >= 4.5)
  })
}

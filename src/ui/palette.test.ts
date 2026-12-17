import assert from 'node:assert/strict'
import test from 'node:test'
import { easedBackdropGradient, light, night, projectMonogram } from './palette'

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

test('projectMonogram handles accented Latin, CJK, ZWJ emoji clusters, flags and whitespace', () => {
  assert.equal(projectMonogram(''), 'K')
  assert.equal(projectMonogram('   '), 'K')
  assert.equal(projectMonogram('  sam   lee '), 'S')
  assert.equal(projectMonogram('Ólafur Darri Ólafsson'), 'Ó')
  assert.equal(projectMonogram('Éclair'), 'É')
  assert.equal(projectMonogram('Đặng Thị Ngọc Hân'), 'Đ')
  assert.equal(projectMonogram('über'), 'Ü')
  assert.equal(projectMonogram('王秀英'), '王')
  assert.equal(projectMonogram('🦊 Fox'), 'F')
  assert.equal(projectMonogram('\u{1F469}\u{1F3FD}\u200D\u{1F4BB} Priya'), 'P')
  assert.equal(projectMonogram('\u{1F469}\u{1F3FD}\u200D\u{1F4BB}'), '\u{1F469}\u{1F3FD}\u200D\u{1F4BB}')
  assert.equal(projectMonogram('🇯🇵'), '🇯🇵')
  assert.equal(projectMonogram('🇯🇵 東京'), '東')
})

test('easedBackdropGradient generates multi-stop eased alpha ramps without 2-stop seams', () => {
  const grad = easedBackdropGradient(light.bg, 80)
  assert.ok(grad.startsWith('linear-gradient(180deg,'))
  assert.ok(grad.includes('rgba(252, 251, 249, 0) 0%'))
  assert.ok(grad.includes('rgba(252, 251, 249, 1) 80%'))
  assert.ok(grad.includes('rgb(252, 251, 249) 100%'))
  // At least 7 stops along the ease curve + terminal 100% stop
  assert.ok(grad.split('rgba(').length - 1 >= 7)
})

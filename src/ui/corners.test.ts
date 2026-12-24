import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import test from 'node:test'
import { chatFrame } from './chatLayout'
import { corners, innerCorner } from './corners'

test('native assistant and mobile screens use the same logical radii', () => {
  const native = readFileSync(join(process.cwd(),
    'modules/kivio-agent/android/src/main/java/app/kivio/agent/Corners.kt'), 'utf8')
  const values = Object.fromEntries(Array.from(native.matchAll(/const val ([A-Z]+) = (\d+)/g),
    ([, key, value]) => [key.toLowerCase(), Number(value)]))
  assert.deepEqual(values, corners)
})

test('inset surfaces share a centre and chat and PC use the same shapes', () => {
  assert.equal(innerCorner(corners.card, 4), corners.field)
  assert.equal(innerCorner(corners.field, 4), corners.inset)
  assert.equal(innerCorner(corners.inset, corners.card), 0)
  assert.equal(chatFrame.userBubble.borderRadius, corners.card)
  assert.ok(chatFrame.composer.borderRadius * 2 < chatFrame.composer.minHeight)
  assert.ok(chatFrame.chip.borderRadius * 2 >= chatFrame.chip.height)
})

test('scrolling forms and reasoning keep bounded corners when content grows', () => {
  assert.ok(corners.field <= 12 && corners.card <= 18 && corners.dialog <= 22)
  const ui = (name: string) => readFileSync(join(process.cwd(), 'src/ui', name), 'utf8')
  const drawer = ui('phoneDrawer.tsx')
  const editor = drawer.slice(drawer.indexOf('function EditorCard'), drawer.indexOf('function ContextMenu'))
  assert.doesNotMatch(editor, /corners\.pill/)
  assert.match(drawer, /borderRadius: corners\.dialog,[^}]*overflow: 'hidden'[\s\S]{0,380}<EditorCard/)
  const loading = ui('chatLoading.tsx')
  assert.doesNotMatch(loading, /corners\.pill[^}]{0,260}\}\}\s*>\s*<ScrollView/)
})

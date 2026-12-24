import assert from 'node:assert/strict'
import test from 'node:test'
import { chatFrame, editorHeight, mobileEditor, modelLabelWidth, queueLayout } from './chatLayout'
import {
  composerLayout,
  hasComposerTokenTrigger,
  mayTriggerComposerSuggestion,
  nextComposerExpansion,
  shouldTrackCaretState,
  type ComposerExpansionState,
} from './composerLayout'

const phone = {
  text: '请检查这个改动',
  wrapped: false,
  tools: true,
  touch: 48,
  lineHeight: 24,
  viewport: 720,
  occupied: 28,
}

test('inline editor reserves three touch targets, not a character count', () => {
  for (const touch of [44, 48]) {
    const inline = composerLayout({ ...phone, touch, text: 'i'.repeat(40) })
    assert.equal(inline.measure, true)
    assert.equal(inline.stacked, false)
    assert.equal(inline.start, touch)
    assert.equal(inline.end, touch * 2)
    assert.equal(inline.minHeight, touch)
    assert.equal(inline.maxHeight, touch)
    assert.equal(inline.toolbar, 0)
    const wide = composerLayout({ ...phone, touch, wrapped: true })
    assert.equal(wide.start, wide.end)
    assert.equal(wide.toolbar, touch)
    assert.equal(wide.stacked, true)
    assert.ok(wide.start + wide.end < inline.start + inline.end)
  }
})

test('soft wrap uses inline width after expansion and retracts only when there is headroom', () => {
  // In a 360dp window the composer has 324dp inside its frame. Model native
  // glyph widths, including several IME replacements either side of 180dp.
  let wrapped = false
  const transitions = [179, 181, 180, 176, 179, 173, 178].map((width) => {
    const before = composerLayout({ ...phone, wrapped })
    wrapped = width > 324 - before.probeStart - before.probeEnd
    return composerLayout({ ...phone, wrapped }).stacked
  })
  assert.deepEqual(transitions, [false, true, true, true, true, false, false])
  const cleared = composerLayout({ ...phone, text: '', wrapped: true })
  assert.equal(cleared.stacked, false)
  assert.equal(cleared.measure, false)
})

test('pasted code, quoted lines and line separators expand immediately without a measuring copy', () => {
  for (const text of ['x\n', 'src/a.ts:1\r\nreturn x', 'a\rb', 'a\u2028b', 'a\u2029b']) {
    const result = composerLayout({ ...phone, text })
    assert.equal(result.measure, false)
    assert.equal(result.stacked, true)
    assert.equal(result.maxHeight, 6 * 24 + 16)
  }
})

test('keyboard, attachment strip and large fonts limit growth without shrinking touch targets', () => {
  const keyboard = composerLayout({ ...phone, wrapped: true, viewport: 320 })
  assert.equal(keyboard.maxHeight, 3 * 24 + 16)
  const crowded = composerLayout({ ...phone, wrapped: true, viewport: 320, occupied: 160 })
  assert.equal(crowded.maxHeight, 2 * 24 + 16)
  const large = composerLayout({ ...phone, text: '一\n二', lineHeight: 48 })
  assert.equal(large.minHeight, 64)
  assert.equal(large.maxHeight, 4 * 48 + 16)
  const keyboardZoom = composerLayout({
    ...phone,
    text: 'retry(id)\nreturn reconcile(id)',
    lineHeight: 48,
    viewport: 237,
  })
  assert.equal(keyboardZoom.maxHeight, 2 * 48 + 16)
  assert.ok(keyboardZoom.maxHeight + keyboardZoom.toolbar + phone.occupied + phone.touch <= 237)
  const narrow = composerLayout({ ...phone, text: '一\n二', lineHeight: 48, viewport: 135 })
  assert.equal(narrow.stacked, false)
  assert.equal(narrow.toolbar, 0)
  assert.equal(narrow.minHeight, 64)
  assert.equal(narrow.maxHeight, 64)
})

test('send-only builds retain a growing editor without allocating absent tools', () => {
  const result = composerLayout({ ...phone, tools: false, text: 'x\ny' })
  assert.equal(result.toolbar, 0)
  assert.equal(result.end, phone.touch)
  assert.ok(result.start < phone.touch)
  assert.ok(result.maxHeight > result.minHeight)
})

test('T3 composer expansion hysteresis prevents toolbar oscillation during mid-sentence edits and IME replacements', () => {
  let state: ComposerExpansionState = { height: 22, expanded: false, inlineWidth: 0 }
  const metrics = { lineHeight: 22, minMeasurableWidth: 48 }

  // Short single-line text stays in the compact 1-row pill and records inline slot width
  state = nextComposerExpansion(state, { height: 22, viewWidth: 196 }, '修复滚动体验', metrics)
  assert.equal(state.expanded, false)
  assert.equal(state.inlineWidth, 196)

  // Wrapping past 1.48 lines expands smoothly to the 2-row toolbar
  state = nextComposerExpansion(
    state,
    { height: 44, viewWidth: 196 },
    '请参考 T3 Code 移动端重构输入框和消息排队体验',
    metrics,
  )
  assert.equal(state.expanded, true)

  // Even after widening to full-width 320pt row where height measures 1 line (22pt),
  // a >10-char sentence stays stably expanded instead of bouncing back to 1-row mid-typing!
  state = nextComposerExpansion(
    state,
    { height: 22, viewWidth: 320 },
    '请参考 T3 Code 移动端重构输入框',
    metrics,
  )
  assert.equal(state.expanded, true)

  // Shortening below threshold or clearing after send collapses cleanly back to compact pill
  state = nextComposerExpansion(state, { height: 22, viewWidth: 320 }, '好的', metrics)
  assert.equal(state.expanded, false)

  // Quoted passage / attachment strip forces expanded toolbar even before typing
  state = nextComposerExpansion(state, { height: 22, viewWidth: 196 }, '', {
    ...metrics,
    forceExpanded: true,
  })
  assert.equal(state.expanded, true)
})

test('focus and selection fast-path skips Composer re-renders when no token or completion can trigger', () => {
  // Empty draft and short drafts without /, $, or @ never trigger focus/selection state churn
  assert.equal(hasComposerTokenTrigger(''), false)
  assert.equal(mayTriggerComposerSuggestion(''), false)
  assert.equal(mayTriggerComposerSuggestion('hi'), false)
  assert.equal(mayTriggerComposerSuggestion('  '), false)
  assert.equal(shouldTrackCaretState('', undefined, 0), false)
  assert.equal(shouldTrackCaretState('hi', 2, 1), false)

  // Long plain sentences (>96 chars, no triggers) skip selection state churn too
  const longPlain = '这是一段很长的普通消息，用来确认在没有斜杠命令或引用符号的时候移动光标不会触发整个输入框重渲染，即使超过九十六个字符也可以保持高帧率。'.repeat(2)
  assert.equal(mayTriggerComposerSuggestion(longPlain), false)
  assert.equal(shouldTrackCaretState(longPlain, 10, 42), false)

  // Trigger characters activate exact caret tracking immediately
  assert.equal(hasComposerTokenTrigger('/plan'), true)
  assert.equal(hasComposerTokenTrigger('看看 @src/ui'), true)
  assert.equal(hasComposerTokenTrigger('运行 $audit'), true)
  assert.equal(mayTriggerComposerSuggestion('/'), true)
  assert.equal(shouldTrackCaretState('/plan', 5, 5), false)
  assert.equal(shouldTrackCaretState('/plan', 5, 3), true)

  // Local completion candidates (3..96 chars starting with letter/CJK) only care whether caret is at end
  assert.equal(mayTriggerComposerSuggestion('修复键盘'), true)
  assert.equal(shouldTrackCaretState('修复键盘', 4, 4), false)
  assert.equal(shouldTrackCaretState('修复键盘', 4, 2), true)
  assert.equal(shouldTrackCaretState('修复键盘', 2, 1), false)
  assert.equal(shouldTrackCaretState('修复键盘', 2, 4), true)
})

test('single row composers keep the empty field small and only grow for a draft', () => {
  assert.equal(chatFrame.composer.minHeight, 56)
  for (const height of [0, 74, 160, 460, 820, 1300]) {
    assert.equal(editorHeight('', height), chatFrame.field.minHeight)
    assert.equal(editorHeight('line one\nline two', height) >= chatFrame.field.minHeight, true)
  }
  assert.equal(editorHeight('message'), 132)
  assert.equal(editorHeight('message', 460), 132)
  assert.equal(editorHeight('message', 240), 82)
  assert.equal(editorHeight('message', 160), 54)
})

test('the mobile hit area uses existing padding and a single follow-up needs one row', () => {
  assert.equal(mobileEditor.target + 2 * (mobileEditor.inset + chatFrame.composer.borderWidth), chatFrame.composer.minHeight)
  assert.ok(mobileEditor.target >= 48 && mobileEditor.disc < mobileEditor.target)
  for (const width of [320, 360, 448, 844]) {
    for (const scale of [1, 1.3, 1.8, 2.0]) {
      const one = queueLayout(1, false, width, scale)
      assert.ok(one.single && one.rowHeight >= mobileEditor.target && one.rowHeight >= scale * 20 + 16)
      assert.equal(queueLayout(2, false, width, scale).single, false)
      assert.equal(queueLayout(1, true, width, scale).single, false)
    }
  }
  assert.equal(queueLayout(1, false, 448, 1).rowHeight, 48)
  assert.equal(queueLayout(1, false, 448, 1).compactAction, false)
  assert.equal(queueLayout(1, false, 360, 1.6).compactAction, true)
})

test('short and long titles share a bounded header with the model and the effort control', () => {
  for (const width of [270, 320, 360, 390, 448, 630, 820]) {
    for (const scale of [1, 1.2, 1.6]) {
      const active = modelLabelWidth(width, '交付前的测试清单', scale)
      assert.ok(active <= modelLabelWidth(width, '图', scale))
      assert.ok(active <= 212 && active <= width - 125)
      assert.ok(width - 125 - active >= 60)
    }
  }
})

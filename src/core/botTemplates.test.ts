import assert from 'node:assert/strict'
import test from 'node:test'
import { matchingTemplates, phoneTemplates, templateDraft, templateSplit } from './botTemplates'
import { canWriteBot, editedBot } from './libraryBots'
import { momo } from '../generated/momo'

test('all desktop template identifiers, mascots and previous mobile starters are available', () => {
  const templates = phoneTemplates(true)
  assert.deepEqual(templates.slice(0, 8).map(t => t.id), [
    'daily-assistant', 'morning-brief', 'commitment-tracker',
    'code-review', 'bug-investigator', 'unreviewed-work', 'weekly-notes', 'data-analyst',
  ])
  assert.deepEqual(matchingTemplates(true, 'mobile', '').map(t => t.name), ['研究助手', '开发搭档', '写作编辑'])
  assert.equal(new Set(templates.map(t => t.id)).size, templates.length)
  for (const zh of [true, false]) {
    for (const t of phoneTemplates(zh)) {
      assert.ok(Object.hasOwn(momo, t.mascot))
      const draft = templateDraft(t, zh)
      assert.equal(draft.mascot, t.mascot)
      assert.ok(canWriteBot({}, editedBot(draft)))
      assert.ok(draft.role.includes(t.method) && draft.role.includes(t.output))
      assert.ok(!draft.role.includes(t.example))
      assert.equal(draft.memory, '')
      assert.equal(draft.items, '')
      assert.equal(draft.origin, undefined)
      assert.equal(draft.id, '')
      if (!zh) assert.doesNotMatch(draft.role, /[\u4e00-\u9fff]/)
      draft.name = 'Different'
      assert.notEqual(templateDraft(t, zh).name, draft.name)
    }
  }
})
test('category filtering and bilingual mobile search work together', () => {
  assert.equal(matchingTemplates(false, 'daily', '').length, 3)
  assert.equal(matchingTemplates(true, 'coding', 'ＢＵＧ 复现')[0]?.id, 'bug-investigator')
  assert.equal(matchingTemplates(false, 'content', '统计')[0]?.name, 'Data analyst')
  assert.equal(matchingTemplates(true, 'all', 'CODE REVIEW')[0]?.name, '代码审查管家')
  assert.equal(matchingTemplates(true, 'daily', 'CODE REVIEW').length, 0)
})
test('mobile template detail follows usable layout, fold panes and text scale', () => {
  assert.equal(templateSplit(448, 856, 1), false)
  assert.equal(templateSplit(641, 720, 1), false)
  assert.equal(templateSplit(744, 920, 1), true)
  assert.equal(templateSplit(850, 284, 1), false)
  assert.equal(templateSplit(850, 370, 1), true)
  assert.equal(templateSplit(820, 680, 1.35), false)
})

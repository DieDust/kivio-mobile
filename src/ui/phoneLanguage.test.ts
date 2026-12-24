import assert from 'node:assert/strict'
import test from 'node:test'
import { builtinSkills, enabledSkills, emptyBook, skillMarkdown, updateSkill } from './phoneSkills'
import { SkillIssue } from './skillLabels'
import { approvalLabels } from './phoneIntent'
import { phoneSuggestions } from './phoneShortcuts'
import { threadTitle, type Thread } from './phoneLibrary'
import labels from '../../modules/kivio-agent/android/src/main/resources/phone-tools.json'
import { appLanguage, chineseUi } from './appLanguage'

test('fresh phone UI follows the system and respects saved languages on subsequent starts', () => {
  for (const raw of [undefined, null, 'system', 'unrecognized']) {
    const choice = appLanguage(raw).code
    assert.equal(choice, 'system')
    assert.equal(chineseUi(choice, 'zh'), true)
    for (const language of ['en', 'ko', 'ar', 'fr', 'ja', null]) assert.equal(chineseUi(choice, language), false)
  }
  assert.equal(chineseUi(appLanguage('zh').code, 'en'), true)
  assert.equal(chineseUi(appLanguage('en').code, 'zh'), false)
})

const han = /[\u3400-\u9fff]/
test('changing languages preserves command names and security keys', () => {
  const commands = phoneSuggestions('/')
  const translated = phoneSuggestions('/', true)
  assert.deepEqual(translated.map(i => i.key), commands.map(i => i.key))
  assert.ok(translated.every(i => !han.test(i.title)))
  const en = approvalLabels((_, v) => v)
  const zh = approvalLabels(v => v)
  assert.deepEqual(Object.keys(en),Object.keys(zh))
  assert.equal(en.full, 'Full access')
  assert.equal(zh.full, '完全访问')
})

test('tool cards have a translated explanation for every alias and action', () => {
  assert.deepEqual(Object.keys(labels.tools).sort(), Object.keys(labels.en.tools).sort())
  assert.deepEqual(Object.keys(labels.states).sort(), Object.keys(labels.en.states).sort())
  for (const target of Object.values(labels.aliases)) assert.ok(Object.hasOwn(labels.en.tools, target))
  for (const [name, detail] of Object.values(labels.en.tools)) {
    assert.ok(name.length && detail.length)
    assert.doesNotMatch(name + detail, han)
  }
})

test('skill labels and starters localize without rewriting existing prompts or IDs', () => {
  const original = builtinSkills()
  const en = builtinSkills(false)
  assert.deepEqual(en.map(s => s.id),original.map(s => s.id))
  for (const skill of en) {
    assert.doesNotMatch(skill.name + skill.brief + skill.starter + skill.instructions, han)
    assert.ok(skillMarkdown(skill,false).includes('## Example'))
  }
  const own = {...original[0], id:'mine-1', name:'我的技能'}
  const book=updateSkill(emptyBook('phone'),own)
  const options=enabledSkills({...book, disabled:[original[0].id]},false)
  assert.ok(options.some(i => i.name === own.name && i.starter === own.starter))
  assert.ok(!options.some(i => i.id === original[0].id))
  assert.throws(()=>updateSkill(book,{ ...own,name:'' }), (e:unknown)=>e instanceof SkillIssue && !!e.english)
  assert.equal(threadTitle({bot:'missing',title:'请保留'} as Thread, {bots:{}}, 'Deleted bot'), 'Deleted bot · 请保留')
})

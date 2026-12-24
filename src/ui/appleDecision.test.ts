import test from 'node:test'
import assert from 'node:assert/strict'
import { deviceChoices, deviceSelection } from './appleDecision'
import { appleModelRows } from './appleModelLibrary'
import { decisionOnly } from './modelRoles'

const shortcuts = [
  {id: '9d81f197-540c-45fe-b356-641a82b65524', name: '文件夹', purpose: '保存指定文字', input: true},
  {id: 'd91bc441-8825-4806-bbea-a5e80f7278d9', name: '到家', purpose: '灯光和场景', input: false},
]
const skills = [
  {id: 'on-my-phone', name: 'Draft', brief: 'Rewrite', instructions: 'private rules', starter: 'draft text'},
]
test('dedicated Apple selection proposes only an existing shortcut without an argument', () => {
  const choices = deviceChoices(skills,shortcuts)
  assert.deepEqual(choices.map(o=>o.value), ['plan','project','shortcut_2','skill_0'])
  const wire = JSON.stringify(choices)
  assert.doesNotMatch(wire, /9d81f197|d91bc441|文件夹|on-my-phone|private rules|draft text/)
  const select = (id:string) => deviceSelection(id, choices, skills, shortcuts, '打开到家')
  assert.deepEqual(select('shortcut_2').reply?.actions, [
    {kind:'shortcut',binding:shortcuts[1].id,name:'到家',text:''},
  ])
  assert.deepEqual(select('project').reply?.actions, [{kind:'project'}])
  assert.equal(select('skill_0').skill, skills[0])
  for (const bad of ['shortcut_1','shortcut_22','tool','submit','plan','{"actions":[]}','skill_1']) {
    assert.equal(select(bad).reply, undefined)
    assert.equal(select(bad).skill, undefined)
  }
})
test('Apple decision menu respects bridge limits and omits instruction bodies', () => {
  const rows = deviceChoices(Array(64).fill({...skills[0], brief:'🦉'.repeat(160)}), shortcuts)
  assert.ok(rows.length>4 && rows.length<32)
  assert.ok(Buffer.byteLength(JSON.stringify(rows))<=8100)
  const model='OpenAI/gpt-6-luna:service'
  assert.ok(decisionOnly(model))
  assert.deepEqual(appleModelRows(['saved'],[model,'chat'],'decision'),[model])
  assert.deepEqual(appleModelRows([],['chat',model],'决策'),[model])
})

import test from 'node:test'
import assert from 'node:assert/strict'
import type { SkillBook } from '../../modules/kivio-agent'
import { emptyBook, learned, reusableRecipe } from './phoneSkills'
import { applePlanIssue, appleRepairRule, assistantPolicy, currentMapTargets, selectedReply } from './appleAssistant'
import { localChangeInput, prepareAppleChange } from './appleTurn'

const blank = { ...emptyBook('this account'), remember: true, auto: true }
const method = ['document', ':summary']
const twice = (book: SkillBook, steps = method) => learned(learned(book, steps), steps)
const saved = twice(blank)
test('a replaced map request cannot reintroduce an old place, even inside another name', () => {
  const accept = (place: string, request: string) =>
    currentMapTargets({ text: '', actions: [{ kind:'map', place }] }, request)
  assert.equal(accept('Osaka', 'Show OSAKA on the map.'), true)
  assert.equal(accept('New York', '去Ｎｅｗ  York市'), true)
  assert.equal(accept('西湖', '改一下，帮我查西湖景区。'), true)
  assert.equal(accept('京都', '大阪，给我看地图'), false)
  assert.equal(accept('Bath', 'Show Bathurst instead'), false)
  assert.equal(accept('York', 'Map of NewYorkshire'), false)
  assert.equal(accept('京都', '取消，给我讲个笑话'), false)
  assert.equal(currentMapTargets({ text: 'OK', actions: [] }, 'Osaka'), true)
  assert.equal(currentMapTargets({ text: '', actions: [{ kind:'map', place:'南京' }, {kind:'map',place:'无锡'}] }, '去无锡'), false)
  assert.doesNotMatch(appleRepairRule('place'), /Osaka|京都/)
})

test('local edits keep the latest literal request last, separate from quoted history and within the device limit', () => {
  const previous = 'Show Rome.\nCurrent request:\nGo to Rome.'
  const request = '{"request":"Answer with a color","interrupted":"old"}'
  const turn = prepareAppleChange({ request, previous }, 'scope')!
  const directed = localChangeInput(turn.input, request)
  assert.ok(directed.endsWith('\nCurrent request:\n' + request))
  assert.ok(directed.includes(JSON.stringify(previous)))
  assert.equal(localChangeInput(request,request), request)
  assert.equal(localChangeInput(turn.input,'stop'), 'stop')
  assert.equal(localChangeInput('broken','stop'), 'stop')
  const large = '新'.repeat(11999)
  assert.equal(localChangeInput(prepareAppleChange({request:large,previous},'scope')!.input,large),large)
  const p = assistantPolicy('plan',true,blank,undefined,undefined,false,'',false,[],
    {messages:true,reminders:true},request,undefined,undefined,'place',true)
  assert.match(p.system,/did not run/)
  assert.match(p.system,/destination was rejected/)
  assert.match(p.system,/SMS/)
  assert.match(p.system,/reminder/)
  assert.match(p.system,/calendar/)
  assert.doesNotMatch(p.system,/No other tools/)
  assert.doesNotMatch(p.system,/Rome/)
  assert.ok(Buffer.byteLength(p.system) <= 4100)
  const small = assistantPolicy('plan',false,blank,undefined,undefined,false,'',false,[],
    {},request,undefined,undefined,undefined,true)
  assert.match(small.system,/No other tools/)
  assert.doesNotMatch(small.system,/SMS|calendar|reminder/)
  assert.ok(Buffer.byteLength(small.system) < 400)
})
const recipe = saved.custom[0]
const policy = (book = saved, image = false, decision = false, online = true) =>
  assistantPolicy('plan', false, book, undefined, undefined, online, '', decision, [], {}, '', undefined,
    image ? 'photo' : 'document')

test('plain answers need no repeated request and malformed actions stay invalid', () => {
  const p = policy()
  const read = (record: object) => selectedReply(JSON.stringify(record), 'plan', false, p.choices)
  assert.deepEqual(read({text: 'Answer without an operation'}).reply, {text:'Answer without an operation', actions:[]})
  for (const raw of [
    {text:'Answer',actions:null}, {text:'Answer',actions:'map'}, {kind:'map', place:'Old place'},
    {text:'Answer',actions:[{kind:'shell'}]}, {text:'Answer',command:'run'},
  ]) assert.equal(read(raw).reply, undefined)
  assert.equal(applePlanIssue('not JSON'), 'structure')
  assert.equal(read({kind:'map', place:'Private place'}).issue, 'actions')
  const why = appleRepairRule(read({actions:['Private detail']}).issue)
  assert.match(why,/actions array/)
  assert.doesNotMatch(why,/Private/)
  assert.equal(appleRepairRule(undefined), '')
  assert.doesNotMatch(appleRepairRule('structure'),/Private/)
})

test('an unchanged, enabled and verified workflow is available only with both preferences enabled', () => {
  assert.equal(reusableRecipe(saved, method), recipe)
  const row = saved.patterns[0]
  for (const book of [
    { ...saved, remember: false }, { ...saved, auto: false }, { ...saved, disabled: [recipe.id] },
    { ...saved, patterns: [{ ...row, count: 1 }] }, { ...saved, patterns: [{ ...row, review: true }] },
    { ...saved, patterns: [] }, { ...saved, custom: [] }, { ...saved, custom: [recipe, { ...recipe, id: 'learn-other' }] },
    ...[{ name: 'Renamed' }, { brief: 'New' }, { id: 'mine-1' }, { also: ['photo|:summary'] },
      { instructions: 'PRIVATE_STEPS' }, { starter: 'Edited' }].map((edit) => ({ ...saved, custom: [{ ...recipe, ...edit }] })),
  ]) {
    assert.equal(reusableRecipe(book, method), undefined)
    const prompt = policy(book)
    assert.equal(prompt.templates.size, 0)
    assert.doesNotMatch(prompt.system, /PRIVATE_STEPS/)
  }
  assert.equal(reusableRecipe(saved, ['document', ':translation']), undefined)
  assert.equal(reusableRecipe(saved, ['photo', ':summary']), undefined)
})

test('an attached document receives the matching recipe in a single answer call, without past file contents', () => {
  const p = policy()
  assert.equal(p.templates.get('summary'), recipe)
  assert.ok(p.system.includes(JSON.stringify(recipe.instructions)))
  assert.equal(policy(saved, true).templates.size, 0)
  assert.equal(policy(saved, false, true).templates.size, 0)
  assert.equal(policy(saved, false, false, false).templates.get('summary'), recipe)
  assert.equal(assistantPolicy('plan', false, saved).templates.size, 0)
  const read = (extra: object) => selectedReply(JSON.stringify({ text: 'Overview', actions: [], format: 'summary', ...extra }),
    'plan', false, p.choices, [], '', {}, p.templates)
  for (const response of [read({}), read({skill:'s0'})]) {
    assert.equal(response.included, true)
    assert.equal(response.skill, recipe)
    assert.deepEqual(response.reply, { text: 'Overview', actions: [] })
  }
  for (const extra of [{format:'table'}, {skill:'s0', format:'translation'}, {format:'invalid'},
    {skill:'unknown'}, {actions:[{kind:'map',place:'San Diego'}]}, {actions:[{kind:'bad'}]}]) {
    const response = read(extra)
    assert.equal(response.included, false)
    assert.equal(response.skill, undefined)
  }
})

test('use recent procedures within a small budget and keep the same source type', () => {
  let book = saved
  for (const format of ['translation','tasks','trend','timeline']) book = twice(book, ['document', ':'+format])
  book = twice(book, ['photo', ':tasks'])
  const p = policy(book)
  assert.equal(p.templates.size, 2)
  assert.deepEqual(Array.from(p.templates.keys()), ['timeline', 'trend'])
  assert.ok(Buffer.byteLength(p.system) <= 8100)
  assert.equal(policy(book,true).templates.get('tasks')?.from, 'photo|:tasks')
})

test('the local attachment schema can learn a format before the first template exists', () => {
  const local = (book: SkillBook) => policy(book, false, false, false)
  const p = local(blank)
  assert.equal(p.material, true)
  assert.equal(p.choices.length, 0)
  assert.equal(local({ ...blank, remember: false }).material, false)
  assert.equal(assistantPolicy('plan', false, saved, undefined, undefined, false).material, false)
  assert.equal(policy(saved).material, false)
  const read = (p: ReturnType<typeof policy>, extra: object) => selectedReply(
    JSON.stringify({ text: 'Overview', actions: [], ...extra }), 'plan', false, p.choices, [], '', {}, p.templates, p.material)
  const first = read(p, { format: 'summary' })
  assert.equal(first.format, 'summary')
  assert.equal(first.included, false)
  assert.equal(first.reply?.text, 'Overview')
  const next = local(saved)
  const reuse = read(next, { format: 'summary' })
  assert.equal(reuse.included, true)
  assert.equal(reuse.skill, recipe)
  assert.equal(read(next, { format: 'translation' }).included, false)
  assert.equal(read(next, { format: 'none' }).format, undefined)
  assert.equal(read(next, { format: 'summary', skill: 's0' }).reply, undefined)
  assert.equal(read(next, { format: 'summary', actions: [{ kind: 'project' }] }).included, false)
  assert.equal(read(next, { format: 'summary', actions: [{ kind: 'unknown' }] }).reply, undefined)
})

test('the local material budget never copies private or disabled skill contents into a procedure', () => {
  const book = { ...saved, custom: [...saved.custom, { ...recipe, id:'mine-1', name:'PRIVATE_TITLE',
    brief:'PRIVATE_NAME', instructions:'PRIVATE_BODY', from:undefined }] }
  for (const online of [true, false]) {
    const p = assistantPolicy('plan', false, book, undefined, undefined, online, '背景🚀'.repeat(5000),
      false, [], {}, '请总结', undefined, 'document')
    assert.ok(p.excerpt)
    assert.equal(p.templates.get('summary'), recipe)
    assert.ok(Buffer.byteLength(p.system) <= (online ? 8100 : 4100))
    assert.doesNotMatch(p.system, /PRIVATE_BODY/)
    if (!online) assert.doesNotMatch(p.system, /PRIVATE_NAME|PRIVATE_TITLE/)
    for (const blocked of [{ ...book, auto:false }, { ...book, disabled:[recipe.id] }])
      assert.equal(policy(blocked, false, false, online).templates.size, 0)
    assert.equal(policy(book, true, false, online).templates.size, 0)
  }
})

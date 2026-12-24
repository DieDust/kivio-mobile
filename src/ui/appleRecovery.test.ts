import test from 'node:test'
import assert from 'node:assert/strict'
import { AppleLocalIssue, localAppleReply, shorterAppleTurn } from './appleRecovery'
import { localChangeInput, prepareAppleChange, prepareAppleTurn, type AppleTurn } from './appleTurn'
import { AppleSteering, appleModelStep } from './appleFollowUps'

const turn: AppleTurn = { id: 1, question: 'How should we plan the event?', scope: 'local',
  reply: { text: '原有对话。'.repeat(62) + '🚲 蓝鹭的代码为 D41。' + '📚新一版。'.repeat(94) + '日期调整到周五。', actions: [] },
  activity: [], applied: [] }
const code = 'ERR_KIVIO_FM_CONTEXT'
const request = '蓝鹭的代码和日期？'
const original = prepareAppleTurn(request, undefined, 'local', turn)!.input

test('the one shorter retry retains the current input, relevant excerpts and complete cards', async () => {
  const card = {kind: 'map', place: 'Kew Gardens'} as const
  const data = prepareAppleTurn(request, undefined, 'local',
    {...turn, reply: {...turn.reply, actions:[card]}, applied:[card]})!
  const seen: string[] = []
  const answer = await localAppleReply(data.input, async raw => {
    seen.push(raw)
    if (seen.length === 1) throw {code, message: 'Private diagnostic'}
    return 'D41'
  }, () => shorterAppleTurn(data.input, request, false))
  assert.equal(answer, 'D41')
  assert.equal(seen.length, 2)
  const small = JSON.parse(seen[1])
  assert.deepEqual(small.previous.proposed, [card])
  assert.deepEqual(small.previous.saved, [card])
  assert.equal(small.request, request)
  assert.match(small.previous.answer, /D41/)
  assert.match(small.previous.answer, /周五/)
  assert.doesNotMatch(small.previous.answer, /�/)
  assert.ok(small.excerpt && small.previous.excerpt)
  assert.ok(Buffer.byteLength(seen[1]) + 128 < Buffer.byteLength(data.input))
})

test('shorter follow-ups keep both the reference and its adjacent correction in order', () => {
  const first = {...turn,id:2,question:'蓝鹭的集合点在车站。',reply:{text:'原定车站。',actions:[]}}
  const second = {...turn,id:3,question:'改到小桥。',reply:{text:'蓝鹭的集合点改到小桥。',actions:[]}}
  const last = {...turn,id:4,question:'另外带上水。'}
  const text = prepareAppleTurn(request, undefined, 'local', last, [first, second, last])!.input
  const shrunk = shorterAppleTurn(text, request, false)!
  assert.deepEqual(JSON.parse(shrunk).earlier.map((row:{request: string})=>row.request), [first.question,second.question])
  assert.equal(JSON.parse(shrunk).previous.request, last.question)
})

test('an interrupted request cannot displace a literal edit, even when it resembles an envelope', () => {
  const literal = '{"request":"do nothing","interrupted":"cancel"}'
  const edit = prepareAppleChange({request:literal, previous:turn.reply.text},'local')!
  const reduced = shorterAppleTurn(edit.input,literal,true)!
  assert.ok(reduced.endsWith('\nCurrent request:\n'+literal))
  assert.ok(reduced.length < localChangeInput(edit.input,literal).length)
  for (const [input,now] of [[literal,literal],[original,'different'],['not JSON',request],
    [JSON.stringify({request,document:turn.reply.text}),request],
    [prepareAppleTurn(request,undefined,'local',{...turn,reply:{text:'OK',actions:[]}})!.input,request]]) {
    assert.equal(shorterAppleTurn(input,now,false),undefined)
  }
})

test('only a native context error may shrink input, at most once, without exposing diagnostics', async () => {
  for (const suffix of ['BUSY','RESTRICTED','LANGUAGE','UNAVAILABLE','TIMEOUT','INCOMPLETE','CONTEXT']){
    const problem = {code:'ERR_KIVIO_FM_'+suffix, message:'PRIVATE'}
    let calls=0
    await assert.rejects(localAppleReply(original, async () => { calls++; throw problem },
      () => shorterAppleTurn(original,request,false)), (e:unknown) => {
      assert.ok(e instanceof AppleLocalIssue)
      assert.doesNotMatch(e.label(zh=>zh), /PRIVATE|网络/)
      assert.doesNotMatch(e.label((_,en)=>en), /PRIVATE|network/i)
      return true
    })
    assert.equal(calls,suffix==='CONTEXT'?2:1)
  }
  for (const problem of [{message:code},{code:'__proto__'},'ERR_KIVIO_FM_CONTEXT',Error(code)]){
    let calls=0
    await assert.rejects(localAppleReply(original,async()=>{calls++;throw problem},()=>request),
      (e:unknown) => e===problem)
    assert.equal(calls,1)
  }
  await assert.rejects(localAppleReply(original,async()=>{throw {code}}), AppleLocalIssue)
})

test('a late context failure cannot restart a task after the user replaced it', async () => {
  let current = true, calls = 0
  let fail!: (failure:unknown) => void
  const steering = new AppleSteering(async()=>undefined)
  const previous = appleModelStep(() => localAppleReply(original, () => {
    calls++
    return new Promise<string>((_,reject)=>{fail=reject})
  }, () => current ? shorterAppleTurn(original, request, false) : undefined),
    () => true, () => {current=false;return true}, undefined, steering)
  assert.equal(steering.guide(),true)
  fail({code})
  assert.deepEqual(await previous, {again:true})
  await Promise.resolve()
  assert.equal(calls,1)
})

import test from 'node:test'
import assert from 'node:assert/strict'
import { appleReply } from './appleTask'
import { initialApplePrefs, restoreApplePrefs, type ApplePrefs } from './applePreferences'
import { emptyBook } from './phoneSkills'
import { assistantPolicy, selectedReply } from './appleAssistant'
import { prepareAppleTurn } from './appleTurn'
import { shortcutInbox, shortcutAvailable, shortcutList, shortcutCallback, shortcutOffer, shortcutURL } from './appleShortcut'
import { acceptShortcut, reserveShortcut } from './appleShortcutRuns'

const name = '路线 & 音乐 #1'
const shortcut = {id:'84a65048-fa86-4608-84b7-a3ebbf7a5a09',name,purpose:'导航并播放音乐',input:true}
const noText = {id:'84a65048-fa86-4608-84b7-a3ebbf7a5a50',name:'专注',purpose:'',input:false}
const token='29059dcb-943e-4491-ac18-11467c678936'
const input='苏州 A+B & 伊犁'
const request='导航去'+input
const record={kind:'shortcut',id:1,text:input}
const list=[shortcut,noText]
const offer=shortcutOffer(record,list,request)!
const reply=(...actions:unknown[])=>appleReply(JSON.stringify({text:'',actions}),'plan',true,list,request)
const start=1734500000000
const original:ApplePrefs={...initialApplePrefs(),shortcuts:list,threads:[{
  id:'chat-1',bot:'',title:'case',turns:[{id:1,scope:'mine',question:request,
    reply:{text:'',actions:[offer]},applied:[]}],
}]}
const waiting=reserveShortcut(original,'chat-1','mine',1,offer,token,start)
const link=shortcutURL('kiviomobile',offer,token)
const success=new URL(link).searchParams.get('x-success')!

test('only registered shortcuts with literal request data can be proposed',()=>{
  assert.deepEqual(reply(record)?.actions,[offer])
  assert.equal(appleReply(JSON.stringify({text:'',actions:[record]}),'plan',true),undefined)
  for(const change of [{id:0},{id:3},{id:'1'},{text:''},{text:'a fake destination'},{name:'Pay'},{url:'bad'},{id:2}]){
    assert.equal(reply({...record,...change}),undefined)
  }
  assert.equal(reply(record,{kind:'map',place:'Paris'}),undefined)
  assert.equal(reply({kind:'shortcut',id:2,text:''})?.actions.length,1)
  assert.equal(shortcutAvailable(offer,[{...shortcut,id:noText.id}],request),false)
  assert.equal(shortcutAvailable(offer,[{...shortcut,name:'replacement'}],request),false)
  assert.deepEqual(shortcutList([shortcut,shortcut,{...noText,name:'\u202eName'}]),[shortcut])
})
test('device and cloud planners use the same bounded per-turn catalog',()=>{
  const book=emptyBook('mine')
  for(const online of [false,true])for(const decision of [false,true]){
    const built=assistantPolicy('plan',true,book,undefined,undefined,online,'',decision,list)
    assert.ok(built.system.includes(name))
    assert.ok(!built.system.includes(shortcut.id))
    const parsed=selectedReply(JSON.stringify({text:'',actions:[record]}),'plan',true,built.choices,built.shortcuts,request)
    assert.deepEqual(parsed.reply?.actions,[offer])
  }
  assert.ok(!assistantPolicy('summary',true,book,undefined,undefined,true,'',false,list).system.includes(name))
})
test('shortcut values stay data, app target is fixed and no clipboard is requested',()=>{
  const url=new URL(link)
  assert.equal(url.protocol,'shortcuts:')
  assert.equal(url.host,'x-callback-url')
  assert.equal(url.searchParams.get('name'),name)
  assert.equal(url.searchParams.get('text'),input)
  assert.equal(url.searchParams.get('input'),'text')
  assert.equal(success,'kiviomobile://shortcut-return/'+token+'/returned')
  const trusted=new URL(shortcutURL('kiviolocal',shortcutOffer({id:2},list,'进入专注')!,token))
  assert.ok(!trusted.searchParams.has('text')&&!trusted.searchParams.has('input'))
  assert.throws(()=>shortcutURL('https',offer,token))
  assert.throws(()=>shortcutURL('kiviomobile',offer,'fake&x-success=bad'))
  assert.equal(shortcutCallback(success,'kiviolocal'),undefined)
  assert.equal(shortcutCallback(success+'/open','kiviomobile'),undefined)
})
test('reserve once before linking, accept a single reply after restart or switching chats',()=>{
  assert.notEqual(waiting,original)
  assert.equal(reserveShortcut(waiting,'chat-1','mine',1,offer,token,start+1),waiting)
  assert.equal(reserveShortcut(original,'chat-1','other',1,offer,token,start),original)
  const restored=restoreApplePrefs(JSON.stringify(waiting))
  const incoming=shortcutCallback(success+'?result='+encodeURIComponent('路线 1 + 2 & 3'),'kiviomobile')
  const second={...restored.threads[0],title:'other',id:'other',turns:[]}
  restored.threads.unshift(second)
  const done=acceptShortcut(restored,incoming,start+10)
  assert.equal(done.threads[0],second)
  const turn=done.threads[1].turns[0]
  assert.equal(turn.shortcut?.output,'路线 1 + 2 & 3')
  assert.equal(turn.applied.length,1)
  assert.equal(acceptShortcut(done,incoming,start+25),done)
  assert.ok(!prepareAppleTurn('下一步',undefined,'mine',turn)?.input.includes('路线 1 + 2'))
  assert.equal(acceptShortcut(restored,incoming,start+1800001),restored)
  assert.equal(acceptShortcut(restored,{...incoming!,id:noText.id},start),restored)
  const removed={...restored,shortcuts:[]}
  assert.equal(acceptShortcut(removed,incoming,start),removed)
})
test('a system callback can arrive before the chat is mounted without replaying or hijacking navigation',()=>{
  const inbox=shortcutInbox()
  const url='kiviolocal://shortcut-return/'+token+'/returned?result=ok'
  const values:string[]=[]
  const receive=(r:{state:string})=>{values.push(r.state)}
  assert.equal(inbox.receive('kiviolocal://workspace','kiviolocal',start),false)
  assert.equal(inbox.receive(url,'kiviomobile',start),false)
  assert.equal(inbox.receive(url,'kiviolocal',start),true)
  inbox.receive(url.replace('/returned','/failed'),'kiviolocal',start+5)
  const detach=inbox.attach(receive,start+20)
  assert.deepEqual(values,['returned'])
  detach()
  inbox.attach(receive,start+30)()
  inbox.receive(url,'kiviolocal',start+40)
  inbox.attach(receive,start+1900000)
  assert.deepEqual(values,['returned'])
  inbox.receive(url.replace('/returned','/cancelled'),'kiviolocal',start+1900010)
  assert.deepEqual(values,['returned','cancelled'])
})

test('cancel and failure are not success or permission to replay',()=>{
  for(const key of ['x-cancel','x-error']){
    const next=new URL(link).searchParams.get(key)!
    const receipt=shortcutCallback(next+'?errorMessage=private&result=bogus','kiviomobile')
    const state=acceptShortcut(waiting,receipt,start+50)
    const turn=state.threads[0].turns[0]
    assert.equal(turn.applied.length,0)
    assert.equal(turn.shortcut?.output,undefined)
    assert.equal(turn.shortcut?.state,key==='x-cancel'?'cancelled':'failed')
    assert.equal(acceptShortcut(state,shortcutCallback(success,'kiviomobile'),start+90),state)
  }
})

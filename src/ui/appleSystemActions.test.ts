import assert from 'node:assert/strict'
import test from 'node:test'
import { appleReply, appleInstructions, systemTime, type SystemAction, type SystemActions } from './appleTask'
import { reserveSystemAction, settleSystemAction } from './appleSystemActions'
import { initialApplePrefs, restoreApplePrefs, type ApplePrefs } from './applePreferences'
import { assistantPolicy, selectedReply } from './appleAssistant'
import { emptyBook } from './phoneSkills'

test('Chinese app time uses Chinese labels and 24-hour clocks even on English devices',()=>{
  const start=new Date(2030,2,5,8,5).getTime()/1000
  assert.equal(systemTime(start,true,undefined,2029),'2030年3月5日  08:05')
  assert.equal(systemTime(start,true,start+3600,2030),'3月5日  08:05–09:05')
  assert.equal(systemTime(start,true,start+86400,2030),'3月5日  08:05–3月6日  08:05')
})
const now = Date.UTC(2026,11,22)
const local={messages:true,reminders:true}
const sms={kind:'sms',phone:'+15550100100',text:'到站了'} as const
const question='给 +15550100100 发短信说到站了'
const reminder={kind:'reminder',title:'取快递',due:'2030-04-02T12:30'} as const
const key={scope:'scope',thread:'thread',turn:1,index:0,token:'run1'}
function read(actions:unknown[],enabled:SystemActions=local,prompt=question) {
  return appleReply(JSON.stringify({text:'',actions}),'plan',true,[],prompt,enabled)?.actions
}
function state(item:SystemAction):ApplePrefs{
  return {...initialApplePrefs(),threads:[{id:'thread',title:'demo',bot:'',
    turns:[{id:1,question,scope:key.scope,applied:[],reply:{text:'',actions:[item]}}]}]}
}
const first=(s:ApplePrefs)=>s.threads[0].turns[0]
test('local capability detection governs both the prompt and the parser, independently of Calendar',()=>{
  assert.equal(read([sms],{}),undefined)
  assert.equal(read([reminder],{messages:true}),undefined)
  assert.doesNotMatch(appleInstructions('plan',new Date(),true),/"kind":"sms"/)
  for(const cloud of [true,false]){
    const policy=assistantPolicy('plan',false,emptyBook('scope'),undefined,undefined,cloud,'',false,[],local)
    assert.ok(Buffer.byteLength(policy.system)<= (cloud?8100:4100))
    assert.match(policy.system,/"kind":"sms"/)
    assert.match(policy.system,/"kind":"reminder"/)
    assert.deepEqual(selectedReply(JSON.stringify({text:'',actions:[sms]}),'plan',false,policy.choices,[],
      question,local).reply?.actions,[sms])
  }
})

test('only one explicit Messages draft, exact number and user-authored body; selecting a recipient stays in Messages',()=>{
  assert.deepEqual(read([sms]),[sms])
  assert.deepEqual(read([{...sms,phone:''}],local,'给小李发到站了'),[{...sms,phone:''}])
  for(const bad of [{phone:'15550100100'},{phone:'10100'},{phone:'+155501001001'},{phone:'*123#'},
    {text:'别走'},{text:'到\n站了'},{to:'other'},{phone:'张三'},{url:'sms:123'}]){
    assert.equal(read([{...sms,...bad}]),undefined)
  }
  assert.equal(read([sms,reminder]),undefined)
  assert.equal(read([{...sms,phone:'155501'}],local,'15550123 到站了'),undefined)
})

test('reminders require real local dates and explicit task titles, and an expired time cannot be reserved',()=>{
  for(const bad of [{due:'2030-02-29T12:30'},{due:'2030-04-02T24:00'},{due:1},
    {title:''},{title:'a\nb'},{notes:'hidden'}])assert.equal(read([{...reminder,...bad}]),undefined)
  const item=read([reminder])![0]
  assert.ok(item.kind==='reminder')
  assert.equal(item.due,new Date(2030,3,2,12,30).getTime()/1000)
  const original=state(item)
  assert.equal(reserveSystemAction(original,key,item,local,item.due*1000),original)
  const held=reserveSystemAction(original,key,item,local,now)
  assert.notEqual(original,held)
  assert.deepEqual(first(settleSystemAction(held,key,'saved')).applied,[item])
})

test('a reserve survives restart and cannot submit twice, cross chats, use attachments or replay imported actions',()=>{
  const original=state(sms)
  const held=reserveSystemAction(original,key,sms,local,now)
  assert.notEqual(held,original)
  const revived=restoreApplePrefs(JSON.stringify(held))
  assert.equal(reserveSystemAction(revived,key,first(revived).reply.actions[0] as SystemAction,local,now),revived)
  assert.equal(settleSystemAction(revived,{...key,token:'other'},'submitted'),revived)
  assert.equal(settleSystemAction(revived,{...key,thread:'other'},'submitted'),revived)
  const delivered=settleSystemAction(revived,key,'submitted')
  assert.deepEqual(first(delivered).applied,[sms])
  assert.equal(settleSystemAction(delivered,key,'cancelled'),delivered)
  assert.equal(reserveSystemAction(original,key,sms,{},now),original)
  for(const extras of [{imported:true},{attachment:'document'},{question:'随便写'}]){
    const s=state(sms)
    Object.assign(first(s),extras)
    assert.equal(reserveSystemAction(s,key,sms,local,now),s)
  }
})

test('an unknown outcome cannot be repeated; refusal and cancellation need another user tap',()=>{
  const held=reserveSystemAction(state(sms),key,sms,local,now)
  for(const reason of ['cancelled','denied','failed','unavailable']){
    const next=settleSystemAction(held,key,reason)
    assert.deepEqual(first(next).applied,[])
    assert.notEqual(reserveSystemAction(next,key,sms,local,now),next)
  }
  const unknown=settleSystemAction(held,key,'uncertain')
  assert.equal(first(unknown).localRuns?.[0].state,'unknown')
  assert.equal(reserveSystemAction(unknown,key,sms,local,now),unknown)
})

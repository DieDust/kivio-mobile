import assert from 'node:assert/strict'
import test from 'node:test'
import {
  affected, facts, forgetRequest, memoryDetail, memorySwitch, memoryTime, preference,
  proposedRows, topicPreview, topics, type Book, type Proposal,
} from './memorySummary'

const t=(zh:string)=>zh
const en=(_:string,s:string)=>s
const book: Book={
  scope:'one',generation:32,enabled:true,project:'',friends:3,
  items:[{key:'compare',value:'list',explicit:true},{key:'steps',value:'list',explicit:false}],
  notes:[
    {id:'n1',title:'手机系统',body:'Android 16',at:4,topic:'常用设备'},
    {id:'n2',title:'工作环境',body:'使用 Kotlin。',at:3,topic:'常用设备'},
    {id:'n3',title:'旧记录',body:'读过一本书',at:2},
    {id:'n4',title:'项目',body:'讨论回答偏好',at:1,topic:'回答偏好'},
  ],
}
test('summary groups records while preserving every tap target and keeps contacts separate',()=>{
  const rows=facts(book,t)
  const all=topics(rows,'')
  assert.equal(all.length,5)
  assert.deepEqual(all.map(g=>g.title),['回答偏好','可能的偏好','常用设备','关于我','回答偏好'])
  assert.deepEqual(topicPreview(all[2],false).rows.map(r=>[r.id,r.title,r.body]),[
    ['n1','手机系统','Android 16'],['n2','工作环境','使用 Kotlin。'],
  ])
  assert.equal(all[2].records.length,2)
  assert.equal(rows.length,6)
  assert.equal(rows[0].body,'对比用列表')
  assert.equal(rows[1].body,'步骤分点列出')
  assert.equal(preference('steps','list',en),'Number each step')
})
test('memory search includes title, body and topic, in English and Chinese',()=>{
  const rows=facts(book,en)
  assert.equal(topics(rows,' koTLin ')[0].records[0].id,'n2')
  assert.equal(topics(rows,'常用设备')[0].records.length,2)
  assert.equal(topics(rows,'旧记录')[0].title,'About me')
  assert.equal(topics(rows,'not found').length,0)
})
test('collapsed topics preserve duplicate bodies and reveal all matches after expansion or search',()=>{
  const records=Array.from({length:6},(_,i)=>({id:'n'+i,body:'相同内容',title:'标题'+i,topic:'设备',at:i+1}))
  const group=topics(records,'')[0]
  const preview=topicPreview(group,false)
  assert.deepEqual(preview.rows.map(r=>r.id),['n0','n1','n2'])
  assert.equal(preview.remaining,3)
  assert.deepEqual(topicPreview(group,false,'  '),preview)
  assert.deepEqual(topicPreview(group,true),{rows:records,remaining:0})
  assert.deepEqual(topicPreview(group,false,'设备'),{rows:records,remaining:0})
  assert.deepEqual(preview.rows.map(r=>memoryDetail(book,records,r.id,t)?.title),['标题0','标题1','标题2'])
})
test('app language controls memory timestamps independently of Android locale',()=>{
  const at=new Date(2026,11,24,1,5).getTime()
  assert.equal(memoryTime(at,true,true),'2026年12月24日 01:05')
  assert.equal(memoryTime(at,true),'12月24日更新')
  assert.equal(memoryTime(at,false,true),'Dec 24, 2026 · 01:05')
  assert.equal(memoryTime(at,false),'Updated Dec 24')
  assert.equal(memoryTime(new Date(2026,0,2,23,59).getTime(),true,true),'2026年1月2日 23:59')
  for(const invalid of [0,undefined,NaN,-1,Infinity,Number.MAX_VALUE])assert.equal(memoryTime(invalid,true,true),undefined)
})
test('pause and resume describe device scope and the effect of per-group habit settings',()=>{
  const pause=memorySwitch(true,t)
  assert.match(pause.title,/所有组/)
  assert.match(pause.message,/本机所有组.*新习惯学习.*手动使用已有技能/)
  assert.equal(pause.label,'暂停')
  assert.match(memorySwitch(false,t).message,/记住常用步骤/)
  assert.match(memorySwitch(true,en).message,/All groups on this device.*new habits.*manually/)
  assert.match(memorySwitch(false,en).message,/Remember common steps/)
})
test('show a proposal without writing the source, including regroup, merge and forget',()=>{
  const original=facts(book,t)
  const before=JSON.stringify(original)
  const group:Proposal={op:'organize',groups:{n1:'项目',n2:'项目',n3:'学习'}}
  assert.deepEqual(proposedRows(group,original,t),['项目 · 手机系统、工作环境','学习 · 旧记录'])
  assert.deepEqual(affected({op:'forget',id:'n1'}),['n1'])
  assert.deepEqual(affected({op:'merge',title:'项目',body:'测试',topic:'工作',ids:['n1','n2']}),['n1','n2'])
  assert.equal(JSON.stringify(original),before)
})
test('memory details display the entire saved entry without inventing a source chat',()=>{
  const body='A long note with a line break.\n'+'details '.repeat(17)
  const current={...book,notes:[{id:'note-x',title:'About the build',body,at:1711459911111,topic:'Project'}]}
  const original=JSON.stringify(current)
  const rows=facts(current,en)
  const view=memoryDetail(current,rows,'note-x',en)
  assert.equal(view?.body,body)
  assert.equal(view?.title,'About the build')
  assert.equal(view?.fact?.topic,'Project')
  assert.equal(view?.updated,1711459911111)
  assert.match(view?.source||'',/No source chat is linked/)
  assert.match(view?.usage||'',/related questions/)
  assert.match(view?.storage||'',/online model/)
  assert.equal(JSON.stringify(current),original)
  assert.equal(memoryDetail({...current,unavailable:true},rows,'note-x',en),undefined)
  assert.equal(memoryDetail(current,[],'note-x',en),undefined)
})
test('confirmed and suggested preferences have different scopes and expiry information',()=>{
  const rows=facts(book,t)
  const explicit=memoryDetail(book,rows,'compare',t)
  const tentative=memoryDetail(book,rows,'steps',t)
  assert.equal(explicit?.body,'对比用列表')
  assert.match(explicit?.storage||'',/365 天/)
  assert.match(explicit?.usage||'',/当次/)
  assert.equal(explicit?.updated,undefined)
  assert.match(tentative?.source||'',/尚未确认/)
  assert.match(tentative?.storage||'',/30 天/)
  assert.equal(memoryDetail(book,facts(book,en),'steps',en)?.body,'Number each step')
})
test('previous choices show only the aggregate count and local behavior',()=>{
  const rows=facts(book,en)
  const view=memoryDetail(book,rows,'friends',en)
  assert.match(view?.body||'',/3 saved choices/)
  assert.match(view?.storage||'',/this device for 45 days/)
  assert.doesNotMatch(JSON.stringify(view),/Kotlin|Android|note-x/)
  assert.equal(view?.fact,undefined)
  assert.equal(view?.updated,undefined)
  assert.equal(memoryDetail({...book,friends:0},rows,'friends',en),undefined)
  assert.match(memoryDetail({...book,friends:1},rows,'friends',en)?.body||'',/one saved choice/)
  assert.match(memoryDetail(book,rows,'friends',t)?.body||'',/3 条选择记录/)
})
test('forget prompts have a separate explicit target and cannot turn a missing row into a bulk removal',()=>{
  const rows=facts(book,t)
  const previous=JSON.stringify(book)
  for(const id of ['n2','compare','steps']){
    const confirmation=forgetRequest(book,rows,id,t)
    assert.equal(confirmation?.item,'edit')
    assert.deepEqual(confirmation?.change,{op:'forget',id})
    assert.ok(confirmation?.title.includes(rows.find(item=>item.id===id)!.title))
  }
  const choices=forgetRequest(book,rows,'friends',en)
  assert.equal(choices?.item,'friends')
  assert.equal(choices?.change,undefined)
  assert.match(choices?.title||'',/all previous choices/)
  assert.equal(forgetRequest(book,rows,'all',t)?.item,'all')
  assert.equal(forgetRequest(book,rows,'missing',t),undefined)
  assert.equal(forgetRequest({...book,friends:0},rows,'friends',en),undefined)
  assert.equal(forgetRequest({...book,unavailable:true},rows,'n2',t),undefined)
  assert.equal(JSON.stringify(book),previous)
})

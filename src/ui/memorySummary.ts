import type { PhoneView } from '../../modules/kivio-agent'

export type Book = NonNullable<PhoneView['recall']>
type Translate = (zh:string,en:string)=>string
export type Fact={ id:string; title:string; body:string; topic:string; at:number; preference?:string; tentative?:boolean }
export type Topic={ title:string; records: Fact[] }
export type MemoryDetail={
  title:string; body:string; source:string; usage:string; storage:string
  updated?:number; fact?:Fact
}
export type Proposal=
  | {op:'update'|'merge'|'add'; topic:string; title:string; body:string; ids:string[]}
  | {op:'prefer';key:string;value:string}
  | {op:'forget';id:string}
  | {op:'organize';groups:Record<string,string>}
export type Review={op:'answer'|'clarify';text:string;ids:string[]} | Proposal

const labels: Record<string,[string,string]> = {
  brief:['简短回答','Brief replies'], detail:['详细回答','Detailed replies'],
  zh:['中文回答','Reply in Chinese'], en:['英文回答','Reply in English'], auto:['跟随提问语言','Match the question’s language'],
  table:['对比用表格','Compare in tables'], 'compare.list':['对比用列表','Compare in lists'],
  'steps.list':['步骤分点列出','Number each step'], prose:['用段落解释步骤','Explain steps in paragraphs'],
  metric:['公制单位','Metric units'], imperial:['英制单位','Imperial units'],
  first:['先给代码','Show code first'], explain:['代码附解释','Explain code'],
  direct:['直说结论','Lead with the conclusion'], warm:['亲切语气','Warm tone'],
}

export const choices:Record<string,string[]>={
  lang:['zh','en','auto'],length:['brief','detail'],tone:['direct','warm'],
  steps:['list','prose'],compare:['table','list'],code:['first','explain'],units:['metric','imperial'],
}

export function preference(key:string,value:string,t:Translate){
  const pair=labels[key+'.'+value] || labels[value]
  return pair?t(...pair):value
}

export function facts(memory:Book,t:Translate):Fact[]{
  const styles=memory.items.map(({key,value,explicit,at})=>{
    const label=preference(key,value,t)
    return {id:key,title:label,body:label,at:at||0,preference:value,tentative:!explicit,
      topic:explicit?t('回答偏好','Response preferences'):t('可能的偏好','Suggested preferences')}
  })
  return [...styles,...(memory.notes||[]).map(r=>({...r,topic:r.topic?.trim() || t('关于我','About me')}))]
}

// A view is always resolved against the current book. Native exposes only
// the count of past choice markers, never identities or search text.
export function memoryDetail(memory:Book,records:Fact[],id:string,t:Translate):MemoryDetail|undefined{
  if(memory.unavailable)return
  if(id==='friends'){
    const n=memory.friends
    if(n<=0)return
    return {
      title:t('历史选择','Previous choices'),
      body:t('本组有 '+n+' 条选择记录。这里仅能显示数量。',
        n===1?'This group has one saved choice. Only the count is available.':
          'This group has '+n+' saved choices. Only the count is available.'),
      source:t('你在查找时核对过的选项','Options you verified in earlier searches'),
      usage:t('下次出现相同的查找请求和候选项时，帮助识别之前选过的对象。',
        'When the same search and options appear again, Kivio can suggest your earlier choice.'),
      storage:t('匹配标记仅保存在本机，45 天后过期。不会保存姓名、搜索词或消息原文。',
        'Matching markers stay on this device for 45 days. Names, search terms and message text are never saved here.'),
    }
  }
  const fact=records.find(item=>item.id===id)
  if(!fact)return
  const pref=!!fact.preference
  const suggested=pref&&fact.tentative
  const retention=suggested?t('保留 30 天。','Kept for 30 days.'):pref?t('保留 365 天。','Kept for 365 days.'):''
  return {
    fact,title:fact.title,body:fact.body,
    source:suggested?t('从对话中推测的偏好，尚未确认','Suggested by a conversation and still unconfirmed'):
      pref?t('你明确表达或设置的偏好','A preference you stated or set'):
      t('本组保存的笔记，没有关联的对话记录','A saved note in this group. No source chat is linked.'),
    usage:suggested?t('与问题相关时可以作为参考。编辑并保存后，它会成为明确偏好。',
        'Kivio may consider it for related questions. Editing and saving confirms the preference.'):
      pref?t('回答相关问题时调整表达方式。你当次提出的要求优先。',
        'Guides the style of relevant replies. Your current request takes priority.'):
      t('提出相关问题时，Kivio 可以检索这条笔记，补充回答所需的背景。',
        'Kivio can retrieve this note for context when answering related questions.'),
    storage:[t('加密保存在本机。','Stored encrypted on this device.'),retention,
      t('使用在线模型时，相关内容可能提供给该模型。','Relevant content may be shared with the online model you use.')
    ].filter(Boolean).join(t('',' ')),
    updated:fact.at>0&&Number.isFinite(new Date(fact.at).getTime())?fact.at:undefined,
  }
}

/** Resolve a destructive request separately from opening its preview. */
export function forgetRequest(memory:Book,records:Fact[],id:string,t:Translate){
  if(id==='all')return {
    title:t('清除本组记忆？','Clear this group?'),
    message:t('将删除本组的笔记、回答偏好和历史选择。手写偏好、对话和技能会保留。',
      'This removes notes, response preferences and previous choices in this group. Shared notes, chats and skills stay intact.'),
    item:'all',change:undefined,
  }
  const detail=memoryDetail(memory,records,id,t)
  if(!detail)return
  if(!detail.fact)return {
    title:t('忘记本组的全部历史选择？','Forget all previous choices in this group?'),
    message:t('将删除本组的 '+memory.friends+' 条本机匹配标记。笔记、偏好和对话会保留。',
      'This removes all saved choice markers for this group from this device. Notes, preferences and chats stay intact.'),
    item:'friends',change:undefined,
  }
  return {
    title:t('忘记「'+detail.title+'」？','Forget “'+detail.title+'”?'),
    message:t('仅删除本组的这一条记忆，保留原对话。','Only this memory will be removed from the group. The original chat stays intact.'),
    item:'edit',change:{op:'forget' as const,id},
  }
}

export function topics(records:Fact[],search:string):Topic[]{
  const needle=search.trim().toLowerCase()
  const grouped=new Map<string,Fact[]>()
  for(const item of records){
    if(needle && ![item.title,item.topic,item.body].some(s=>s.toLowerCase().includes(needle)))continue
    // Labels cannot merge a cloud note into a typed preference. Only the
    // presentation is grouped, so every fact keeps its own revision and ID.
    const key=(item.preference?'pref:':'note:')+item.topic.normalize('NFKC').toLowerCase()
    const group=grouped.get(key) || []
    group.push(item)
    grouped.set(key,group)
  }
  return [...grouped.values()].map(records=>({title:records[0].topic,records}))
}

// Compact previews keep the IDs and titles, even when two notes have the
// same text. A search must never hide a matching row behind another tap.
export function topicPreview(group:Topic,expanded:boolean,search=''){
  const rows=expanded||search.trim()?group.records:group.records.slice(0,3)
  return {rows,remaining:group.records.length-rows.length}
}

// Android may ignore the requested locale for Date.toLocaleString. Use
// local clock fields and the same language as the rest of the app.
export function memoryTime(at:number|undefined,zh:boolean,detail=false){
  if(!at||at<0)return
  const date=new Date(at)
  if(!Number.isFinite(date.getTime()))return
  const month=date.getMonth()
  const day=date.getDate()
  const localized=zh?(month+1)+'月'+day+'日':
    ['Jan','Feb','Mar','Apr','May','Jun','Jul','Aug','Sep','Oct','Nov','Dec'][month]+' '+day
  if(!detail)return zh?localized+'更新':'Updated '+localized
  const year=date.getFullYear()
  const time=String(date.getHours()).padStart(2,'0')+':'+String(date.getMinutes()).padStart(2,'0')
  return zh?year+'年'+localized+' '+time:localized+', '+year+' · '+time
}

// The native switch belongs to the installation. It is not a per-book edit.
export function memorySwitch(enabled:boolean,t:Translate){
  return enabled?{
    title:t('暂停所有组的自动记忆？','Pause automatic memory for all groups?'),
    message:t('本机所有组都会暂停自动记忆和新习惯学习。已保存的记忆会保留，你仍可手动使用已有技能。',
      'All groups on this device will stop using automatic memory and learning new habits. Saved memories will stay, and you can still use existing skills manually.'),
    label:t('暂停','Pause'),
  }:{
    title:t('恢复所有组的自动记忆？','Resume automatic memory for all groups?'),
    message:t('本机所有组都会恢复自动记忆。已开启“记住常用步骤”的组也会恢复学习新习惯。',
      'All groups on this device will resume automatic memory. Groups with “Remember common steps” enabled will also resume learning new habits.'),
    label:t('恢复','Resume'),
  }
}

export function affected(change:Review){
  if(change.op==='prefer')return [change.key]
  if(change.op==='forget')return [change.id]
  if(change.op==='organize')return Object.keys(change.groups)
  return change.ids
}

export function proposedRows(change:Proposal,original:Fact[],t:Translate){
  if(change.op==='forget')return []
  if(change.op==='prefer')return [preference(change.key,change.value,t)]
  if(change.op==='organize'){
    const order=original.filter(row=>change.groups[row.id]).map(row=>({...row,topic:change.groups[row.id]}))
    return topics(order,'').map(group=>group.title+' · '+group.records.map(row=>row.title).join(t('、',', ')))
  }
  return [change.topic, change.body].filter(Boolean)
}

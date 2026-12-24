import { corners } from './corners'
import React, {useEffect, useMemo, useRef, useState} from 'react'
import { ActivityIndicator, Animated, Easing, Keyboard, ScrollView, StyleSheet, Text, TextInput, View } from 'react-native'
import {
  ArrowUp, Check, ChevronDown, ChevronRight, ChevronUp, Ellipsis, FolderTree, MessageSquare,
  NotebookPen, Pause, Pencil, Play, Plus, Search, Trash2, X,
} from 'lucide-react-native'
import type { PhoneView } from '../../modules/kivio-agent'
import { Button, Field, useKit } from './kit'
import { Group, Icon, Item, row, Top, useColors } from './phoneKit'
import { ReturnList } from './phoneForms'
import { animateLayout } from './gestures'
import { ActionMenu, MotionPress as Press } from './phoneMotion'
import {
  affected, choices, facts, forgetRequest, memoryDetail, memorySwitch, memoryTime, preference,
  proposedRows, topicPreview, topics, type Book, type Fact, type Proposal, type Review,
} from './memorySummary'
import { assignmentValue, phoneModels } from './modelRoles'
import { usePrompt } from './prompts'
import { modelIssue } from './modelIssue'

type Props={
  state:PhoneView
  back:React.RefObject<(()=>boolean)|null>
  exit:()=>void
  review:(payload:string)=>Promise<string>
  save:(key:'recall'|'mergeMemory',body:string)=>Promise<void>
  reload:()=>Promise<void>
}

type Edit={source?:Fact;shared?:boolean;title:string;body:string;topic:string;value?:string}
const column={width:'100%',maxWidth:684,alignSelf:'center',paddingHorizontal:20} as const

function Reveal({children}:{children:React.ReactNode}){
  const {reduceMotion}=useKit()
  const [p]=useState(()=>new Animated.Value(reduceMotion?1:0))
  useEffect(()=>{
    const motion=Animated.timing(p,{toValue:1,duration:reduceMotion?0:185,easing:Easing.out(Easing.cubic),useNativeDriver:true})
    motion.start()
    return ()=>motion.stop()
  },[p,reduceMotion])
  return <Animated.View style={{opacity:p,transform:[{translateY:p.interpolate({inputRange:[0,1],outputRange:[5,0]})}]}}>{children}</Animated.View>
}

export function PhoneRecall(props:Props){
  const {t}=useKit()
  const memory=props.state.recall
  if(!memory)return <Top title={t('记忆摘要','Memory summary')} back={props.exit}/>
  return <MemoryPage key={memory.scope} {...props} memory={memory}/>
}

function MemoryPage({state,memory,back,exit,save,reload,review}:Props & {memory:Book}){
  const c=useColors()
  const {t,zh,reduceMotion}=useKit()
  const ask=usePrompt()
  const list=useRef<React.ComponentRef<typeof ScrollView>>(null)
  const position=useRef(0)
  const field=useRef<React.ComponentRef<typeof TextInput>>(null)
  const {scope,generation,enabled,unavailable,friends}=memory
  const {memory:shared=''}=state.prefs
  const records=useMemo(()=>facts(memory,t),[memory,t])
  const [fold,setFold]=useState<string>()
  const [search,filter]=useState<string>()
  const groups=useMemo(()=>topics(records,search||''),[records,search])
  const [detailId,inspect]=useState<string>()
  const detail=detailId?memoryDetail(memory,records,detailId,t):undefined
  const [edit,setEdit]=useState<Edit>()
  const [original,begin]=useState<Edit>()
  const started=useRef(generation)
  const [question,type]=useState('')
  const [focus,select]=useState<Fact>()
  const [notice,say]=useState('')
  const [result,show]=useState<{review:Review;question:string;revision:number}>()
  const [reviewing,wait]=useState(false)
  const [writing,busy]=useState(false)
  const lock=useRef(false)
  const request=useRef(0)
  // Hardware Enter and the IME may both submit before React applies wait().
  const inFlight=useRef(false)
  const revision=useRef(generation)
  revision.current=generation
  const active=useRef(true)
  const person=state.bots[state.bot]?.name || 'Kivio'
  const group=state.groups.find(x=>x.id===memory.project)
  const model=state.profiles.find(p=>p.id===state.profile)?.model
  const context=person+' · '+(group?.name||(memory.project?t('当前分组','Current group'):t('未分组','Ungrouped')))
  const scopeHint=!memory.project
    ? t('本组记忆仅用于当前模型和助手在未分组对话中的回答。',
      'These memories help this model and assistant answer questions in ungrouped chats only.')
    : group?.kind==='set'
      ? t('本组记忆仅用于当前模型和助手在这个集中的回答。',
        'These memories help this model and assistant answer questions in this collection only.')
      : t('本组记忆仅用于当前模型和助手在这个项目中的回答。',
        'These memories help this model and assistant answer questions in this project only.')
  const paused=t('本机所有组已暂停自动记忆和新习惯学习。已有技能仍可手动使用。',
    'Automatic memory and learning new habits are paused for all groups on this device. Existing skills can still be used manually.')
  const display=result?.revision===generation?result.review:undefined
  const updated=memoryTime(Math.max(0,...records.map(x=>x.at)),zh)
  const light=assignmentValue(phoneModels(state),'light')
  const local=!light.item
  const reviewMode=light.item?t('智能整理使用轻量模型','Memory review uses the light model')+' · '+light.item.model:
    light.mode==='off'?t('轻量模型已停用，可手动管理记忆。','The light model is off. Manage memories manually.'):
      t('轻量模型不可用，可手动管理记忆。','The light model is unavailable. Manage memories manually.')
  const changed=t('记忆已更新，请重新查看。','Memory changed. Review it again.')
  const top=()=>{position.current=0;requestAnimationFrame(()=>list.current?.scrollTo({y:0,animated:false}))}
  const clear=()=>{request.current++;wait(false);show(undefined);say('')}
  const open=(entry?:Edit)=>{clear();started.current=generation;begin(entry);setEdit(entry);Keyboard.dismiss()}
  const preview=(id:string)=>{
    if(lock.current||reviewing)return
    Keyboard.dismiss()
    say('')
    inspect(id)
  }
  const leave=()=>{
    if(writing)return true
    if(edit){
      if(JSON.stringify(edit)===JSON.stringify(original))open()
      else ask(t('放弃修改？','Discard changes?'),'',[
        {text:t('继续编辑','Keep editing'),style:'cancel'},
        {text:t('放弃','Discard'),style:'destructive',onPress:()=>open()},
      ])
      return true
    }
    if(detailId){inspect(undefined);say('');return true}
    if(reviewing||display||notice){clear();return true}
    if(focus){select(undefined);return true}
    if(search!==undefined){filter(undefined);return true}
    if(fold){setFold(undefined);return true}
    return false
  }
  useEffect(()=>{back.current=leave;return()=>{back.current=null}})
  useEffect(()=>{active.current=true;return()=>{request.current++;active.current=false}},[])
  useEffect(()=>{
    if(result&&result.revision!==generation){show(undefined);say(changed)}
    if(focus&&!records.some(r=>r.id===focus.id))select(undefined)
  },[generation,records,focus,result,changed])
  useEffect(()=>{
    if(detailId&&!detail){inspect(undefined);say(changed)}
  },[detailId,detail,changed])

  async function write(item:string,change?:Proposal,value?:boolean,global?:string){
    if(lock.current)return
    if(edit&&!edit.shared&&started.current!==generation){say(changed);return}
    lock.current=true
    busy(true)
    clear()
    try{
      if(global!==undefined)await save('mergeMemory',JSON.stringify({previous:original?.body||'',next:global}))
      else await save('recall',JSON.stringify({scope,generation,item,change,value}))
      if(!active.current)return
      Keyboard.dismiss()
      setEdit(undefined);begin(undefined);inspect(undefined);select(undefined);setFold(undefined);filter(undefined)
      if(change)type('')
      say(item==='all'?t('已清除本组记忆','Group cleared'):item==='enabled'?
        value?t('已为所有组恢复自动记忆','Automatic memory resumed for all groups'):'':
        item==='friends'||change?.op==='forget'?t('已忘记','Forgotten'):t('记忆已更新','Memory updated'))
      top()
    }catch{
      if(!active.current)return
      say(t('未保存。请检查重复标题、敏感信息或已变更的记录。','Not saved. Check for duplicates, private details or a changed record.'))
      await reload().catch(()=>{})
    }finally{lock.current=false;if(active.current)busy(false)}
  }
  const forget=(id:string)=>{
    if(lock.current)return
    const action=forgetRequest(memory,records,id,t)
    if(!action){say(changed);return}
    ask(action.title,action.message,[
      {text:t('取消','Cancel'),style:'cancel'},
      {text:t('忘记','Forget'),style:'destructive',onPress:()=>{
        if(!active.current)return
        if(revision.current!==generation){say(changed);return}
        void write(action.item,action.change)
      }},
    ])
  }
  const toggleMemory=()=>{
    if(lock.current||reviewing)return
    const prompt=memorySwitch(enabled,t)
    ask(prompt.title,prompt.message,[
      {text:t('取消','Cancel'),style:'cancel'},
      {text:prompt.label,onPress:()=>{
        if(!active.current||lock.current)return
        if(revision.current!==generation){say(changed);return}
        void write('enabled',undefined,!enabled)
      }},
    ])
  }

  async function send(organize=false){
    const q=organize?'':question.trim()
    if(local || reviewing || inFlight.current || lock.current || (!q&&!organize))return
    inFlight.current=true
    const n=++request.current
    Keyboard.dismiss()
    wait(true);say('');show(undefined);filter(undefined);top()
    try{
      const raw=await review(JSON.stringify({scope,generation,mode:organize?'organize':'ask',en:!zh,
        question:q,focus:organize?'':focus?.id}))
      if(!active.current||request.current!==n)return
      if(generation!==revision.current){say(changed);return}
      const answer=JSON.parse(raw) as Review | {error:string}
      if('error' in answer){
        if(answer.error==='busy'){
          say(t('正在处理上一条记忆，请稍后再试。','Still reviewing the last request. Try again shortly.'))
          return
        }
        if(answer.error==='stale'){say(changed);void reload().catch(()=>{});return}
        const issue = modelIssue(answer.error)
        if (issue) {
          say(issue.label(t) + t('记忆未更改。',' Memory unchanged.'))
          return
        }
        if(answer.error==='offline'){
          say(t('当前模型不可用，仍然可以搜索和手动修改。','Model unavailable. You can still search and edit locally.'))
          return
        }
        if(answer.error==='invalid'){
          say(t('没有可用的修改建议。可以换个说法，或点开主题直接编辑。','No usable change. Try rephrasing or edit a topic directly.'))
          return
        }
        throw new Error()
      }
      if(!answer.op)throw new Error()
      show({review:answer,question:q||t('整理主题','Group by topic'),revision:generation})
      if(!organize)type('')
    }catch{
      if(active.current&&request.current===n)say(t('暂时无法提问，记忆未更改。','Couldn’t ask right now. Nothing changed.'))
    }finally{
      inFlight.current=false
      if(active.current&&request.current===n)wait(false)
    }
  }

  const tools=t('管理记忆','Manage memory')
  const empty=records.length===0&&!friends
  const muted={color:c.sub,fontSize:14,lineHeight:21}
  const header={color:c.text,fontWeight:'600' as const,fontSize:18,lineHeight:26}
  const text={color:c.text,fontSize:16,lineHeight:26}
  const hint=(message:string)=><Text accessibilityLiveRegion="polite" style={[muted,{paddingVertical:8}]}>{message}</Text>
  const editor=(r:Fact)=>open({source:r,title:r.title,body:r.body,topic:r.topic,value:r.preference})
  const newFact=(topic='')=>open({title:'',body:'',topic})
  const recall=(r:Fact)=>{
    clear();inspect(undefined);filter(undefined);select(r)
    requestAnimationFrame(()=>field.current?.focus())
  }
  const find=t('搜索记忆','Search memory')
  const add=t('添加记忆','Add a memory')
  const sharedTitle=t('手写偏好','Shared notes')
  const remove=t('忘记','Forget')
  const cancel=t('取消','Cancel')
  const organize=t('整理主题','Group by topic')
  const answer=t('提问或更新','Ask or update')
  const details=t('记忆详情','Memory details')
  const openDetails=t('查看完整记忆和用途','View the full memory and how it is used')
  const searchButton=()=>{filter('');clear();select(undefined);top()}
  const editBody=(r:Edit)=>{
    const original=r.source
    const style=original?.preference&&original.id
    const invalid=r.shared?false:style?!r.value:!r.title.trim()||r.body.trim().length<2
    return <ScrollView style={{flex:1}} keyboardShouldPersistTaps="handled"
      contentContainerStyle={[column,{gap:16,paddingTop:12,paddingBottom:24}]}>
      {r.shared?<>{hint(t('由你维护，普通对话模型共享。','Written by you and shared with your chat models.'))}
        <Field value={r.body} onChangeText={body=>setEdit({...r,body})} multiline maxLength={12000}
          textAlignVertical="top" autoFocus placeholder={t('你希望助手了解什么？','What should the assistant know?')}
          style={{minHeight:144,maxHeight:280}}/></>:style?
        <Group>{choices[style]?.map(v=><Item key={v} title={preference(style,v,t)} onPress={()=>setEdit({...r,value:v})}
          right={r.value===v?<Check color={c.blue} size={18}/>:<View/>}/>)}</Group>:
        <>
          <Field label={t('主题','Topic')} maxLength={24} value={r.topic} placeholder={t('关于我','About me')}
            onChangeText={topic=>setEdit({...r,topic})}/>
          <Field label={t('标题','Title')} maxLength={24} value={r.title} autoFocus={!r.title}
            onChangeText={title=>setEdit({...r,title})}/>
          <Field label={t('内容','Details')} multiline maxLength={180} value={r.body} autoFocus={!!r.title}
            textAlignVertical="top" style={{minHeight:110,maxHeight:180}}
            onChangeText={body=>setEdit({...r,body})}/>
        </>}
      {!!notice&&hint(notice)}
      <Button label={t('保存','Save')} busy={writing} disabled={invalid||writing} onPress={()=>{
        if(r.shared)void write('shared',undefined,undefined,r.body.trim())
        else if(style&&r.value)void write('edit',{op:'prefer',key:style,value:r.value})
        else void write('edit',{op:original?'update':'add',topic:r.topic.trim(),title:r.title.trim(),body:r.body.trim(),
          ids:original?[original.id]:[]})
      }}/>
      {original&&<Button label={remove} variant="danger" icon={Trash2} disabled={writing}
        onPress={()=>forget(original.id)}/>}
    </ScrollView>
  }
  const reviewBody=(r:Review)=>{
    const ids=affected(r)
    const before=ids.map(id=>records.find(row=>row.id===id)).filter((item):item is Fact=>!!item)
    const title='text' in r?r.text:r.op==='forget'?t('忘记这条记忆？','Forget this memory?'):
      r.op==='organize'?t('建议的主题','Suggested topics'):
      r.op==='merge'?t('合并记忆','Merge memories'):before.length?t('建议修改','Suggested update'):t('新增记忆','New memory')
    return <Reveal>
      <View style={{borderRadius:corners.card,padding:16,gap:10,backgroundColor:c.surface}}>
        <View style={row}>
          <Text numberOfLines={2} style={[muted,{flex:1}]}>{result?.question}</Text>
          <Icon icon={X} label={cancel} onPress={clear}/>
        </View>
        <Text selectable accessibilityLiveRegion="polite" style={'text' in r?text:header}>{title}</Text>
        {'text' in r? before.map(x=><Press key={x.id} accessibilityRole="button" accessibilityHint={openDetails}
          style={[row,{gap:6,minHeight:44}]} onPress={()=>preview(x.id)}>
          <Text numberOfLines={2} style={[muted,{flexShrink:1}]}>{x.topic} · {x.title}</Text>
          <ChevronRight size={16} color={c.sub}/>
        </Press>):<>
          {r.op!=='organize'&&before.map(x=><Text key={x.id} style={[text,{color:r.op==='forget'?c.text:c.sub}]}>{x.body}</Text>)}
          {'title' in r&&<Text style={muted}>{[r.topic,r.title].filter(Boolean).join(' · ')}</Text>}
          {proposedRows(r,records,t).slice('topic' in r&&r.topic?1:0).map((part,i)=>
            <Text key={i} selectable style={text}>{part}</Text>)}
          <View style={[row,{gap:10,marginTop:4}]}>
            <View style={{flex:1}}><Button label={cancel} variant="secondary"
              onPress={()=>{clear();if(r.op!=='organize')type(result?.question||'')}}/></View>
            <View style={{flex:1.25}}><Button label={r.op==='forget'?remove:r.op==='organize'?t('确认分组','Group'):t('更新记忆','Save')}
              variant={r.op==='forget'?'danger':'primary'} disabled={writing}
              onPress={()=>r.op==='forget'?forget(r.id):void write('edit',r)}/></View>
          </View>
        </>}
      </View>
    </Reveal>
  }

  const detailBody=()=>{
    if(!detail)return null
    const current=detail.fact
    const when=memoryTime(detail.updated,zh,true)
    const meta=[
      [t('适用范围','Applies to'),[context,model].filter(Boolean).join(' · ')],
      [t('来源','Source'),detail.source],
      [t('何时使用','When it is used'),detail.usage],
      [t('存储与使用','Storage and privacy'),detail.storage],
      [t('更新时间','Last updated'),when],
    ]
    return <ScrollView key="memory-detail" style={{flex:1}}
      contentContainerStyle={[column,{paddingTop:10,paddingBottom:28,gap:14}]}>
      <Reveal>
        <View style={{gap:8,paddingHorizontal:2,paddingBottom:10}}>
          {!!current&&<Text style={muted}>{current.topic}</Text>}
          <Text accessibilityRole="header" selectable style={{...header,fontSize:22,lineHeight:30}}>{detail.title}</Text>
          {detail.title!==detail.body&&<Text selectable style={text}>{detail.body}</Text>}
          {!enabled&&<Text style={{...muted,color:c.blue}}>{paused}</Text>}
        </View>
        <View style={{borderRadius:corners.card,borderCurve:'continuous',paddingHorizontal:16,backgroundColor:c.surface}}>
          {meta.map(([label,body],index)=>!!body&&<View key={label}
            style={{gap:4,paddingVertical:12,borderTopWidth:index===0?0:0.5,borderTopColor:c.line}}>
            <Text style={muted}>{label}</Text>
            <Text selectable style={{...text,fontSize:15,lineHeight:23}}>{body}</Text>
          </View>)}
        </View>
      </Reveal>
      {!!notice&&hint(notice)}
      {current&&<View style={{gap:9}}>
        <Button label={t('编辑记忆','Edit memory')} icon={Pencil} variant="secondary" disabled={writing}
          onPress={()=>editor(current)}/>
        {!local&&<Button label={answer} icon={MessageSquare} variant="secondary" disabled={writing}
          onPress={()=>recall(current)}/>}
      </View>}
      <Button label={current?t('忘记这条记忆','Forget this memory'):t('忘记本组历史选择','Forget previous choices')}
        variant="danger" icon={Trash2} busy={writing} onPress={()=>forget(current?.id??'friends')}/>
    </ScrollView>
  }
  return <>
    <Top title={edit?edit.shared?sharedTitle:edit.source?t('编辑记忆','Edit memory'):add:detail?details:t('记忆摘要','Memory summary')}
      back={exit} right={!edit&&!detail?<View style={row}>
        {!!records.length&&<Icon icon={Search} label={find} onPress={searchButton} circle/>}
        <ActionMenu icon={Ellipsis} label={tools} size={43} glyphSize={21} nearKeyboard actions={[
          !unavailable&&{icon:Plus,label:add,run:()=>newFact()},
          !unavailable&&!!memory.notes?.length&&!local&&{icon:FolderTree,label:organize,disabled:reviewing,run:()=>void send(true)},
          {icon:NotebookPen,label:sharedTitle,run:()=>open({title:'',topic:'',shared:true,body:shared})},
          {icon:enabled?Pause:Play,label:enabled?t('暂停自动记忆','Pause memory'):t('恢复自动记忆','Resume memory'),
            detail:t('本机所有组 · 含新习惯学习','All groups on this device, including habit learning'),
            run:toggleMemory,disabled:writing||reviewing,divider:true},
          (!empty||!!unavailable)&&{icon:Trash2,danger:true,label:t('清除本组记忆','Clear this group'),run:()=>forget('all')},
        ]}/>
      </View>:undefined}/>
    {edit?editBody(edit):detail?detailBody():<>
      {search!==undefined&&<View style={[column,{paddingVertical:7}]}>
        <View style={[row,{backgroundColor:c.surface,borderRadius:corners.field,paddingLeft:14}]}>
          <Search size={18} color={c.sub}/>
          <TextInput autoFocus value={search} onChangeText={filter} placeholder={find} placeholderTextColor={c.mute}
            accessibilityLabel={find} style={{color:c.text,flex:1,paddingHorizontal:10,minHeight:44,fontSize:16}}/>
          <Icon icon={X} label={cancel} onPress={()=>{filter(undefined);Keyboard.dismiss()}}/>
        </View>
      </View>}
      <ReturnList ref={list} position={position} style={{flex:1}} contentContainerStyle={[column,{paddingTop:8,paddingBottom:18,gap:12}]}
        keyboardShouldPersistTaps="handled" keyboardDismissMode="on-drag">
        <View style={{gap:4}}>
          <View style={[row,{minHeight:28,gap:10}]}>
            <Text style={[muted,{flex:1,fontWeight:'600',color:c.text}]}>{context}</Text>
            {!enabled?<Press onPress={toggleMemory} disabled={writing||reviewing}
              style={{minHeight:44,justifyContent:'center'}} accessibilityRole="button">
              <Text style={[muted,{color:c.blue}]}>{t('恢复所有组','Resume all groups')}</Text>
            </Press>:!!updated&&<Text style={muted}>{updated}</Text>}
          </View>
          <Text style={muted}>{scopeHint}</Text>
          {!enabled&&<Text accessibilityLiveRegion="polite" style={{...muted,color:c.blue}}>{paused}</Text>}
          <Text style={[muted,{fontSize:13,lineHeight:19}]}>{reviewMode}</Text>
        </View>
        {!!notice&&hint(notice)}
        {reviewing?<View style={[row,{gap:10,paddingLeft:6}]}>
          <ActivityIndicator size="small" color={c.blue}/>
          <Text style={[muted,{flex:1}]}>{t('正在查阅本组记忆','Reading this group')}</Text>
          <Icon icon={X} label={cancel} onPress={clear}/>
        </View>:!!display&&reviewBody(display)}
        {unavailable?hint(t('这组记忆暂时无法读取。原内容仍保留。','Memory unavailable. Your records are still stored.')):
          search&&groups.length===0?hint(t('没有匹配的记忆。','No matching memories.')):empty?
          <View style={{gap:12,paddingVertical:12}}>
            <Text style={header}>{t('希望我记住什么？','What should I remember?')}</Text>
            <Text style={text}>{t('可以告诉我你常用的设备、项目背景，或者希望我怎样回答。','Tell me about a device, a project or how you like your answers.')}</Text>
            {!local&&<Press style={[row,{gap:9,paddingVertical:12}]} accessibilityRole="button" onPress={()=>{
              type(t('以后做对比用表格。','Use tables for future comparisons.'));field.current?.focus()
            }}>
              <MessageSquare size={17} color={c.sub}/>
              <Text style={[text,{flex:1}]}>{t('以后做对比用表格','Use tables for comparisons')}</Text>
              <ChevronRight color={c.sub} size={16}/>
            </Press>}
            <Button variant="secondary" icon={Plus} label={add} onPress={()=>newFact()}/>
          </View>:groups.map(group=>{
            const id=group.records[0].id
            const expanded=fold===id
            const {rows,remaining}=topicPreview(group,expanded,search)
            const toggle=()=>{
              animateLayout(reduceMotion)
              setFold(expanded?undefined:id)
            }
            return <View key={id}>
              <Press accessibilityRole="button" accessibilityState={{expanded}} onPress={toggle}
                accessibilityHint={expanded?t('收起此主题的完整内容','Collapse this topic'):
                  t('展开全部内容和管理菜单','Show all entries and management menus')}
                style={[row,{gap:8,minHeight:44}]}>
                <Text style={[header,{flex:1}]}>{group.title}</Text>
                <Text style={[muted,{fontVariant:['tabular-nums']}]}>{group.records.length}</Text>
                {expanded?<ChevronUp size={17} color={c.sub}/>:<ChevronDown size={17} color={c.sub}/>}
              </Press>
              <View style={{backgroundColor:c.surface,borderRadius:corners.card,borderCurve:'continuous',
                paddingHorizontal:14}}>
                {rows.map((r,i)=>{
                  const title=!r.preference&&r.title!==r.body?r.title:''
                  return <View key={r.id} style={[row,{gap:6,borderTopWidth:i?StyleSheet.hairlineWidth:0,borderTopColor:c.line}]}>
                    <Press accessibilityRole="button" accessibilityHint={openDetails}
                      accessibilityLabel={title?title+' · '+r.body:r.body}
                      disabled={writing||reviewing} onPress={()=>preview(r.id)}
                      style={({pressed})=>[row,{flex:1,minHeight:48,paddingVertical:10,gap:8,opacity:pressed?0.65:1}]}>
                      <View style={{flex:1,gap:3}}>
                        {!!title&&<Text style={{...text,lineHeight:22,fontWeight:'600'}}>{title}</Text>}
                        <Text numberOfLines={expanded?undefined:2}
                          style={title?{...muted,fontSize:15,lineHeight:22}:text}>{r.body}</Text>
                      </View>
                      {!expanded&&<ChevronRight size={16} color={c.sub}/>}
                    </Press>
                    {expanded&&<ActionMenu label={t('管理','Manage')+' · '+r.title} icon={Ellipsis} nearKeyboard actions={[
                      {icon:Pencil,label:t('编辑','Edit'),run:()=>editor(r)},
                      !local&&{icon:MessageSquare,label:answer,run:()=>recall(r)},
                      {icon:Trash2,label:remove,danger:true,divider:true,run:()=>forget(r.id)},
                    ]}/>}
                  </View>
                })}
                {remaining>0&&<Press accessibilityRole="button" onPress={toggle}
                  style={[row,{gap:6,minHeight:44,borderTopWidth:StyleSheet.hairlineWidth,borderTopColor:c.line}]}>
                  <Text style={[muted,{flex:1,color:c.blue}]}>{t('再查看 '+remaining+' 条','Show '+remaining+' more')}</Text>
                  <ChevronDown size={16} color={c.blue}/>
                </Press>}
                {expanded&&!group.records[0].preference&&<Press accessibilityRole="button"
                  style={[row,{gap:6,minHeight:45,borderTopWidth:StyleSheet.hairlineWidth,borderTopColor:c.line}]}
                  onPress={()=>newFact(group.title)}>
                  <Plus size={17} color={c.blue}/><Text style={[muted,{color:c.blue}]}>{add}</Text>
                </Press>}
              </View>
            </View>
          })}
        {!!friends&&!search&&<View style={{marginTop:8,borderTopWidth:1,borderTopColor:c.line}}>
          <Item title={t('历史选择','Previous choices')+' · '+friends} icon={MessageSquare}
            sub={t('核对候选时在本机提示，45 天后过期','Local suggestions for matching options · 45 days')}
            disabled={writing||reviewing} onPress={()=>preview('friends')}/>
        </View>}
      </ReturnList>

      {search===undefined&&!unavailable&&<View style={[column,{paddingTop:8,paddingBottom:10,paddingHorizontal:15}]}>
        {focus&&<View style={[row,{paddingLeft:14}]}>
          <Text numberOfLines={1} style={[muted,{flex:1}]}>{focus.topic} · {focus.title}</Text>
          <Icon icon={X} label={cancel} onPress={()=>select(undefined)}/>
        </View>}
        <View style={[row,{gap:8,borderColor:c.line,borderWidth:1,borderRadius:corners.card,backgroundColor:c.surface,
          paddingVertical:6,paddingLeft:17,paddingRight:7,alignItems:'flex-end'}]}>
          <TextInput ref={field} style={{flex:1,color:c.text,fontSize:16,lineHeight:22,maxHeight:114,
              paddingVertical:9,paddingHorizontal:0,includeFontPadding:false}} multiline maxLength={480}
            placeholder={local?find:answer} placeholderTextColor={c.sub} accessibilityLabel={local?find:answer}
            value={question} onChangeText={type} editable={!writing&&!reviewing}
            submitBehavior="submit" returnKeyType={local?'search':'send'} onSubmitEditing={()=>{
              if(local){filter(question);type('');return}
              void send()
            }}/>
          <Icon icon={local?Search:ArrowUp} label={local?find:t('发送','Send')} circle width={40} size={21}
            disabled={!question.trim()||writing||reviewing}
            color={question.trim()?c.onAccent:c.sub} fill={question.trim()?c.blue:c.line} onPress={()=>{
              if(local){filter(question);type('');return}
              void send()
            }}/>
        </View>
      </View>}
    </>}
  </>
}

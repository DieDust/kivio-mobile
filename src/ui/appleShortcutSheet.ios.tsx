import React, {useState} from 'react'
import { Linking, Text, TextInput, View } from 'react-native'
import { randomUUID } from 'expo-crypto'
import { ArrowUpRight, Plus, WandSparkles } from 'lucide-react-native'
import { Button, Row, Sheet, Toggle, useKit } from './kit'
import { corners } from './corners'
import { maxShortcuts, shortcutList, type ShortcutBinding, validShortcut } from './appleShortcut'
import type { ApplePrefs } from './applePreferences'
import { usePrompt } from './prompts'

type Props = {
  prefs: ApplePrefs
  save: (change: (prefs: ApplePrefs) => ApplePrefs) => Promise<boolean>
  close: () => void
}

export function ShortcutSheet({prefs,save,close}:Props) {
  const {c,t,notice}=useKit()
  const ask=usePrompt()
  const [edit,select]=useState<ShortcutBinding>()
  const [working,busy]=useState(false)
  const items=shortcutList(prefs.shortcuts)
  const creating=edit?.id===''
  const exit=()=>{ if(!working) edit ? select(undefined) : close() }
  const title=t('快捷指令','Shortcuts')
  async function change(remove=false){
    if(working || !edit)return
    const next={...edit,id:randomUUID(),name:edit.name.trim(),purpose:edit.purpose.trim()}
    if(!remove && !validShortcut(next))return notice(t('请填写快捷指令的完整名称。','Enter the exact shortcut name.'))
    if(!remove && items.some(s=>s.id!==edit.id && s.name.toLowerCase()===next.name.toLowerCase()))
      return notice(t('这个指令已添加。','This shortcut is already connected.'))
    if(!remove && items.some(x=>x.id===edit.id && x.name===next.name &&
        x.purpose===next.purpose && x.input===next.input))return select(undefined)
    busy(true)
    try {
      if(await save(previous=>{
        const all=shortcutList(previous.shortcuts)
        if(creating ? all.length>=maxShortcuts : !all.some(v=>v.id===edit.id))return previous
        // Replacing a binding invalidates old unexecuted cards.
        return {...previous,shortcuts:remove?all.filter(v=>v.id!==edit.id)
          :creating?[...all,next]:all.map(v=>v.id===edit.id?next:v)}
      }))select(undefined)
    } finally{busy(false)}
  }
  const field={paddingHorizontal:15,paddingVertical:13,fontSize:16,color:c.text,
    backgroundColor:c.soft,borderRadius:corners.field}
  return <Sheet title={edit?(creating?t('接入快捷指令','Connect a shortcut'):edit.name):t('Siri 与快捷指令','Siri and Shortcuts')}
    pageKey={edit?'edit':'list'} onBack={edit?exit:undefined} close={()=>{if(!working)close()}}>
    {edit?<View style={{paddingHorizontal:18,paddingTop:8,paddingBottom:20,gap:14}}>
      <TextInput accessibilityLabel={t('指令名称','Shortcut name')} style={field} placeholderTextColor={c.muted}
        placeholder={t('与「快捷指令」里的名称一致','Name in the Shortcuts app')} value={edit.name}
        autoCapitalize="none" autoCorrect={false} maxLength={48} onChangeText={name=>select({...edit,name})}/>
      <TextInput accessibilityLabel={t('用途','Purpose')} style={field} placeholderTextColor={c.muted}
        placeholder={t('用途，例如「出门时打开导航并播放音乐」','What it does, e.g. start my commute')}
        maxLength={90} value={edit.purpose} onChangeText={purpose=>select({...edit,purpose})}/>
      <View style={{flexDirection:'row',gap:12,alignItems:'center'}}>
        <Text style={{flex:1,color:c.text,fontSize:16}}>{t('接收一段原文','Accept text from my request')}</Text>
        <Toggle accessibilityLabel={t('接收一段原文','Accept text from my request')} value={edit.input}
          onValueChange={input=>select({...edit,input})}/>
      </View>
      <Text style={{fontSize:14,color:c.secondary,lineHeight:20}}>
        {t('模型只看到名称、用途和输入类型。点对话卡片后才运行。','Your model sees the name, purpose and input type. Tap the chat card to run.')}
      </Text>
      <Button label={t('保存','Save')} onPress={()=>void change()} busy={working} disabled={!edit.name.trim()}/>
      {!creating&&<Button variant="plain" label={t('取消接入','Disconnect')} disabled={working}
        onPress={()=>ask(t('取消接入？','Disconnect?'),t('手机上的原指令会保留。','The original shortcut stays on your device.'),[
          {text:t('取消','Cancel'),style:'cancel'},
          {text:t('取消接入','Disconnect'),style:'destructive',onPress:()=>void change(true)},
        ])}/>}
    </View>:<>
      <View style={{paddingHorizontal:18,paddingVertical:12,gap:8}}>
        <Text style={{fontSize:14,lineHeight:20,color:c.secondary}}>
          {t('在「快捷指令」中选「交给 Kivio 手机助手」，把所选文字带到手机草稿。核对后再发送。',
            'Choose “交给 Kivio 手机助手” in Shortcuts to bring selected text to a phone draft. Review it before sending.')}
        </Text>
        <Text style={{fontSize:14,lineHeight:20,color:c.secondary}}>
          {t('想打开其他 App？在「快捷指令」中用「打开 App」选好应用并保存，再按名称接入。点聊天卡片才会运行。',
            'To launch an app, save an Open App shortcut with your chosen app, then connect it by name. Tap the chat card to run it.')}
        </Text>
      </View>
      {items.map(item=><Row key={item.id} title={item.name} icon={WandSparkles} subtitle={item.purpose||undefined}
        onPress={()=>select(item)} chevron/>)}
      {items.length<maxShortcuts&&<Row icon={Plus} title={t('接入已有指令','Connect a shortcut')}
        onPress={()=>select({id:'',name:'',purpose:'',input:false})}/>}
      <Row icon={ArrowUpRight} title={t('打开「快捷指令」','Open '+title)}
        onPress={()=>void Linking.openURL('shortcuts://').catch(()=>notice(t('请先安装快捷指令。','Install Shortcuts first.')))}/>
    </>}
  </Sheet>
}

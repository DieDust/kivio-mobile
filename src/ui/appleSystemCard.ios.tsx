import React from 'react'
import { Pressable, Text, View } from 'react-native'
import { Check, ChevronRight, ListChecks, MessageCircle } from 'lucide-react-native'
import { styles, Txt, useKit } from './kit'
import { corners } from './corners'
import { systemTime, type SystemAction } from './appleTask'

export function SystemCard({item,applied,reserved,disabled,press}:{
  item:SystemAction;applied:boolean;reserved:boolean;disabled:boolean;press:()=>void
}){
  const {c,t,zh}=useKit()
  const reminder=item.kind==='reminder'
  const Icon=applied ? Check : reminder ? ListChecks : MessageCircle
  const title=reminder ? item.title : item.phone || t('到信息中选择收件人','Choose recipient in Messages')
  const detail=reminder ? systemTime(item.due,zh) : item.text
  const status=applied
    ? (reminder?t('已存入提醒事项','Saved in Reminders'):t('已交给系统发送','Submitted in Messages'))
    : reserved ? t('请在系统应用中核对结果','Check the result in the system app')
    : disabled ? t('当前不可用','Unavailable')
    : reminder ? t('保存到提醒事项','Save to Reminders') : t('在信息中核对并发送','Review in Messages')
  const inactive=disabled||reserved||applied
  return <Pressable accessibilityRole="button" accessibilityLabel={[title,detail,status].join(' ')}
      accessibilityState={{disabled:inactive}} disabled={inactive} onPress={press}
      style={({pressed})=>[styles.row,{padding:14,gap:12,borderRadius:corners.card,
        backgroundColor:pressed?c.hover:c.card,borderWidth:1,borderColor:c.border}]}>
    <View style={[styles.centered,{backgroundColor:applied?c.successSoft:c.soft,
      borderRadius:corners.inset,width:38,height:38}]}>
      <Icon size={20} color={applied?c.success:c.accent}/>
    </View>
    <View style={{flex:1,gap:5}}>
      <Txt kind="label">{title}</Txt>
      <Text style={{color:c.text,fontSize:15,lineHeight:21}}>{detail}</Text>
      <Txt kind="meta" style={{color:applied?c.success:inactive?c.secondary:c.accent}}>{status}</Txt>
    </View>
    {!inactive&&<ChevronRight size={18} color={c.muted}/>}
  </Pressable>
}

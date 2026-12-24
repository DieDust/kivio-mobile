import { corners } from './corners'
import {useEffect,useRef,useState} from 'react'
import {View,Text,ActivityIndicator} from 'react-native'
import {ImagePlus,ChevronDown} from 'lucide-react-native'
import type {PhoneBot} from '../../modules/kivio-agent'
import {useKit} from './kit'
import {MotionPress} from './pressMotion'
import {LivingBot} from './botMotion'
import {pickBotPhoto,dropBotPhoto} from './botPhoto'

export const brandFaces=[
  ['seahorse','蓝莓','Blueberry'],['sunbird','晨光','Sunrise'],
  ['otter','薄荷','Mint'],['owl','紫罗兰','Violet'],
  ['fox','火苗','Flare'],['beaver','暮蓝','Dusk'],
  ['penguin','玫瑰','Rose'],['dolphin','海风','Sea breeze'],
] as const

export function BotPortrait({bot,change}:{
  bot:PhoneBot;change:(art:Pick<PhoneBot,'mascot'|'portrait'>)=>void
}){
  const {c,t}=useKit()
  const [open,show]=useState(false)
  const [busy,hold]=useState(false)
  const [error,fail]=useState(false)
  const alive=useRef(false)
  useEffect(()=>{alive.current=true;return ()=>{alive.current=false}},[])
  async function pick(){
    if(busy)return
    hold(true);fail(false)
    try{
      const portrait=await pickBotPhoto()
      if(!portrait)return
      if(!alive.current){dropBotPhoto(portrait);return}
      change({portrait,mascot:bot.mascot})
      show(false)
    }catch{if(alive.current)fail(true)}
    finally{if(alive.current)hold(false)}
  }
  return <View style={{gap:10,paddingVertical:6}}>
    <View style={{flexDirection:'row',alignItems:'center',gap:14}}>
      <LivingBot size={64} interactive mascot={bot.mascot} portrait={bot.portrait}/>
      <MotionPress accessibilityRole="button" accessibilityState={{expanded:open}}
        style={{flexDirection:'row',alignItems:'center',gap:6,backgroundColor:c.soft,borderRadius:corners.pill,minHeight:44,paddingHorizontal:15}}
        onPress={()=>show(v=>!v)}>
        <Text style={{fontSize:15,color:c.text,fontWeight:'500'}}>{t('更换头像','Change avatar')}</Text>
        <ChevronDown size={16} color={c.muted} style={{transform:[{rotate:open?'180deg':'0deg'}]}}/>
      </MotionPress>
    </View>
    {open && <View style={{backgroundColor:c.card,borderRadius:corners.card,padding:12,gap:10,borderWidth:.6,borderColor:c.border}}>
      <View style={{flexDirection:'row',flexWrap:'wrap',alignItems:'center',justifyContent:'center',rowGap:6}}>
        {brandFaces.map(([id,zh,en])=>{
          const active=!bot.portrait && (bot.mascot||'seahorse')===id
          return <View key={id} style={{width:'25%',alignItems:'center'}}>
            <MotionPress disabled={busy} accessibilityRole="radio" accessibilityState={{checked:active}} accessibilityLabel={t(zh,en)}
              onPress={()=>{change({mascot:id,portrait:undefined});fail(false)}} style={{
                width:58,height:54,borderRadius:corners.field,borderWidth:1.4,borderColor:active?c.accent:'transparent',
                backgroundColor:active?c.soft:'transparent',alignItems:'center',justifyContent:'center'
              }}>
              <LivingBot size={40} staticFace mascot={id}/>
            </MotionPress>
          </View>
        })}
      </View>
      <MotionPress accessibilityRole="button" disabled={busy} onPress={pick}
        style={{minHeight:46,borderRadius:corners.field,backgroundColor:c.soft,flexDirection:'row',gap:8,alignItems:'center',justifyContent:'center'}}>
        {busy?<ActivityIndicator color={c.accent}/>:<ImagePlus size={18} color={c.text}/>}
        <Text style={{fontSize:15,fontWeight:'500',color:c.text}}>{t("使用照片或 GIF","Choose a photo or GIF")}</Text>
      </MotionPress>
      {error && <Text accessibilityRole="alert" style={{fontSize:14,color:c.muted,lineHeight:21}}>{t(
        "请选择 2 MB 以内的图片。动图最长边 768 像素，照片最长边 2048 像素。",
        "Choose an image under 2 MB, up to 768 px for animations or 2048 px for photos."
      )}</Text>}
    </View>}
  </View>
}

import { memo } from 'react'
import { Image, Platform, StyleSheet, type ViewProps } from 'react-native'
import { Directory, File, Paths, FileMode } from 'expo-file-system'
import * as Documents from 'expo-document-picker'
import { randomUUID } from 'expo-crypto'
import { requireNativeViewManager } from 'expo-modules-core'
import { phone } from '../../modules/kivio-agent'
import { portraitId, portraitLimit, portraitSize, portraitType } from '../core/botArt'

const Photo = phone ? requireNativeViewManager<ViewProps & {portrait:string;play:number}>('KivioAgent','PhoneBotPhoto') : null
function folder(){return new Directory(Paths.document,'kivio-bot-portraits')}
export async function pickBotPhoto(){
  const picked=await Documents.getDocumentAsync({
    type:Platform.OS==='android'?['image/gif','image/webp','image/png','image/jpeg']:['image/gif','image/png','image/jpeg'],
    copyToCacheDirectory:true,multiple:false,
  })
  if(picked.canceled)return
  const file=new File(picked.assets[0].uri)
  if(!file.exists || file.size<=0 || file.size>portraitLimit)throw Error('size')
  const reader=file.open(FileMode.ReadOnly)
  const kind=await reader.readBytes(24).then(portraitType).finally(()=>reader.close())
  if(!kind)throw Error('type')
  const {width,height}=await Image.getSize(file.uri)
  if(!portraitSize(kind,width,height))throw Error('size')
  const dir=folder()
  if(!dir.exists)dir.create({intermediates:true,idempotent:true})
  const id=randomUUID()+'.'+kind
  const saved=new File(dir,id)
  try{
    await file.copy(saved)
    if(!saved.exists||saved.size!==file.size)throw Error('copy')
    return id
  }catch(error){
    if(saved.exists)saved.delete()
    throw error
  }
}

export function dropBotPhoto(id?:string){
  if(!id || !portraitId.test(id))return
  try{
    const file=new File(folder(),id)
    if(file.exists)file.delete()
  }catch{ /* The role edit is already committed. */ }
}

export const BotPhoto=memo(function BotPhoto({id,size,shown,play,replay}:{
  id:string; size:number; shown:boolean; play:boolean; replay:number
}){
  if(!shown || !portraitId.test(id))return null
  const style=[StyleSheet.absoluteFill,{width:size,height:size,borderRadius:size/2}]
  if(Photo)return <Photo pointerEvents="none" style={style} portrait={id} play={play ? replay+1:0}/>
  if(!play && id.endsWith('.gif'))return null
  return <Image pointerEvents="none" style={style} source={{uri:new File(folder(),id).uri}} resizeMode="cover"/>
})

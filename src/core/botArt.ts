/** Opaque device-local identifier. Never carry a file path or a URL in
 * role prompts, desktop snapshots, review tickets or model requests. */
export const portraitId = /^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}\.(?:gif|webp|jpg|png)$/
export const portraitLimit = 2*1024*1024
export function portraitType(bytes:Uint8Array){
  const marker = (n:number,k:number)=>String.fromCharCode(...bytes.slice(n,n+k))
  if(bytes.length<20 || bytes.length>portraitLimit)return
  if(marker(0,6)==='GIF87a' || marker(0,6)==='GIF89a'){
    const w=bytes[6]+bytes[7]*256,h=bytes[8]+bytes[9]*256
    if(w>0 && h>0 && w<=768 && h<=768)return 'gif'
    return
  }
  if(marker(0,4)==='RIFF' && marker(8,4)==='WEBP')return 'webp'
  if(bytes[0]===0xff && bytes[1]===0xd8 && bytes[2]===0xff)return 'jpg'
  if(bytes[0]===137 && marker(1,7)==='PNG\r\n\x1a\n')return 'png'
}
export function portraitSize(extension:string,width:number,height:number){
  const limit=extension==='gif' || extension==='webp'?768:2048
  return [width,height].every(n=>Number.isInteger(n) && n>0 && n<=limit)
}

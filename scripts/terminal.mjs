import { readFileSync, writeFileSync } from 'node:fs'
const asset = (path) =>
  readFileSync(new URL('../node_modules/@xterm/' + path, import.meta.url), 'utf8').replace(
    /^\/\/# sourceMappingURL=.*$/gm,
    '',
  )
const html = `<!doctype html><html><head><meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'">
<style>${asset('xterm/css/xterm.css')} body{background:#151618;margin:0;-webkit-text-size-adjust:none;text-size-adjust:none}#term{position:fixed;inset:6px}</style></head>
<body><div id="term"></div><script>${asset('xterm/lib/xterm.js')}</script><script>${asset('addon-fit/lib/addon-fit.js')}</script><script>
const post=data=>window.ReactNativeWebView.postMessage(JSON.stringify(data))
const terminal=window.terminal=new Terminal({scrollback:3000,fontSize:13,fontFamily:'monospace',theme:{background:'#151618',foreground:'#eef0f2',cursor:'#83aaff'},allowProposedApi:false})
const fit=new FitAddon.FitAddon()
terminal.loadAddon(fit)
terminal.open(document.getElementById('term'))
window.inputEpoch=0
terminal.onData(data=>{if(window.inputEpoch)post({input:data,epoch:window.inputEpoch})})
terminal.onResize(size=>post(size))
let following=true, frame=0, readingUntil=0, posted=true
const buffer=()=>terminal.buffer.active
function changed(){
 if(posted!==following){posted=following;post({tail:following})}
}
function read(){readingUntil=performance.now()+840}
for(const name of ['touchstart','touchmove','wheel','pointerdown','pointermove']){
 document.getElementById('term').addEventListener(name,event=>{
  if(name!=='pointermove'||event.buttons)read()
 },{passive:true})
}
terminal.onScroll(y=>{
 if(y>=buffer().baseY)following=true
 else if(performance.now()<readingUntil)following=false
 changed()
})
terminal.onSelectionChange(()=>{
 if(terminal.hasSelection()){following=false;changed()}
})
window.latest=()=>{
 following=true;readingUntil=0
 terminal.clearSelection();terminal.scrollToBottom();changed()
}
// A ConPTY shell can keep the old cursor column in a wrapped line while
// its viewport expands. Defer only that width increase. Never send keys
// to force a repaint or guess the text of a prompt.
let deferred=false, retryFit=0
function wrappedCursor(){
 const b=buffer(), index=b.baseY+b.cursorY
 if(b.type!=='normal'||!index)return false
 if(b.getLine(index)?.isWrapped)return true
 // ConPTY can send the wrap as an explicit CRLF. Inspect cells rather
 // than JS string length so an emoji or full-width glyph counts properly.
 const edge=b.getLine(index-1)?.getCell(terminal.cols-1)
 return !!edge&&(edge.getWidth()===0||edge.getChars().trim().length>0)
}
function refit(){
 cancelAnimationFrame(frame)
 frame=requestAnimationFrame(()=>{
  if(innerWidth<40||innerHeight<32)return
  const next=fit.proposeDimensions()
  if(!next)return
  deferred=!!window.guardWrapped&&next.cols>terminal.cols&&wrappedCursor()
  if(deferred)terminal.resize(terminal.cols,Math.max(3,next.rows))
  else fit.fit()
  if(following)terminal.scrollToBottom()
 })
}
window.onresize=refit
if(window.visualViewport)window.visualViewport.addEventListener('resize',refit)
window.fontSize=value=>{terminal.options.fontSize=value;refit()}
window.output=(str,reset,cursor)=>{
 if(reset){terminal.reset();following=true;changed()}
 terminal.write(Uint8Array.from(atob(str),c=>c.charCodeAt(0)),()=>{
  if(following)terminal.scrollToBottom()
  // The output and next prompt may arrive in separate RPC frames. A
  // transient blank line between them is not a safe point for reflow.
  if(deferred){
   clearTimeout(retryFit)
   retryFit=setTimeout(()=>{if(deferred&&!wrappedCursor())refit()},550)
  }
  post({cursor})
 })
}
window.copySelection=(quote=false)=>{
 const text=terminal.getSelection()
 post({copy:text,quote:!!quote,epoch:window.inputEpoch})
}
window.lastScreen=(quote=false)=>{
 const b=buffer(),lines=[]
 for(let i=b.viewportY;i<Math.min(b.length,b.viewportY+terminal.rows);i++){
   const row=b.getLine(i)
   if(!row)continue
   const text=row.translateToString(!b.getLine(i+1)?.isWrapped)
   if(row.isWrapped && lines.length)lines[lines.length-1]+=text
   else lines.push(text)
 }
 post({screen:true,copy:lines.join('\\n').trim(),quote:!!quote,epoch:window.inputEpoch})
}
fit.fit()
post({ready:true,cols:terminal.cols,rows:terminal.rows})
</script></body></html>`
writeFileSync(
  new URL('../src/generated/terminal.json', import.meta.url),
  JSON.stringify({ html, licenses: [asset('xterm/LICENSE'), asset('addon-fit/LICENSE')] }),
)

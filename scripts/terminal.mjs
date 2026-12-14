import { readFileSync, writeFileSync } from 'node:fs'
const asset = (path) =>
  readFileSync(new URL('../node_modules/@xterm/' + path, import.meta.url), 'utf8').replace(
    /^\/\/# sourceMappingURL=.*$/gm,
    '',
  )
const html = `<!doctype html><html><head><meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'">
<style>${asset('xterm/css/xterm.css')} body{background:#151618;margin:0}#term{position:fixed;inset:6px}</style></head>
<body><div id="term"></div><script>${asset('xterm/lib/xterm.js')}</script><script>${asset('addon-fit/lib/addon-fit.js')}</script><script>
const post=data=>window.ReactNativeWebView.postMessage(JSON.stringify(data))
const terminal=window.terminal=new Terminal({scrollback:3000,fontSize:13,fontFamily:'monospace',theme:{background:'#151618',foreground:'#eef0f2',cursor:'#83aaff'},allowProposedApi:false})
const fit=new FitAddon.FitAddon()
terminal.loadAddon(fit)
terminal.open(document.getElementById('term'))
window.inputEpoch=0
terminal.onData(data=>{if(window.inputEpoch)post({input:data,epoch:window.inputEpoch})})
terminal.onResize(size=>post(size))
window.onresize=()=>fit.fit()
window.output=(str,reset,cursor)=>{
 if(reset)terminal.reset()
 terminal.write(Uint8Array.from(atob(str),c=>c.charCodeAt(0)),()=>post({cursor}))
}
window.copySelection=()=>post({copy:terminal.getSelection()})
fit.fit()
post({ready:true,cols:terminal.cols,rows:terminal.rows})
</script></body></html>`
writeFileSync(
  new URL('../src/generated/terminal.json', import.meta.url),
  JSON.stringify({ html, licenses: [asset('xterm/LICENSE'), asset('addon-fit/LICENSE')] }),
)

'use strict'
const $ = (id) => document.getElementById(id)
const statusLine = (text) => ($('state').textContent = text)
const term = new Terminal({
  fontSize: 13,
  scrollback: 4000,
  fontFamily: 'monospace',
  cursorBlink: true,
  theme: { background: '#151618', foreground: '#eef0f2', cursor: '#83aaff' },
})
const fit = new FitAddon.FitAddon()
term.loadAddon(fit)
term.open($('term'))
const resize = () => {
  try {
    fit.fit()
  } catch {}
}
new ResizeObserver(resize).observe($('term'))
resize()
let vm,
  database,
  live = false,
  saving = false,
  alt = false
const note = '独立环境 · 无网络 · 离开前请保存'
function dbOpen() {
  return new Promise((ok, no) => {
    const req = indexedDB.open('kivio-guest-v1', 1)
    req.onupgradeneeded = () => req.result.createObjectStore('disk')
    req.onsuccess = () => {
      database = req.result
      ok()
    }
    req.onerror = () => no(req.error)
  })
}
function disk(op, value) {
  return new Promise((ok, no) => {
    const tx = database.transaction('disk', op === 'get' ? 'readonly' : 'readwrite')
    const store = tx.objectStore('disk')
    const req = op === 'put' ? store.put(value, 'state') : store[op]('state')
    tx.oncomplete = () => ok(req.result)
    tx.onabort = () => no(tx.error)
  })
}
const send = (data) => {
  if (live && !saving) for (const b of new TextEncoder().encode(data)) vm.bus.send('serial0-input', b)
}
function line() {
  if (!live || saving) return
  send($('line').value + '\r')
  $('line').value = ''
}
$('line').onkeydown = (e) => {
  if (e.key === 'Enter' && !e.isComposing) line()
}
$('go').onclick = line
term.onData(send)
for (const [name, data] of Object.entries({
  Esc: '\x1b',
  Tab: '\t',
  'Ctrl+C': '\x03',
  'Ctrl+D': '\x04',
  'Ctrl+X': '\x18',
  'Ctrl+O': '\x0f',
  '↑': '\x1b[A',
  '↓': '\x1b[B',
  '←': '\x1b[D',
  '→': '\x1b[C',
  Enter: '\r',
})) {
  const key = document.createElement('button')
  key.textContent = name
  key.onclick = () => send(data)
  document.querySelector('nav').append(key)
}
async function save(close = false) {
  if (!live || saving) return
  saving = true
  $('save').disabled = true
  statusLine('正在保存内存、文件与进程…')
  let done = false
  try {
    await vm.stop()
    const state = await vm.save_state()
    await disk('put', state)
    statusLine('已保存 · ' + new Date().toLocaleTimeString() + ' · 仅本机')
    done = true
  } catch (e) {
    statusLine('保存失败，请检查存储空间。上次存档仍保留。')
    console.error(String(e))
  } finally {
    saving = false
    $('save').disabled = false
    vm.run()
  }
  if (close && done) location.href = 'https://kivio-linux.invalid/finish'
}
window.saveAndExit = () => save(true)
$('save').onclick = () => save(false)
$('reset').onclick = async () => {
  if (!saving && confirm('重建将删除此 Linux 环境里的文件、进程和存档。确定重建？')) {
    await disk('delete')
    location.reload()
  }
}
async function run() {
  await dbOpen()
  const saved = await disk('get')
  const state = saved || (await (await fetch('/alpine')).arrayBuffer())
  statusLine(saved ? '正在恢复已保存的环境…' : '正在加载 Bash、Python 和 Git…')
  vm = new V86({
    wasm_path: '/v86.wasm',
    initial_state: { buffer: state },
    memory_size: 352 * 1024 * 1024,
    vga_memory_size: 2 * 1024 * 1024,
    disable_keyboard: true,
    disable_mouse: true,
    disable_speaker: true,
    autostart: false,
  })
  let bytes = []
  const flush = () => {
    if (bytes.length) {
      term.write(Uint8Array.from(bytes))
      bytes = []
    }
  }
  vm.add_listener('serial0-output-byte', (b) => {
    bytes.push(b)
    if (bytes.length === 1) requestAnimationFrame(flush)
    if (bytes.length > 8192) flush()
  })
  vm.add_listener('emulator-ready', () => {
    live = true
    $('save').disabled = false
    vm.run()
    statusLine(note)
    term.writeln('\x1b[1;34mKivio\x1b[0m  /  Alpine Linux 3.22.8')
    if (!saved)
      send(
        'stty cols ' +
          Math.max(25, term.cols) +
          ' rows ' +
          Math.max(6, term.rows) +
          '; clear; printf "Alpine Linux  ·  Kivio\\n"; python3 -V; git --version\r',
      )
    else {
      term.writeln('已恢复环境')
      send('\x0c')
    }
  })
}
window.addEventListener('error', (e) => statusLine('环境启动错误 · ' + e.message))
window.addEventListener('unhandledrejection', (e) => statusLine('环境错误 · ' + String(e.reason)))
run().catch((e) => statusLine('Linux 启动失败 · ' + String(e)))

// Generate a clean, ready-to-type machine state once, not on every phone.
import { readFileSync as read, writeFileSync as write, mkdirSync } from 'node:fs'
import { join, resolve } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { gzipSync } from 'node:zlib'

const cache = resolve(process.argv[2])
const root = fileURLToPath(new URL('../', import.meta.url))
const out = join(root, 'modules/kivio-agent/android/build-linux/assets/kivio-linux')
const { V86 } = await import(pathToFileURL(join(cache, 'package/build/libv86.mjs')))
const asset = (name) => ({ buffer: Uint8Array.from(read(join(cache, name))).buffer })
const file = (name) => join(out, name)
const vm = new V86({
  wasm_path: file('v86.wasm'),
  bios: asset('seabios.bin'),
  vga_bios: asset('vgabios.bin'),
  bzimage: asset('vmlinuz'),
  initrd: asset('initrd.gz'),
  memory_size: 352 * 1024 * 1024,
  vga_memory_size: 2 * 1024 * 1024,
  disable_keyboard: true,
  disable_mouse: true,
  disable_speaker: true,
  cmdline: 'console=ttyS0,115200 tsc=reliable init=/init rdinit=/init panic=0 quiet',
  autostart: true,
})
let tail = '',
  sent = false
const ready = new Promise((done, reject) => {
  const timer = setTimeout(() => reject(new Error(tail)), 125000)
  vm.add_listener('serial0-output-byte', (b) => {
    tail = (tail + String.fromCharCode(b)).slice(-1300)
    if (!sent && tail.endsWith('KIVIO_OK')) {
      sent = true
      setTimeout(() => vm.serial0_send("test -t 0 && python3 -V && git --version && echo KIVIO_'READY'\r"), 1100)
    }
    if (tail.includes('git version') && tail.endsWith('KIVIO_READY')) {
      clearTimeout(timer)
      setTimeout(done, 450)
    }
  })
})
await ready
console.log(tail.slice(-280))
await vm.stop()
const state = await vm.save_state()
write(file('alpine.gz'), gzipSync(Buffer.from(state), { level: 3 }))
await vm.destroy()
console.log('guest snapshot', state.byteLength)

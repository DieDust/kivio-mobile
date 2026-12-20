import fs from 'node:fs'
import { randomBytes } from 'node:crypto'
import { join } from 'node:path'
import { homedir, userInfo } from 'node:os'
import { execFileSync } from 'node:child_process'

const isWindows = process.platform === 'win32'
if (!isWindows) process.umask(0o077)
const directory =
  process.env.KIVIO_SIGNING_DIR || join(homedir(), '.local', 'share', 'kivio-mobile', 'signing')
const key = join(directory, 'internal.p12')
const meta = join(directory, 'signing.json')
fs.mkdirSync(directory, { recursive: true, mode: 0o700 })
if (!isWindows) fs.chmodSync(directory, 0o700)

function resolveTool(unixName) {
  if (!isWindows) return { bin: unixName, prefixArgs: [] }
  if (unixName === 'keytool') {
    const javaHome = process.env.JAVA_HOME
    return {
      bin: javaHome ? join(javaHome, 'bin', 'keytool.exe') : 'keytool.exe',
      prefixArgs: [],
    }
  }
  if (unixName === 'apksigner') {
    const sdk =
      process.env.ANDROID_HOME ||
      process.env.ANDROID_SDK_ROOT ||
      (process.env.LOCALAPPDATA ? join(process.env.LOCALAPPDATA, 'Android', 'Sdk') : '')
    const jar = sdk ? join(sdk, 'build-tools', '37.0.0', 'lib', 'apksigner.jar') : ''
    if (jar && fs.existsSync(jar)) {
      const javaHome = process.env.JAVA_HOME
      return {
        bin: javaHome ? join(javaHome, 'bin', 'java.exe') : 'java.exe',
        prefixArgs: ['-jar', jar],
      }
    }
  }
  return { bin: unixName, prefixArgs: [] }
}

if (process.argv[2] === 'init') {
  if (fs.existsSync(key) || fs.existsSync(meta)) throw Error('Signing identity already exists')
  if (isWindows) {
    try {
      execFileSync(
        'icacls.exe',
        [directory, '/inheritance:r', '/grant:r', `${userInfo().username}:(OI)(CI)F`],
        { stdio: 'ignore' },
      )
    } catch {}
  }
  const pass = randomBytes(36).toString('hex')
  const fd = fs.openSync(meta + '.tmp', 'wx', 0o600)
  fs.writeFileSync(fd, JSON.stringify({ pass }))
  fs.fsyncSync(fd)
  fs.closeSync(fd)
  const keytool = resolveTool('keytool')
  execFileSync(
    keytool.bin,
    [
      ...keytool.prefixArgs,
      '-genkeypair',
      '-alias',
      'kivio',
      '-keystore',
      key + '.tmp',
      '-storetype',
      'PKCS12',
      '-storepass:env',
      'KIVIO_SECRET',
      '-keyalg',
      'RSA',
      '-keysize',
      '3072',
      '-validity',
      '10000',
      '-dname',
      'CN=Kivio Mobile Internal',
    ],
    { env: { ...process.env, KIVIO_SECRET: pass }, stdio: 'ignore' },
  )
  fs.renameSync(key + '.tmp', key)
  fs.renameSync(meta + '.tmp', meta)
} else {
  const validFiles = [key, meta].every(
    (x) => fs.existsSync(x) && (isWindows || !(fs.statSync(x).mode & 0o077)),
  )
  if (!validFiles) throw Error('Missing internal signing identity or insecure permissions')
  const { pass } = JSON.parse(fs.readFileSync(meta, 'utf8'))
  const apksigner = resolveTool('apksigner')
  execFileSync(
    apksigner.bin,
    [
      ...apksigner.prefixArgs,
      'sign',
      '--ks',
      key,
      '--ks-pass',
      'stdin',
      '--out',
      process.argv[3],
      process.argv[2],
    ],
    { input: pass + '\n', stdio: ['pipe', 'inherit', 'inherit'] },
  )
}

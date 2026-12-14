import fs from 'node:fs'
import { randomBytes } from 'node:crypto'
import { join } from 'node:path'
import { homedir } from 'node:os'
import { execFileSync } from 'node:child_process'

process.umask(0o077)
const directory =
  process.env.KIVIO_SIGNING_DIR || join(homedir(), '.local', 'share', 'kivio-mobile', 'signing')
const key = join(directory, 'internal.p12')
const meta = join(directory, 'signing.json')
fs.mkdirSync(directory, { recursive: true, mode: 0o700 })
fs.chmodSync(directory, 0o700)
if (process.argv[2] === 'init') {
  if (fs.existsSync(key) || fs.existsSync(meta)) throw Error('Signing identity already exists')
  const pass = randomBytes(36).toString('hex')
  const fd = fs.openSync(meta + '.tmp', 'wx', 0o600)
  fs.writeFileSync(fd, JSON.stringify({ pass }))
  fs.fsyncSync(fd)
  fs.closeSync(fd)
  execFileSync(
    'keytool',
    [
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
  if (![key, meta].every((x) => fs.existsSync(x) && !(fs.statSync(x).mode & 0o077)))
    throw Error('Missing internal signing identity or insecure permissions')
  const { pass } = JSON.parse(fs.readFileSync(meta, 'utf8'))
  execFileSync(
    'apksigner',
    ['sign', '--ks', key, '--ks-pass', 'stdin', '--out', process.argv[3], process.argv[2]],
    { input: pass + '\n', stdio: ['pipe', 'inherit', 'inherit'] },
  )
}

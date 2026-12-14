// Local relay, owner, two independent reverse tunnels. No app, host or relay is published.
import { execFileSync, spawn } from 'node:child_process'
import { strict as assert } from 'node:assert'
import { createServer, request } from 'node:http'
import { once } from 'node:events'
import { join, resolve } from 'node:path'
import { mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { randomUUID } from 'node:crypto'
import { provider, prefix } from './provider.mjs'
import { setTimeout as sleep } from 'node:timers/promises'

process.env.KIVIO_CORE_LAB = '1'
process.umask(0o077)
const { setup, cleanup, proxy } = await import('../../../scripts/hosts.mjs')
const root = mkdtempSync(join(tmpdir(), 'kivio-link-lab-'))
const swift = process.env.KIVIO_SWIFT_LAB
const android = process.env.KIVIO_ANDROID_LAB
const ui = process.env.KIVIO_MOBILE_UI_LAB === '1'
const port = ui ? 19453 : 18453
if (ui) assert.ok(/^emulator-\d+$/.test(android) && !swift)
const central = process.env.KIVIO_LINK_PUSH_LAB === '1'
const delivery = process.env.KIVIO_PUSH_DELIVERY_LAB === '1'
if (delivery) assert.ok((android || swift) && central && process.argv[3].endsWith('/push-lab'))
const nonce = delivery ? randomUUID() : undefined
const delivered = delivery ? await provider(root, nonce, proxy, !!swift, async () => {
  await hosts[0].stop()
  await sleep(600)
  await hosts[0].start()
}) : null
const endpoint = 'https://' + (android ? '10.0.2.2' : '127.0.0.1') + ':' + port + '/mobile'
const internal = 'http://127.0.0.1:' + (port + 1)
const account = { email: 'lab-owner@example.invalid', password: randomUUID() + randomUUID(), displayName: 'Mobile Test' }
const trust = process.env.KIVIO_TEST_CERT + '.link.public'
if (!swift && !android) execFileSync('keytool', [
  '-importcert', '-alias', 'lab', '-file', process.env.KIVIO_TEST_CERT,
  '-storetype', 'JKS', '-keystore', trust, '-storepass:env', 'LAB_PASS', '-noprompt',
], { env: { ...process.env, LAB_PASS: randomUUID() }, stdio: 'ignore' })

const server = spawn(resolve(process.argv[3]), [], {
  cwd: root, stdio: 'ignore', env: {
    PATH: process.env.PATH, HOME: root, TMPDIR: root,
    KIVIO_LINK_UNIFIEDPUSH_PREFIX: central ? prefix : '',
    KIVIO_LINK_APNS: delivery && swift ? '1' : '',
    KIVIO_LINK_ALLOW_PASSWORD_AUTH: 'true', KIVIO_LINK_BIND: '127.0.0.1:' + (port + 1),
    KIVIO_LINK_PUBLIC_URL: endpoint,
    KIVIO_LINK_DB_PATH: join(root, 'private/relay.sqlite'),
    KIVIO_LINK_SIGNING_KEY_PATH: join(root, 'private/key.json'),
  },
})
let java
process.on('exit', () => {
  java?.kill('SIGKILL')
  server.kill('SIGKILL')
  rmSync(root, { recursive: true, force: true })
})

for (let i = 0; i < 120; i++) {
  assert.equal(server.exitCode, null, 'Temporary relay failed to start')
  if ((await fetch(internal + '/api/v1/health').catch(() => null))?.ok) break
  await sleep(80)
}
const registered = await fetch(internal + '/api/v1/auth/register', {
  method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(account),
})
assert.ok(registered.ok, 'Test account registration failed')
const { accessToken } = await registered.json()
assert.ok(accessToken)
await proxy(port + 1, port)

// The desktop CLI uses built-in public roots for outbound WSS. Only for the two local
// host processes, advertise the relay's actual loopback WS listener in the link response.
// The relay issuer, mobile TLS, external tunnel prefixes and proof verification remain intact.
const hostAdapter = createServer((req, res) => {
  const target = request({ host: '127.0.0.1', port: port + 1, method: req.method, path: req.url, headers: req.headers }, async reply => {
    if (req.url === '/api/v1/mobile-push/publish') console.log('Signed delivery HTTP', reply.statusCode)
    let data = ''
    for await (const part of reply) data += part
    if (req.url === '/api/v1/environments/link' && reply.statusCode === 200) {
      const body = JSON.parse(data)
      body.tunnelConnectUrl = 'ws://127.0.0.1:' + (port + 1) + '/mobile/api/v1/tunnel/connect'
      data = JSON.stringify(body)
    }
    res.writeHead(reply.statusCode, { 'Content-Type': 'application/json' })
    res.end(data)
  })
  target.on('error', () => res.writeHead(503).end())
  req.pipe(target)
}).listen(0, '127.0.0.1')
await once(hostAdapter, 'listening')
const options = {
  relay: 'http://127.0.0.1:' + hostAdapter.address().port,
  token: accessToken, unifiedPrefix: central ? undefined : prefix,
}
const hosts = await Promise.all([setup('Alpha', port + 2, options), setup('Beta', port + 3, options)])
for (let i = 0; i < 160; i++) {
  const entries = await (await fetch(internal + '/api/v1/environments', {
    headers: { Authorization: 'Bearer ' + accessToken },
  })).json()
  if (entries.environments.filter(row => row.status === 'online').length === 2) break
  if (i === 159) throw Error('The two host tunnels did not come online')
  await sleep(100)
}
console.log('PASS real self-hosted Link server, two reverse tunnels online')
if (ui) {
  const { createInterface } = await import('node:readline')
  process.env.TEST_SERIAL = android
  console.log('UI lab: focus the field, then enter password / pair / counts / question / exit')
  for await (const line of createInterface({ input: process.stdin })) {
    const current = execFileSync('adb', ['-s', android, 'shell', 'dumpsys', 'window'], {encoding:'utf8'})
    if (line === 'exit') break
    if (line === 'counts') {
      for (const host of hosts) {
        const { conversation } = await host.rpc('chat_get_conversation', { conversationId: host.conversationId })
        console.log(host.label, 'calls', host.calls(), 'user messages', conversation.messages.filter(m => m.role === 'user').length)
      }
    }
    if (line === 'question') void hosts[0].send('LAB_ASK').catch(() => {})
    if (!/mCurrentFocus=.*app\.kivio\.mobile\.lab\.integration\//.test(current)) { console.log('Focus the lab app first'); continue }
    if (line === 'pair') hosts[0].typeCode()
    if (line === 'password') execFileSync('adb', ['-s', android, 'shell'], {
      input: 'input text ' + account.password + '\n', stdio: ['pipe','ignore','ignore'],
    })
  }
  process.exit()
}
java = swift ? spawn(swift, [process.env.KIVIO_TEST_CERT], {
  stdio: ['pipe', 'inherit', 'inherit'],
}) : android ? spawn('bash', ['modules/kivio-transport/tests/android/run.sh'], {
  stdio: ['pipe', 'inherit', 'inherit'],
}) : spawn('java', [
  '-Djavax.net.ssl.trustStore=' + trust, '-cp', process.env.TEST_CLASSPATH,
  'app.kivio.transport.LinkInteropKt',
], { stdio: ['pipe', 'inherit', 'inherit'] })
java.stdin.end(JSON.stringify({
  base: endpoint, account, nonce, longIdle: process.env.KIVIO_LONG_WS === '1', requireRelay: central, requirePush: central || process.env.KIVIO_REQUIRE_UNIFIED_PUSH === '1',
  hosts: hosts.map(({ environmentId, conversationId, pairCode }, index) => ({
    environmentId, conversationId,
    code: pairCode(), direct: 'https://' + (android ? '10.0.2.2' : '127.0.0.1') + ':' + (port + 2 + index),
  })),
}) + '\n')
const [exitCode] = await once(java, 'exit')
assert.equal(exitCode, 0)
hosts.forEach(h => assert.equal(h.calls(), 1))
if (delivered) {
  assert.equal(delivered(), 2)
  console.log(swift ? 'PASS two Host outbox deliveries, mock APNs HTTP/2 provider, verified JWT, identifiers and generic alert' : 'PASS two Host outbox deliveries, validated Link VAPID, TLS and encrypted messages')
}
console.log('PASS independent Host model calls Alpha=1 Beta=1')
hostAdapter.close()
cleanup()
process.exit(0)

import { execFileSync } from 'node:child_process'
import { createSecureServer } from 'node:http2'
import { createServer as plain } from 'node:http'
import { createPublicKey, generateKeyPairSync, verify } from 'node:crypto'
import { once } from 'node:events'
import { readFileSync, rmSync, writeFileSync, mkdirSync } from 'node:fs'
import { join } from 'node:path'

export const prefix = 'https://push.example.invalid:18457/lab/'

export async function provider(root, nonce, proxy, apple = false, restart = undefined) {
  const applePair = generateKeyPairSync('ec', { namedCurve: 'prime256v1' })
  if (apple) {
    mkdirSync(join(root, 'private'), { recursive: true, mode: 0o700 })
    writeFileSync(join(root, 'private/mobile-apns.json'), JSON.stringify({
      keyId: 'LABKEY1234', teamId: 'TEST000001', bundleId: 'app.kivio.transport.lab', environment: 'development',
      privateKeyPem: applePair.privateKey.export({ type: 'pkcs8', format: 'pem' }),
    }), { mode: 0o600 })
  }
  const run = (...args) => execFileSync('openssl', args, { cwd: root, stdio: 'ignore' })
  run('req', '-x509', '-nodes', '-newkey', 'rsa:2048', '-keyout', 'ca.key', '-out', 'provider-ca.pem',
    '-days', '1', '-subj', '/CN=Lab CA', '-addext', 'basicConstraints=critical,CA:TRUE')
  run('req', '-nodes', '-newkey', 'rsa:2048', '-keyout', 'provider.key', '-out', 'provider.csr',
    '-subj', '/CN=push.example.invalid')
  writeFileSync(join(root, 'ext'), 'subjectAltName=DNS:push.example.invalid\nbasicConstraints=critical,CA:FALSE\n')
  run('x509', '-req', '-in', 'provider.csr', '-CA', 'provider-ca.pem', '-CAkey', 'ca.key', '-CAcreateserial',
    '-days', '1', '-out', 'provider.pem', '-extfile', 'ext')
  const tls = { key: readFileSync(join(root, 'provider.key')), cert: readFileSync(join(root, 'provider.pem')) }
  for (const name of ['ca.key', 'provider.key']) rmSync(join(root, name))
  const pending = []
  let count = 0
  const receiver = createSecureServer({ ...tls, allowHTTP1: true }, async (req, res) => {
    try {
      if (apple) {
        if (req.httpVersionMajor !== 2 || !/^\/3\/device\/[a-f0-9]{64}$/.test(req.url) ||
          req.headers['apns-topic'] !== 'app.kivio.transport.lab' || req.headers['apns-push-type'] !== 'alert') throw Error()
        const [header, body, signature] = req.headers.authorization.replace(/^Bearer /, '').split('.')
        const claims = JSON.parse(Buffer.from(body, 'base64url'))
        if (claims.iss !== 'TEST000001' || Math.abs(claims.iat * 1000 - Date.now()) > 3600000) throw Error()
        if (!verify('sha256', Buffer.from(header + '.' + body),
          { key: applePair.publicKey, dsaEncoding: 'ieee-p1363' }, Buffer.from(signature, 'base64url'))) throw Error()
        let payload = ''
        for await (const chunk of req) payload += chunk
        const data = JSON.parse(payload)
        if (Object.keys(data).sort().join(',') !== 'aps,notice,route' || data.aps.alert.title !== 'Kivio' ||
          data.aps.alert.body !== '任务完成' || !data.route.startsWith('urn:kivio:push:') ||
          data.notice !== req.headers['apns-id']) throw Error()
        pending.push(data)
        count++
        res.writeHead(200).end()
        return
      }
      if (req.method !== 'POST' || !req.url.startsWith('/lab/') || req.headers['content-encoding'] !== 'aes128gcm' ||
        !/^[a-f0-9]{32}$/.test(req.headers.topic) || !(Number(req.headers.ttl) > 0)) throw Error()
      const [, jwt, publicKey] = /^vapid t=([^,]+), k=(.+)$/.exec(req.headers.authorization)
      const [header, body, signature] = jwt.split('.')
      const claims = JSON.parse(Buffer.from(body, 'base64url'))
      const point = Buffer.from(publicKey, 'base64url')
      if (claims.aud !== new URL(prefix).origin || claims.exp * 1000 <= Date.now() || point.length !== 65) throw Error()
      const key = createPublicKey({ format: 'jwk', key: {
        crv: 'P-256', kty: 'EC', x: point.subarray(1, 33).toString('base64url'), y: point.subarray(33).toString('base64url'),
      } })
      if (!verify('sha256', Buffer.from(header + '.' + body),
        { key, dsaEncoding: 'ieee-p1363' }, Buffer.from(signature, 'base64url'))) throw Error()
      const chunks = []
      for await (const chunk of req) chunks.push(chunk)
      const bytes = Buffer.concat(chunks)
      if (bytes.length < 103 || bytes.length > 4096) throw Error()
      pending.push(bytes.toString('base64url'))
      count++
      res.writeHead(201).end()
    } catch {
      res.writeHead(400).end()
    }
  }).listen(18457, '127.0.0.1')
  await once(receiver, 'listening')
  // Transfer only authenticated ciphertext from the test provider to the test distributor.
  const deliver = plain(async (req, res) => {
    if (req.headers.authorization !== 'Bearer ' + nonce) return res.writeHead(401).end()
    if (req.url === '/restart' && restart) await restart()
    res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify({ message: pending.shift() ?? null }))
  }).listen(0, '127.0.0.1')
  await once(deliver, 'listening')
  await proxy(deliver.address().port, 18458)
  return () => count
}

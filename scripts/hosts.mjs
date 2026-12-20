// Isolated loopback harness. Test keys stay in memory. No system proxy, real model or personal data.
import { spawn, execFileSync as exec } from 'node:child_process'
import { once } from 'node:events'
import { createServer as http, request } from 'node:http'
import { createServer as https } from 'node:https'
import { createServer, connect } from 'node:net'
import { existsSync, mkdtempSync, mkdirSync, writeFileSync, rmSync, realpathSync, readFileSync, renameSync } from 'node:fs'
import { join, resolve, sep } from 'node:path'
import { tmpdir } from 'node:os'
import { createHash, generateKeyPairSync, randomUUID, sign } from 'node:crypto'
import { setTimeout as sleep } from 'node:timers/promises'
import { createInterface } from 'node:readline'
import assert from 'node:assert/strict'

process.umask(0o077)
const binary = resolve(process.argv[2])
const home = realpathSync(mkdtempSync(join(tmpdir(), 'kivio-lab-')))
const winEnv =
  process.platform === 'win32'
    ? {
        SystemRoot: process.env.SystemRoot || process.env.WINDIR || 'C:\\Windows',
        WINDIR: process.env.WINDIR || process.env.SystemRoot || 'C:\\Windows',
        COMSPEC: process.env.COMSPEC || 'C:\\Windows\\System32\\cmd.exe',
        PATHEXT: process.env.PATHEXT || '.COM;.EXE;.BAT;.CMD',
        USERPROFILE: home,
        APPDATA: join(home, 'AppData', 'Roaming'),
        LOCALAPPDATA: join(home, 'AppData', 'Local'),
        TEMP: home,
        TMP: home,
      }
    : {}
if (process.platform === 'win32') {
  mkdirSync(winEnv.APPDATA, { recursive: true })
  mkdirSync(winEnv.LOCALAPPDATA, { recursive: true })
}
const clean = {
  PATH: process.env.PATH,
  ...winEnv,
  HOME: home,
  CFFIXED_USER_HOME: home,
  TMPDIR: home,
  XDG_DATA_HOME: home,
  XDG_CONFIG_HOME: home,
  HTTP_PROXY: 'http://127.0.0.1:1',
  HTTPS_PROXY: 'http://127.0.0.1:1',
  NO_PROXY: '127.0.0.1,localhost',
}
const servers = [],
  children = new Set()
export const cleanup = () => {
  for (const c of children) {
    try {
      c.kill('SIGKILL')
    } catch {}
  }
  for (const s of servers) {
    try {
      s.close()
    } catch {}
  }
  try {
    rmSync(home, { recursive: true, force: true })
  } catch {}
}
process.on('exit', cleanup)
for (const sig of ['SIGINT', 'SIGTERM']) process.on(sig, () => process.exit())
const listen = async (s, port = 0) => {
  servers.push(s)
  s.listen(port, '127.0.0.1')
  await once(s, 'listening')
  return s.address().port
}
const certOptions = () => {
  // Test-only self-signed leaf scoped to the loopback proxy in the instrumented build.
  const cert = join(home, 'cert.pem'),
    key = join(home, 'tls.key')
  const opensslBin =
    process.platform === 'win32' && existsSync('C:\\Program Files\\Git\\usr\\bin\\openssl.exe')
      ? 'C:\\Program Files\\Git\\usr\\bin\\openssl.exe'
      : 'openssl'
  exec(
    opensslBin,
    [
      'req',
      '-x509',
      '-newkey',
      'rsa:2048',
      '-nodes',
      '-keyout',
      key,
      '-out',
      cert,
      '-days',
      '2',
      '-subj',
      '/CN=localhost',
      '-addext',
      'subjectAltName=DNS:localhost,IP:127.0.0.1,IP:10.0.2.2',
      '-addext',
      'extendedKeyUsage=serverAuth',
    ],
    { stdio: 'ignore', env: { ...process.env, MSYS_NO_PATHCONV: '1' } },
  )
  const result = { cert: readFileSync(cert), key: readFileSync(key) }
  rmSync(key)
  if (process.env.KIVIO_TEST_CERT) writeFileSync(process.env.KIVIO_TEST_CERT, result.cert)
  return result
}
const tls = certOptions()
export async function proxy(port, securePort) {
  const server = https(tls, (req, res) => {
    const target = request(
      {
        host: '127.0.0.1',
        port,
        method: req.method,
        path: req.url,
        headers: { ...req.headers, 'x-forwarded-proto': 'https' },
      },
      (r) => {
        if (process.env.KIVIO_PROXY_STATS) console.log(securePort, req.method, r.statusCode)
        res.writeHead(r.statusCode, r.headers)
        r.pipe(res)
      },
    )
    target.on('error', () => {
      if (process.env.KIVIO_PROXY_STATS) console.log(securePort, 'upstream offline')
      res.writeHead(503).end()
    })
    req.pipe(target)
  })
  server.keepAliveTimeout = 90000
  server.on('upgrade', (req, socket, head) => {
    const target = connect(port, '127.0.0.1', () => {
      target.write(
        'GET ' +
          req.url +
          ' HTTP/1.1\r\n' +
          Object.entries({ ...req.headers, 'x-forwarded-proto': 'https' })
            .map(([k, v]) => k + ': ' + v)
            .join('\r\n') +
          '\r\n\r\n',
      )
      if (head.length) target.write(head)
      target.pipe(socket)
      socket.pipe(target)
    })
    socket.on('error', () => target.destroy())
    target.on('error', () => socket.destroy())
    socket.on('close', () => target.destroy())
    target.on('close', () => socket.destroy())
  })
  await listen(server, securePort)
}
const b64 = (v) => Buffer.from(JSON.stringify(v)).toString('base64url')
export async function client(origin, code) {
  const { publicKey, privateKey } = generateKeyPairSync('ec', { namedCurve: 'prime256v1' })
  const jwk = publicKey.export({ format: 'jwk' })
  let token
  async function call(path, body, observe) {
    const htu = origin + path.split('?')[0]
    if (process.env.TRACE) console.log(body?.cmd ?? path)
    const payload = { jti: randomUUID(), iat: Math.floor(Date.now() / 1000), htu, htm: body ? 'POST' : 'GET' }
    if (token) payload.ath = createHash('sha256').update(token).digest('base64url')
    const input = b64({ typ: 'dpop+jwt', alg: 'ES256', jwk }) + '.' + b64(payload)
    const proof =
      input +
      '.' +
      sign('sha256', Buffer.from(input), { key: privateKey, dsaEncoding: 'ieee-p1363' }).toString('base64url')
    const r = await fetch(origin + path, {
      method: payload.htm,
      headers: {
        'Content-Type': 'application/json',
        'X-Remote-Client': '1',
        DPoP: proof,
        ...(token ? { Authorization: 'DPoP ' + token } : {}),
      },
      body: JSON.stringify(body),
      redirect: 'error',
      signal: AbortSignal.timeout(45000),
    })
    if (!r.ok) throw Error((body?.cmd ?? path) + ' HTTP ' + r.status)
    if (observe) {
      const bytes = await r.arrayBuffer()
      observe(bytes.byteLength)
      return JSON.parse(Buffer.from(bytes).toString())
    }
    return r.json()
  }
  const session = await call('/oauth/token', {
    grant_type: 'urn:ietf:params:oauth:grant-type:token-exchange',
    subject_token: code,
    subject_token_type: 'urn:kivio:params:oauth:token-type:environment-bootstrap',
    requested_token_type: 'urn:ietf:params:oauth:token-type:access_token',
    client_label: 'Mobile Lab',
  })
  token = session.access_token
  async function socket() {
    const { ticket } = await call('/api/v1/auth/ws-ticket', {})
    const payload = {
      jti: randomUUID(),
      iat: Math.floor(Date.now() / 1000),
      htu: origin + '/ws/v1',
      htm: 'GET',
      ath: createHash('sha256').update(ticket).digest('base64url'),
    }
    const input = b64({ typ: 'dpop+jwt', alg: 'ES256', jwk }) + '.' + b64(payload)
    const proof =
      input +
      '.' +
      sign('sha256', Buffer.from(input), { key: privateKey, dsaEncoding: 'ieee-p1363' }).toString('base64url')
    const query = new URLSearchParams({ ticket, dpop: proof })
    return new WebSocket(origin.replace('http:', 'ws:') + '/ws/v1?' + query)
  }
  return {
    socket,
    call,
    scopes: session.scope.split(' '),
    subjectId: createHash('sha256')
      .update(JSON.stringify({ crv: jwk.crv, kty: jwk.kty, x: jwk.x, y: jwk.y }))
      .digest('base64url'),
    rpc: (cmd, args = {}, commandId) => call('/api/v1/rpc', { cmd, args, commandId }),
    descriptor: () => call('/api/v1/descriptor'),
  }
}
export async function setup(label, securePort, options = {}) {
  const root = join(home, label),
    repo = join(root, 'workspace'),
    data = join(root, 'data')
  mkdirSync(repo, { recursive: true })
  const cli = (cmd) =>
    JSON.parse(
      exec(binary, [cmd, '--json', '--data-dir', data], {
        env: clean,
        cwd: root,
        stdio: ['ignore', 'pipe', 'ignore'],
      }),
    )
  const environmentId = cli('status').environmentId
  const model = 'lab-model',
    providerId = 'lab'
  let calls = 0
  const provider = await listen(
    http(async (req, res) => {
      let raw = ''
      for await (const p of req) raw += p
      if (req.url != '/v1/chat/completions') return res.writeHead(404).end()
      const body = JSON.parse(raw)
      if (process.env.TRACE) console.log('fixture', body.stream, Boolean(body.tools))
      const message = {
        role: 'assistant',
        content: label + ' · 已完成本轮检查。项目中的修改可在「当前改动」查看。',
      }
      if (
        body.stream &&
        body.messages.some((m) => m.role === 'user' && JSON.stringify(m.content).includes('LAB_SEND_'))
      )
        calls++
      if (
        body.stream &&
        body.messages.some((m) => m.role === 'user' && JSON.stringify(m.content).includes('LAB_SLOW'))
      )
        await sleep(12000)
      // The integrated Host can append contextual user-role messages after
      // the request. Search the current turn, excluding previously answered asks.
      const promptTurn = body.messages.slice(
        body.messages.findLastIndex((m) => m.role === 'assistant' || m.role === 'tool') + 1,
      )
      if (
        body.stream &&
        promptTurn.some((m) => m.role === 'user' && JSON.stringify(m.content).includes('LAB_ASK')) &&
        !promptTurn.some((m) => m.role === 'tool')
      ) {
        message.content = ''
        message.tool_calls = [
          {
            index: 0,
            id: 'call_' + randomUUID(),
            type: 'function',
            function: {
              name: 'ask_user',
              arguments: JSON.stringify({
                questions: [
                  {
                    id: 'scope',
                    prompt: '要同时验证 Wi-Fi 切换到蜂窝网络时的重连吗？',
                    options: [
                      { id: 'both', label: '一起验证' },
                      { id: 'wifi', label: '只验证 Wi-Fi' },
                    ],
                  },
                ],
              }),
            },
          },
        ]
      }
      const requestIndex = body.messages.findLastIndex(
        (m) => m.role === 'user' && /LAB_GROUP|LAB_WORKBENCH/.test(JSON.stringify(m.content)),
      )
      if (
        process.env.KIVIO_CORE_LAB === '1' &&
        body.stream &&
        requestIndex >= 0 &&
        body.messages.findLastIndex((m) => m.role === 'tool') < requestIndex
      ) {
        const request = JSON.stringify(body.messages[requestIndex].content)
        const dm = request.includes('LAB_GROUP') && request.match(/本条消息 ID：(msg_dm_[a-f0-9-]+)/)?.[1]
        const peer =
          request.includes('LAB_WORKBENCH') && request.match(/协作请求 ID：(msg_peer_[a-f0-9-]+)/)?.[1]
        if (dm || peer) {
          const args = dm
            ? { reply_to: dm, kind: 'answer', body: 'GROUP_REPLY', operation_key: randomUUID() }
            : { request_id: peer, reply_kind: 'completed', body: 'TRANSFER_REPLY' }
          message.content = ''
          message.tool_calls = [
            {
              index: 0,
              id: 'call_' + randomUUID(),
              type: 'function',
              function: { name: 'bot_send', arguments: JSON.stringify({ action: 'reply', ...args }) },
            },
          ]
        }
      }
      const meta = { id: 'chatcmpl-fixture', model, created: Math.floor(Date.now() / 1000) }
      if (!body.stream)
        return res
          .writeHead(200, { 'Content-Type': 'application/json' })
          .end(
            JSON.stringify({
              ...meta,
              object: 'chat.completion',
              choices: [{ index: 0, message, finish_reason: 'stop' }],
            }),
          )
      res.writeHead(200, { 'Content-Type': 'text/event-stream' })
      for (const delta of message.tool_calls
        ? [message, {}]
        : [{ role: 'assistant' }, ...message.content.match(/.{1,6}/gu).map((content) => ({ content })), {}]) {
        res.write(
          'data: ' +
            JSON.stringify({
              ...meta,
              object: 'chat.completion.chunk',
              choices: [
                {
                  index: 0,
                  delta,
                  finish_reason: Object.keys(delta).length
                    ? null
                    : message.tool_calls
                      ? 'tool_calls'
                      : 'stop',
                },
              ],
            }) +
            '\n\n',
        )
        await sleep(70)
      }
      res.end('data: [DONE]\n\n')
    }),
  )
  const settings = {
    autoCheckUpdate: false,
    launchAtStartup: false,
    onboardingStatus: 'completed',
    networkProxy: { mode: 'none' },
    providers: [
      {
        id: providerId,
        name: 'Loopback',
        enabled: true,
        apiFormat: 'openai_chat',
        apiKeys: ['fixture-only'],
        baseUrl: 'http://127.0.0.1:' + provider + '/v1',
        availableModels: [model],
        enabledModels: [model],
        request: { proxyMode: 'direct' },
      },
    ],
    defaultModels: { chat: { providerId, model } },
    chatProviderId: providerId,
    chatModel: model,
    chatMemory: { enabled: false },
    chatTools: { enabled: process.env.KIVIO_LAB_TOOLS === '1', skillAutoMatch: false },
    chat: { thinkingEnabled: false, streamEnabled: true },
  }
  if (options.relay) settings.chatCompletionNotifications = true
  writeFileSync(join(data, 'settings.json'), JSON.stringify({ settings }))
  writeFileSync(join(data, 'settings.dev.json'), JSON.stringify({ settings }))
  mkdirSync(join(data, 'conversations'), { recursive: true })
  writeFileSync(
    join(data, 'conversations/projects.json'),
    JSON.stringify({
      projects: [{ id: 'proj_shared', name: 'Kivio', root_path: repo, created_at: 1, updated_at: 1 }],
    }),
  )
  for (let n = 0; n < (options.benchCount ?? 2) - 2; n++) {
    const id = 'conv_bench_' + String(n).padStart(5, '0')
    const base = 1700000000 + n
    const entry = {
      id,
      title: 'Test conversation ' + n,
      provider_id: providerId,
      model,
      project_id: 'proj_shared',
      created_at: base,
      updated_at: base,
      revision: 1,
      messages: [{ id: 'msg_' + randomUUID(), role: 'user', content: 'fixture ' + n, timestamp: base }],
    }
    writeFileSync(join(data, 'conversations', id + '.json'), JSON.stringify(entry))
  }
  const git = (...args) => exec('git', args, { cwd: repo, env: clean, stdio: 'ignore' })
  git('init', '-q')
  mkdirSync(join(repo, 'src'))
  const file = join(repo, 'src', 'delivery.ts')
  writeFileSync(file, 'export function deliver(id: string) {\n  return retry(id)\n}\n')
  git('add', '.')
  git('-c', 'user.name=Fixture', '-c', 'user.email=fixture@example.invalid', 'commit', '-qm', 'baseline')
  writeFileSync(file, 'export function deliver(id: string) {\n  return reconcile(id)\n}\n')
  if (process.env.KIVIO_CORE_LAB === '1') {
    writeFileSync(join(repo, 'long.txt'), 'a'.repeat(65535) + '界' + '尾'.repeat(5000))
    writeFileSync(join(repo, 'binary.bin'), Buffer.of(0, 1, 2))
  }
  const tmp = createServer(),
    port = await listen(tmp)
  tmp.close()
  await once(tmp, 'close')
  const origin = 'http://127.0.0.1:' + port
  let child
  async function start() {
    const env = options.unifiedPrefix ? { ...clean, KIVIO_UNIFIEDPUSH_PREFIX: options.unifiedPrefix } : clean
    child = spawn(binary, ['up', '--port', String(port), '--data-dir', data], {
      env,
      cwd: root,
      stdio: 'ignore',
    })
    const current = child
    children.add(current)
    current.on('exit', () => children.delete(current))
    for (let i = 0; i < 160; i++) {
      if ((await fetch(origin + '/api/v1/health').catch(() => null))?.ok) return
      await sleep(100)
    }
    throw Error('Host startup failed')
  }
  async function stop() {
    child.kill('SIGTERM')
    await once(child, 'exit')
  }
  await start()
  if (options.relay) {
    assert.match(options.relay, /^http:\/\/127\.0\.0\.1:\d+$/)
    const link = spawn(
      binary,
      [
        'link',
        '--data-dir',
        data,
        '--relay-url',
        options.relay,
        '--label',
        label,
        '--require-approval',
        'false',
      ],
      {
        env: { ...clean, KIVIO_LINK_TOKEN: options.token },
        cwd: root,
        stdio: 'ignore',
      },
    )
    children.add(link)
    const [status] = await once(link, 'exit')
    children.delete(link)
    assert.equal(status, 0, 'Local host registration failed')
  }
  await proxy(port, securePort)
  const { rpc, descriptor, socket, call, scopes, subjectId } = await client(origin, cli('pair').code)
  assert.equal((await descriptor()).environmentId, environmentId)
  const { homeConversation } = await rpc(
    'bots_create',
    { input: { name: '科技 AI 雷达', runtime: { providerId, model }, includeSchedules: false } },
    randomUUID(),
  )
  const task = await rpc(
    'scheduled_task_save',
    {
      task: {
        name: '每日运行检查',
        prompt: 'task',
        schedule: { kind: 'interval', minutes: 60 },
        target: { kind: 'conversation', conversationId: homeConversation.id },
        enabled: false,
      },
    },
    randomUUID(),
  )
  const create = await rpc(
    'chat_create_conversation',
    { providerId, model, projectId: 'proj_shared' },
    randomUUID(),
  )
  const conversationId = create.conversation.id
  await rpc('chat_update_conversation', { conversationId, title: '检查重连后重复发送的问题' }, randomUUID())
  const send = (content, userMessageId = 'msg_' + randomUUID(), cmd = randomUUID()) =>
    rpc('chat_send_message', { conversationId, content, userMessageId, attachments: [] }, cmd)
  return {
    label,
    origin,
    pid: () => child.pid,
    pairCode: () => cli('pair').code,
    environmentId,
    rpc,
    descriptor,
    socket,
    call,
    scopes,
    subjectId,
    task,
    conversationId,
    bot: homeConversation.id,
    send,
    calls: () => calls,
    start,
    stop,
    // Exercise the real signed renewal endpoint after a simulated long sleep.
    // Only adjust this helper's stopped, temporary Host. Never change system time.
    async expireTestBearer() {
      assert.ok(process.env.KIVIO_CORE_LAB === '1' && !options.relay && root.startsWith(home + sep))
      await stop()
      const file = join(data, 'kivio_link/auth_state.json')
      assert.equal(realpathSync(file), file)
      const auth = JSON.parse(readFileSync(file, 'utf8'))
      const android = auth.sessions.filter((s) => s.clientOs === 'android')
      assert.equal(android.length, 1)
      const session = android[0]
      assert.ok(session.renewableUntil > Date.now() + 29 * 86400000)
      session.tokenExpiresAt = Date.now() - 3600000
      writeFileSync(file + '.new', JSON.stringify(auth), { mode: 0o600, flag: 'wx', flush: true })
      renameSync(file + '.new', file)
      await start()
    },
    typeCode: () => {
      const code = cli('pair').code
      if (!/^[A-Za-z0-9_-]+$/.test(code)) throw Error('Unexpected code')
      exec('adb', ['-s', process.env.TEST_SERIAL || 'emulator-5554', 'shell'], {
        input: 'input text ' + code + '\n',
        stdio: ['pipe', 'ignore', 'ignore'],
      })
    },
  }
}
if (process.env.KIVIO_CORE_LAB !== '1') {
  const [a, b] = await Promise.all([setup('A', 19441), setup('B', 19442)])
  assert.notEqual(a.environmentId, b.environmentId)
  for (const h of [a, b]) {
    const projects = await h.rpc('chat_get_projects')
    assert.ok(JSON.stringify(projects).includes('proj_shared'))
  }
  const mid = 'msg_' + randomUUID(),
    cmd = randomUUID()
  await a.send('LAB_SEND_A', mid, cmd)
  await a.send('LAB_SEND_A', mid, cmd)
  const saved = async (h) =>
    (await h.rpc('chat_get_conversation', { conversationId: h.conversationId })).conversation.messages
  assert.equal((await saved(a)).filter((m) => m.id === mid).length, 1)
  assert.equal((await saved(b)).length, 0)
  assert.equal(a.calls(), 1)
  await a.stop()
  await b.send('LAB_SEND_B')
  assert.equal(b.calls(), 1)
  assert.ok((await saved(b)).some((m) => m.content.includes('B ·')))
  await a.start()
  assert.equal((await saved(a)).filter((m) => m.id === mid).length, 1)
  console.log(
    'PASS two isolated hosts, equal project IDs, DPoP, receipt replay, A down / B send, A restart. Calls A=1 B=1.',
  )
  if (!process.argv.includes('--serve')) process.exit()
  console.log(
    'HTTPS lab ready on 19441 and 19442. Commands: A|B pair, stop, start, question, slow, counts, exit',
  )
  for await (const line of createInterface({ input: process.stdin })) {
    const [label, cmd] = line.trim().split(' '),
      target = label === 'A' ? a : b
    if (label === 'exit') break
    if (cmd === 'pair') {
      try {
        target.typeCode()
      } catch {
        console.log('Could not enter code')
      }
    }
    if (cmd === 'counts')
      console.log(label, 'model calls', target.calls(), 'saved messages', (await saved(target)).length)
    if (cmd === 'stop') await target.stop()
    if (cmd === 'start') await target.start()
    if (cmd === 'question' || cmd === 'slow')
      target.send(cmd === 'question' ? 'LAB_ASK' : 'LAB_SLOW').catch(() => console.log('interrupted'))
  }
  process.exit()
}

// The only credential passed to this child is a one-use grant on anonymous stdin.
import { execFileSync, spawn } from 'node:child_process'
import { once } from 'node:events'
import { createInterface } from 'node:readline'
import { randomUUID } from 'node:crypto'
import { strict as assert } from 'node:assert'

process.env.KIVIO_CORE_LAB = '1'
process.umask(0o077)
const { setup, cleanup } = await import('../../../scripts/hosts.mjs')
const [a, b] = await Promise.all([setup('A', 18451), setup('B', 18452)])
const trust = process.env.KIVIO_TEST_CERT + '.public'
execFileSync('keytool', [
  '-importcert', '-alias', 'lab', '-file', process.env.KIVIO_TEST_CERT,
  '-storetype', 'JKS', '-keystore', trust, '-storepass:env', 'LAB_PASS', '-noprompt',
], { env: { ...process.env, LAB_PASS: randomUUID() }, stdio: 'ignore' })
const java = spawn('java', [
  '-Djavax.net.ssl.trustStore=' + trust, '-cp', process.env.TEST_CLASSPATH,
  'app.kivio.transport.InteropKt',
], { stdio: ['pipe', 'pipe', 'inherit'] })
const completed = once(java, 'exit')
const output = createInterface({ input: java.stdout })
let expired = false
const fixtures = [a, b].map((r, i) => JSON.stringify({
  base: 'https://127.0.0.1:' + (18451 + i),
  code: r.pairCode(),
  environmentId: r.environmentId,
  conversationId: r.conversationId,
}))
java.stdin.write(fixtures[0] + '\n')
for await (const line of output) {
  if (line === 'SUSPENDED') {
    assert.ok(!expired)
    await a.expireTestBearer()
    expired = true
    java.stdin.end('RESUME\n' + fixtures[1] + '\n')
  } else if (line.startsWith('PASS ')) console.log(line)
}
const [exitCode] = await completed
assert.ok(expired)
assert.equal(exitCode, 0)
assert.equal(a.calls(), 1)
assert.equal(b.calls(), 1)
console.log('PASS isolated hosts, A revoked, B usable, test-model calls A=1 B=1')
cleanup()
process.exit(0)

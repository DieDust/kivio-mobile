import test from 'node:test'
import assert from 'node:assert/strict'
import { legacyLanAddress, nearbyComputers, parseLanPairing, shareBrowse } from '../../modules/kivio-transport/nearby'
import { discoverComputers } from './peerDiscovery'
import { httpsAddress, previousPairStep } from './pairingSteps'

test('manual discovery and reconnect share the current browse only, including on failure', async () => {
  let calls = 0
  const scan = shareBrowse(async () => {
    calls++
    if (calls === 1) throw Error('network unavailable')
    return []
  })
  const first = scan()
  assert.equal(first, scan())
  await assert.rejects(first)
  assert.equal(calls, 1)
  const second = scan()
  assert.equal(second, scan())
  assert.deepEqual(await second, [])
  assert.equal(calls, 2)
  assert.notEqual(scan(), second)
  assert.equal(calls, 3)
})

const ip = '192.168.1.18:4946'
const code = 'abcdefghijkl_1-2'
const pin = 'abcdef1234567890'.repeat(4)
const uri = 'kivio-lan://' + ip + '/v1/env_123-4#' + pin + '.' + code

test('direct QR separates trust material from the one-use grant and keeps the logical origin stable', () => {
  const qr = parseLanPairing(uri)!
  assert.equal(qr.code, code)
  assert.equal(qr.base, 'https://k' + pin.slice(0, 40) + '.kivio.invalid:4946')
  assert.equal(parseLanPairing(uri.replace(ip, '10.0.2.2:4946'))?.base, qr.base)
  assert.deepEqual(qr.lan, { address: ip, environmentId: 'env_123-4', pin })
  assert(!JSON.stringify(qr.lan).includes(code))
  assert.equal(httpsAddress(uri), undefined)
  assert.deepEqual(previousPairStep({ kind: 'lan', address: qr.base, code, lan: qr.lan }), { kind: 'choose' })
})
test('legacy HTTP QR supplies no grant, TLS key or connectable URL', () => {
  const url = 'http://' + ip + '/#pair=' + code
  assert.equal(parseLanPairing(url), undefined)
  assert.equal(legacyLanAddress(url), ip)
  assert.equal(legacyLanAddress('http://' + ip), ip)
  assert.equal(legacyLanAddress('http://' + ip + '/?secret=foo'), undefined)
  assert.equal(httpsAddress(url), undefined)
})
test('native grants are never offered to localhost, a redirect, DNS, invalid subnets or malformed inputs', () => {
  for (const value of [
    '127.0.0.1',
    '169.254.169.254',
    '172.32.9.1',
    '10.1.0.256',
    '010.0.0.1',
    'example.com',
    '[::1]',
    '10.0.2.2@10.0.2.3',
    '10.0.2.2:123?',
    '10.0.0.1%2f',
  ]) {
    const target = value + ':4946'
    assert.equal(parseLanPairing(uri.replace(ip, target)), undefined)
    assert.equal(legacyLanAddress('http://' + target), undefined)
  }
  for (const bad of [
    uri + '1',
    uri + '#',
    uri + '?url=other',
    uri.replace(pin, pin.slice(1)),
    uri.replace(pin, 'x'.repeat(64)),
    uri.replace('4946', '0'),
    uri.replace('4946', '0443'),
    uri.replace('4946', '65536'),
    uri.replace('/v1/', '/v2/'),
    uri.replace('env_123-4', '../env'),
    uri.replace(code, code.repeat(2)),
  ])
    assert.equal(parseLanPairing(bad), undefined)
})
test('DNS-SD hints are finite, sanitized and never carry credentials, keys or actionable URLs', () => {
  const pc = { address: ip, environmentId: 'aaa', label: '\u202eTest\t', pin, code, nativePairing: true }
  const result = nearbyComputers([
    pc,
    pc,
    null,
    { ...pc, address: 'http://' + ip },
    { ...pc, address: '127.0.0.1:4936' },
    { ...pc, environmentId: '\n' },
  ])
  assert.deepEqual(result, [
    { address: ip, environmentId: 'aaa', label: 'Test', platform: '', nativePairing: true },
  ])
  assert.equal(
    nearbyComputers(Array.from({ length: 21 }, (_, i) => ({ ...pc, address: '10.0.0.' + (1 + i) + ':4936' })))
      .length,
    12,
  )
})

test('LAN results are visible before Link finishes, but a local relocation never cancels Link', async () => {
  const calls: string[] = []
  let release!: () => void
  let announce!: () => void
  const visible = new Promise<void>((done) => { announce = done })
  const waiting = new Promise<void>((done) => { release = done })
  const nearby = [{ environmentId: 'a', label: 'Laptop', nativePairing: true, address: ip, relocated: true as const }]
  const job = discoverComputers({
    browse: async () => nearby,
    link: async () => {
      calls.push('started')
      await waiting
      calls.push('finished')
    },
    current: () => true,
    onNearby: (rows) => {
      assert.deepEqual(rows, nearby)
      calls.push('visible')
      announce()
    },
    reload: async () => { calls.push('reload') },
  })
  await visible
  assert.deepEqual(calls, ['started', 'visible'])
  release()
  assert.equal((await job)?.moved, true)
  assert.deepEqual(calls, ['started', 'visible', 'finished', 'reload'])
})

test('an unavailable network never hides the other discovery result or leaks it after leaving', async () => {
  const error = new Error('LAN_WIFI')
  const nearby = [{ environmentId: 'a', label: 'Laptop', nativePairing: true, address: ip }]
  const base = {
    current: () => true,
    onNearby: () => {},
    reload: async () => { throw Error('unexpected reload') },
  }
  const cloud = await discoverComputers({ ...base, browse: async () => { throw error }, link: async () => {} })
  assert.equal(cloud?.lanError, error)
  assert.equal(cloud?.linkError, undefined)
  const local = await discoverComputers({ ...base, browse: async () => nearby, link: async () => { throw error } })
  assert.equal(local?.linkError, error)
  assert.deepEqual(local?.rows, nearby)
  let published = false
  const stale = await discoverComputers({
    ...base,
    current: () => false,
    browse: async () => [{ ...nearby[0]!, relocated: true }],
    onNearby: () => { published = true },
  })
  assert.equal(stale, undefined)
  assert.equal(published, false)
})

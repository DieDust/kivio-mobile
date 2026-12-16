import assert from 'node:assert/strict'
import test from 'node:test'
import { httpsAddress, isTailscaleHttpsAddress, previousPairStep } from './pairingSteps'

const address = 'https://work.example.invalid:8443/office'
const target = {
  environmentId: 'home',
  label: 'Home',
  serverVersion: '4',
  protocolVersion: 1,
  platform: { os: 'macOS', arch: 'arm64' },
  capabilities: {},
}
const confirmation = { kind: 'confirm' as const, address, target, code: 'one-time', scanned: false }

test('leaving the manual confirmation keeps only the address for correction', () => {
  assert.deepEqual(previousPairStep(confirmation), { kind: 'manual', address })
  assert.deepEqual(previousPairStep({ kind: 'manual', address }), { kind: 'choose' })
  assert.equal(previousPairStep({ kind: 'choose' }), undefined)
})

test('backing out of a scan discards the code and device at each stage', () => {
  const start = { kind: 'choose' }
  assert.deepEqual(previousPairStep({ kind: 'scan' }), start)
  assert.deepEqual(previousPairStep({ kind: 'review', code: 'qr', address }), start)
  assert.deepEqual(previousPairStep({ ...confirmation, scanned: true }), start)
})

test('manual entry supports service prefixes but rejects pasted pairing codes and credentials', () => {
  assert.equal(httpsAddress('  ' + address + '/// '), address)
  for (const invalid of [
    '',
    'http://home',
    'https://',
    'https://login:password@example.invalid',
    address + '#pair=abc',
    address + '?pair=abc',
    address + '/two words',
    address + '\\path',
  ])
    assert.equal(httpsAddress(invalid), undefined)
})

test('recognizes Tailscale MagicDNS HTTPS endpoints for direct labeling', () => {
  assert.equal(isTailscaleHttpsAddress('https://zmair-mac.tail1a2b.ts.net'), true)
  assert.equal(isTailscaleHttpsAddress('https://ZHY.TAIL1A2B.TS.NET/'), true)
  assert.equal(isTailscaleHttpsAddress('http://zmair-mac.tail1a2b.ts.net'), false)
  assert.equal(isTailscaleHttpsAddress('https://evil.ts.net.example.com'), false)
  assert.equal(isTailscaleHttpsAddress('https://kivio-desktop.xyz'), false)
})

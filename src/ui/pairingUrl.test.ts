import assert from 'node:assert/strict'
import test from 'node:test'
import { normalizeTlsFingerprint, parsePairingUrl } from '../../modules/kivio-transport/pairing'

test('pairing QR codes are fragment-only and preserve every segment of the proxy prefix', () => {
  const base = 'https://host.example/team/pair'
  assert.deepEqual(parsePairingUrl(base + '/#pair=one-time'), { base, code: 'one-time' })
  for (const url of [
    'http://host.example/#pair=one-time',
    'https://user@host.example/#pair=one-time',
    'https://host.example/../wrong/#pair=one-time',
    base + '?pair=one-time',
    base + '/#pair=one-time&pair=other',
    base + '/#pair=one-time&host=https://wrong.example',
    base + '/#pair=%0D%0A',
  ]) assert.throws(() => parsePairingUrl(url))
})

test('pairing QR codes parse and canonicalize optional pinned TLS fingerprints via fp or pin', () => {
  const upperHex = 'A1B2C3D4'.repeat(8)
  const canonical = 'sha256:' + upperHex.toLowerCase()
  assert.equal(normalizeTlsFingerprint('  SHA256:' + upperHex + ' '), canonical)

  assert.deepEqual(
    parsePairingUrl(`https://192.168.1.50:3774/#pair=one-time&fp=SHA256:${upperHex}`),
    { base: 'https://192.168.1.50:3774', code: 'one-time', tlsFingerprint: canonical },
  )
  assert.deepEqual(
    parsePairingUrl(`https://192.168.1.50:3774/#pair=one-time&pin=sha256%3A${upperHex}`),
    { base: 'https://192.168.1.50:3774', code: 'one-time', tlsFingerprint: canonical },
  )
  assert.deepEqual(
    parsePairingUrl(`https://192.168.1.50:3774/#fp=sha256:${upperHex.toLowerCase()}&pair=one-time`),
    { base: 'https://192.168.1.50:3774', code: 'one-time', tlsFingerprint: canonical },
  )

  for (const bad of [
    'https://192.168.1.50:3774/#pair=one-time&fp=sha256:short',
    'https://192.168.1.50:3774/#pair=one-time&fp=md5:' + upperHex,
    'https://192.168.1.50:3774/#pair=one-time&fp=' + canonical + '&pin=' + canonical,
    'https://192.168.1.50:3774/#pair=one-time&fp=',
    'https://192.168.1.50:3774/#fp=' + canonical,
    'https://192.168.1.50:3774/#pair=one-time&',
  ]) {
    assert.throws(() => parsePairingUrl(bad))
  }
})

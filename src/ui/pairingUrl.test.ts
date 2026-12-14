import assert from 'node:assert/strict'
import test from 'node:test'
import { parsePairingUrl } from '../../modules/kivio-transport/pairing'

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

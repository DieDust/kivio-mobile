import test from 'node:test'
import assert from 'node:assert/strict'
import {
  DEFAULT_NETWORK_PROXY,
  formatProxySummary,
  isLoopbackHost,
  isProxyAddressValid,
  normalizeProxyConfig,
  parseProxyAddress,
  redactProxyAddress,
  shouldBypassProxy,
} from './networkProxy'

test('parseProxyAddress supports http, https, socks5, socks5h, credentials, IPv6, and rejects malformed inputs', () => {
  assert.deepEqual(parseProxyAddress('http://127.0.0.1:7890'), {
    scheme: 'http',
    host: '127.0.0.1',
    port: 7890,
  })
  assert.deepEqual(parseProxyAddress('HTTPS://proxy.example.com'), {
    scheme: 'https',
    host: 'proxy.example.com',
    port: 443,
  })
  assert.deepEqual(parseProxyAddress('socks5://user:p%40ss@192.168.1.2:1080/'), {
    scheme: 'socks5',
    host: '192.168.1.2',
    port: 1080,
    username: 'user',
    password: 'p@ss',
  })
  assert.deepEqual(parseProxyAddress('socks5h://[fd00::1]:1081'), {
    scheme: 'socks5h',
    host: 'fd00::1',
    port: 1081,
  })

  // Invalid addresses matching Desktop Kivio tests and strict boundaries
  assert.equal(isProxyAddressValid(''), false)
  assert.equal(isProxyAddressValid('http://127.0.0.1:99999'), false)
  assert.equal(isProxyAddressValid('http://127.0.0.1:0'), false)
  assert.equal(isProxyAddressValid('ftp://127.0.0.1:21'), false)
  assert.equal(isProxyAddressValid('http://127.0.0.1:7890/path'), false)
  assert.equal(isProxyAddressValid('http://127.0.0.1:7890?a=1'), false)
  assert.equal(isProxyAddressValid('http://bad host:7890'), false)
  assert.equal(isProxyAddressValid('http://[::1:7890'), false)
  assert.equal(isProxyAddressValid('http://user:pass@'), false)
})

test('redactProxyAddress and formatProxySummary never leak embedded proxy credentials', () => {
  assert.equal(
    redactProxyAddress('socks5://alice:supersecret@proxy.corp.local:1080'),
    'socks5://proxy.corp.local:1080',
  )
  assert.equal(redactProxyAddress('http://[::1]:7890'), 'http://[::1]:7890')
  const zh = (a: string) => a
  assert.equal(formatProxySummary(DEFAULT_NETWORK_PROXY, zh), '系统代理')
  assert.equal(formatProxySummary({ mode: 'none', url: '', bypass: '' }, zh), '不使用代理')
  assert.equal(
    formatProxySummary(
      { mode: 'custom', url: 'http://alice:secret@10.0.0.2:7890', bypass: '' },
      zh,
    ),
    '自定义 · http://10.0.0.2:7890',
  )
  assert.deepEqual(normalizeProxyConfig({ mode: 'bogus', url: 123 }), DEFAULT_NETWORK_PROXY)
})

test('shouldBypassProxy always bypasses loopback and matches wildcards, suffixes, IPv4/IPv6 CIDRs', () => {
  assert.equal(isLoopbackHost('localhost'), true)
  assert.equal(isLoopbackHost('app.localhost'), true)
  assert.equal(isLoopbackHost('127.0.0.1'), true)
  assert.equal(isLoopbackHost('127.255.254.1'), true)
  assert.equal(isLoopbackHost('::1'), true)
  assert.equal(isLoopbackHost('[::1]'), true)
  assert.equal(isLoopbackHost('::ffff:127.0.0.1'), true)
  assert.equal(isLoopbackHost('192.168.1.1'), false)

  // Always bypasses loopback even with empty bypass string
  assert.equal(shouldBypassProxy('127.0.0.1', ''), true)
  assert.equal(shouldBypassProxy('localhost', ''), true)
  assert.equal(shouldBypassProxy('::1', ''), true)

  const bypass = '*.corp.local, .internal.lan, 192.168.0.0/16, 10.0.0.0/8, fd00::/8, exact.host'
  assert.equal(shouldBypassProxy('api.corp.local', bypass), true)
  assert.equal(shouldBypassProxy('a.b.corp.local', bypass), true)
  assert.equal(shouldBypassProxy('corp.local', bypass), false)
  assert.equal(shouldBypassProxy('internal.lan', bypass), true)
  assert.equal(shouldBypassProxy('mac.internal.lan', bypass), true)
  assert.equal(shouldBypassProxy('192.168.42.9', bypass), true)
  assert.equal(shouldBypassProxy('10.254.0.1', bypass), true)
  assert.equal(shouldBypassProxy('172.16.0.1', bypass), false)
  assert.equal(shouldBypassProxy('fd12:3456::1', bypass), true)
  assert.equal(shouldBypassProxy('2001:db8::1', bypass), false)
  assert.equal(shouldBypassProxy('exact.host', bypass), true)
  assert.equal(shouldBypassProxy('link.kivio-desktop.xyz', bypass), false)
  assert.equal(shouldBypassProxy('link.kivio-desktop.xyz', '*'), true)
})

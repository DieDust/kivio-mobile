import assert from 'node:assert/strict'
import test from 'node:test'
import { connectionResult, newConnection, setupOnly } from './connectionState'
import type { Host } from '../core/types'

const account = { email: 'home@example.invalid', relay: 'https://relay.example.invalid' }
const start = { account: null, hosts: [] }
const pc = (key: string, status: Host['status'] = 'online') => ({
  key,
  status,
  kind: 'link' as const,
  label: 'Mac',
  environmentId: key + '-environment',
})
const catalog = (...hosts: ReturnType<typeof pc>[]) => ({ hosts, account })

test('first launch, sign-in alone, existing devices and normal reconnections never announce new access', () => {
  assert.equal(newConnection(start, catalog()), undefined)
  assert.equal(newConnection(catalog(pc('a', 'offline')), catalog(pc('a'))), undefined)
  assert.equal(connectionResult(undefined, catalog(pc('a'))), undefined)
})

test('newly discovered host waits for approval, ignores an existing namesake and matches only its own registration', () => {
  const old = pc('a')
  const next = pc('b', 'connecting')
  const attempt = newConnection(catalog(old), catalog(old, next))
  assert.equal(connectionResult(attempt, catalog(old, next))?.connected, null)
  assert.equal(connectionResult(attempt, catalog(old, pc('b', 'approval')))?.connected, null)
  assert.equal(connectionResult(attempt, catalog(old, pc('b')))?.connected?.key, 'b')
  assert.equal(connectionResult(attempt, catalog(old)), undefined)
  assert.equal(connectionResult(attempt, catalog({ ...pc('b'), environmentId: 'other' })), undefined)
})

test('a change of account, relay, access or connectivity invalidates the pending confirmation', () => {
  const phone = pc('a')
  const attempt = newConnection(start, catalog(phone))
  for (const other of [
    null,
    { ...account, email: 'new@example.invalid' },
    { ...account, relay: 'https://other.example.invalid' },
  ])
    assert.equal(connectionResult(attempt, { hosts: [phone], account: other }), undefined)
  for (const status of ['offline', 'upgrade', 'login', 'revoked'] as const)
    assert.equal(connectionResult(attempt, catalog(pc('a', status))), undefined)
})

test('pairing a direct host checks registration and environment independently of Link', () => {
  const direct = { ...pc('b'), kind: 'direct' as const }
  const target = { id: 'b', environmentId: direct.environmentId }
  const after = { hosts: [pc('a'), direct], account }
  assert.equal(newConnection(start, catalog(pc('b')), target), undefined)
  assert.equal(newConnection(start, after, { ...target, environmentId: 'different' }), undefined)
  const pending = newConnection(start, after, target)
  assert.equal(connectionResult(pending, { ...after, account: null })?.connected?.key, 'b')
})

test('unpaired screens hide blank navigation, preserving any existing computer with usable data', () => {
  assert.ok(setupOnly([]))
  assert.ok(setupOnly([pc('a', 'approval'), pc('b', 'connecting')]))
  assert.equal(setupOnly([pc('a', 'approval'), pc('b')]), false)
  assert.equal(setupOnly([{ status: 'connecting', lastSync: 123 }]), false)
  assert.equal(setupOnly([{ status: 'offline', lastSync: 123 }]), false)
})

import assert from 'node:assert/strict'
import test from 'node:test'
import { disclosureMotion } from './disclosureMotion'

test('history and an expanded region keep natural layout after entry', () => {
  assert.equal(disclosureMotion('measure', true, false), 'wait')
  assert.equal(disclosureMotion('fixed', true, false), 'expand')
  assert.equal(disclosureMotion('natural', true, false), 'rest')
  assert.equal(disclosureMotion('natural', true, true), 'rest')
})

test('closing freezes the latest natural height once, reversing keeps the in-flight size', () => {
  assert.equal(disclosureMotion('natural', false, false), 'pin')
  assert.equal(disclosureMotion('fixed', false, false), 'collapse')
  assert.equal(disclosureMotion('fixed', true, false), 'expand')
  assert.equal(disclosureMotion('fixed', false, false), 'collapse')
  assert.equal(disclosureMotion('measure', false, false), 'remove')
})

test('reduced motion never starts or holds an exit animation', () => {
  for (const layout of ['measure', 'fixed', 'natural'] as const) {
    assert.equal(disclosureMotion(layout, false, true), 'remove')
    assert.equal(disclosureMotion(layout, true, true), layout === 'natural' ? 'rest' : 'reveal')
  }
})

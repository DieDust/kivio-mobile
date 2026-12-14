import assert from 'node:assert/strict'
import test from 'node:test'
import { demoStep, type DemoState } from './demoState'

test('offline preview waits for an explicit answer and lets the user revise it before submitting', () => {
  const start: DemoState = { step: 'question' }
  assert.equal(demoStep(start, 'submit'), start)
  const first = demoStep(start, { choose: 'progress' })
  const revised = demoStep(first, { choose: 'next' })
  assert.deepEqual(revised, { step: 'question', answer: 'next' })
  assert.deepEqual(demoStep(revised, 'submit'), { step: 'result', answer: 'next' })
})

test('repeated taps keep the same sample result until retry resets the selection', () => {
  const selected = demoStep({ step: 'question' }, { choose: 'progress' })
  const done = demoStep(selected, 'submit')
  assert.deepEqual(done, { step: 'result', answer: 'progress' })
  assert.equal(demoStep(done, 'submit'), done)
  assert.equal(demoStep(done, { choose: 'next' }), done)
  const fresh = demoStep(done, 'retry')
  assert.deepEqual(fresh, { step: 'question' })
  assert.equal(demoStep(fresh, 'submit'), fresh)
})

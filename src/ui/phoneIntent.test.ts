import assert from 'node:assert/strict'
import test from 'node:test'
import { requiresReview } from './phoneIntent'
test('external attachments always require confirmation, full only relaxes local actions', () => {
  for (const level of ['always', 'sensitive', 'full']) assert.ok(requiresReview(level, true, true))
  assert.ok(requiresReview('always', false, false))
  assert.equal(requiresReview('sensitive', false, false), false)
})

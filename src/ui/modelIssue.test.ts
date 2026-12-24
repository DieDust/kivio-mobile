import test from 'node:test'
import assert from 'node:assert/strict'
import { responseIssue } from './modelIssue'

test('model list failures expose only known categories and never raw gateway content', () => {
  for (const [code, expected] of Object.entries({
    auth: '鉴权', limit: '额度', timeout: '超时', network: '网络', service: '暂时不可用',
  })) {
    const raw = JSON.stringify({ error: code, reason: 'untrusted diagnostic' })
    const issue = responseIssue(raw)!
    assert.equal(issue.code, code)
    assert.ok(issue.label((zh) => zh).includes(expected))
    assert.ok(!issue.label((_, en) => en).includes('untrusted'))
  }
  for (const raw of [undefined, '', 'oops', 'null', '{"error":"__proto__"}', '{"error":"upstream text"}', '{"models":[]}'])
    assert.equal(responseIssue(raw), undefined)
})

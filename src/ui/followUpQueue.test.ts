import assert from 'node:assert/strict'
import test from 'node:test'
import {
  clearFollowUpScope,
  enqueueFollowUp,
  extractQuotablePassages,
  followUpScope,
  formatQuotedMarkdown,
  getQueuedFollowUps,
  moveQueuedFollowUp,
  pruneFollowUpScopes,
  removeQueuedFollowUp,
  requeueFrontFollowUp,
  resolveSendPresentation,
} from './followUpQueue'

test('send presentation keeps stop on empty running composer and switches to actionable queue/interrupt when typing', () => {
  // Running + empty draft -> Stop button
  assert.deepEqual(
    resolveSendPresentation({
      running: true,
      canStop: true,
      canQueueWhileRunning: true,
      hasContent: false,
      eligibleWhenIdle: false,
      busy: false,
      recording: false,
      editingFiles: false,
    }),
    { role: 'stop', enabled: true, canInterruptAndSend: false },
  )

  // Running + user typed follow-up -> Queue button enabled + interrupt-and-send offered!
  assert.deepEqual(
    resolveSendPresentation({
      running: true,
      canStop: true,
      canQueueWhileRunning: true,
      hasContent: true,
      eligibleWhenIdle: false,
      busy: false,
      recording: false,
      editingFiles: false,
    }),
    { role: 'queue', enabled: true, canInterruptAndSend: true },
  )

  // Idle + has draft -> Standard Send button
  assert.deepEqual(
    resolveSendPresentation({
      running: false,
      canStop: false,
      canQueueWhileRunning: true,
      hasContent: true,
      eligibleWhenIdle: true,
      busy: false,
      recording: false,
      editingFiles: false,
    }),
    { role: 'send', enabled: true, canInterruptAndSend: false },
  )
})

test('follow-up queue preserves FIFO order, reordering, front requeue on transient error, and environment isolation', () => {
  const scopeA = followUpScope('host1', 'envA', 'chat1')
  const scopeB = followUpScope('host1', 'envB', 'chat1')
  clearFollowUpScope(scopeA)
  clearFollowUpScope(scopeB)

  const first = enqueueFollowUp(scopeA, { id: 'q1', text: '先检查类型检查' })
  const second = enqueueFollowUp(scopeA, { id: 'q2', text: '再补齐单元测试' })
  assert.equal(getQueuedFollowUps(scopeA).length, 2)
  assert.equal(getQueuedFollowUps(scopeB).length, 0)

  moveQueuedFollowUp(scopeA, second.id, 'up')
  assert.deepEqual(
    getQueuedFollowUps(scopeA).map((x) => x.id),
    ['q2', 'q1'],
  )

  const popped = removeQueuedFollowUp(scopeA, 'q2')
  assert.equal(popped?.text, '再补齐单元测试')
  assert.deepEqual(
    getQueuedFollowUps(scopeA).map((x) => x.id),
    ['q1'],
  )

  // Transient dispatch failure restores item at the head without duplicating
  requeueFrontFollowUp(scopeA, popped!)
  requeueFrontFollowUp(scopeA, popped!)
  assert.deepEqual(
    getQueuedFollowUps(scopeA).map((x) => x.id),
    ['q2', 'q1'],
  )

  // Pruning revoked environment clears scopeA while preserving valid pairs
  enqueueFollowUp(scopeB, { id: 'qb', text: '另一环境消息' })
  pruneFollowUpScopes(new Set(['host1\u0000envB']))
  assert.equal(getQueuedFollowUps(scopeA).length, 0)
  assert.equal(getQueuedFollowUps(scopeB).length, 1)
  clearFollowUpScope(scopeB)
  assert.equal(first.id, 'q1')
})

test('extractQuotablePassages separates prose paragraphs and fenced code blocks cleanly', () => {
  const md = [
    '## 诊断结论',
    '',
    '输入框直接受控在外部存储上导致中文拼音组词被打断。',
    '',
    '```ts',
    'const { text, edit, flush } = useDraft(host, id)',
    '```',
    '',
    '同时修复了倒序列表滚动锚定冲突。',
  ].join('\n')

  const passages = extractQuotablePassages(md)
  assert.equal(passages.length, 4)
  assert.equal(passages[0]?.text, '诊断结论')
  assert.equal(passages[2]?.kind, 'code')
  assert.equal(passages[2]?.label, 'ts')
  assert.equal(
    formatQuotedMarkdown('第一行\n第二行'),
    '> 第一行\n> 第二行',
  )
})

import assert from 'node:assert/strict'
import test from 'node:test'
import {
  canEnqueueFollowUp,
  canInjectFollowUp,
  acknowledgeRestoredFollowUps,
  editableFollowUp,
  reconcileFollowUps,
  restoreFollowUp,
  offerFollowUp,
  pauseFollowUp,
  readyFollowUp,
  prioritizeFollowUp,
  clearFollowUpScope,
  deviceFollowUpHostKey,
  deviceFollowUpScope,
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

test('guidance sends the chosen item first without losing or reordering other messages', (t) => {
  const scope = followUpScope('lab-pc', 'qa', 'guidance')
  t.after(() => clearFollowUpScope(scope))
  enqueueFollowUp(scope, { id: '1', text: 'a' })
  enqueueFollowUp(scope, { id: '2', text: 'b' })
  enqueueFollowUp(scope, { id: '3', text: 'c' }, 'interrupt')
  const ids = () => getQueuedFollowUps(scope).map((x) => x.id)
  assert.deepEqual(ids(), ['3','1','2'])
  assert.equal(prioritizeFollowUp(scope,'missing'), false)
  assert.equal(prioritizeFollowUp(scope,'2'), true)
  assert.deepEqual(ids(), ['2','3','1'])
  for (let i = 4; i <= 12; ++i) {
    assert.equal(canEnqueueFollowUp(scope), true)
    enqueueFollowUp(scope, { id: String(i), text: String(i) })
  }
  assert.equal(canEnqueueFollowUp(scope), false)
  assert.throws(() => enqueueFollowUp(scope, { text: 'overflow' }, 'interrupt'), /QUEUE_FULL/)
  assert.deepEqual(ids().slice(-2), ['11', '12'])
  removeQueuedFollowUp(scope,'2')
  assert.equal(canEnqueueFollowUp(scope), true)
  assert.equal(ids()[0], '3')
})

test('restoring a failed send after another message filled its slot never evicts a queued item', (t) => {
  const scope = 'failed-while-full'
  t.after(() => clearFollowUpScope(scope))
  for (let i = 0; i < 12; i++) enqueueFollowUp(scope, { text: String(i), id: String(i) })
  const removed = removeQueuedFollowUp(scope, '0')!
  const tail = enqueueFollowUp(scope, { text: 'new' })
  requeueFrontFollowUp(scope, { ...removed, host: 'paused' })
  assert.equal(getQueuedFollowUps(scope).length, 13)
  assert.equal(readyFollowUp(getQueuedFollowUps(scope)), undefined)
  assert.equal(getQueuedFollowUps(scope).at(-1), tail)
  assert.equal(canEnqueueFollowUp(scope), false)
})

test('a rejected stop pauses its own priority message and cannot corrupt a later replacement', (t) => {
  const scope = 'stop-rejected'
  t.after(() => clearFollowUpScope(scope))
  const later = enqueueFollowUp(scope, { text: 'later' })
  const priority = enqueueFollowUp(scope, { text: 'now' }, 'interrupt')
  pauseFollowUp(scope, priority)
  assert.equal(readyFollowUp(getQueuedFollowUps(scope)), undefined)
  assert.equal(removeQueuedFollowUp(scope, priority.id)?.host, 'paused')
  const retry = enqueueFollowUp(scope, { id: priority.id, text: 'retry' }, 'interrupt')
  pauseFollowUp(scope, priority)
  assert.deepEqual(getQueuedFollowUps(scope), [retry, later])
})

test('built-in turns defer disk attachments, external sessions can accept them, skills use normal sends', () => {
  const uploads = [{ name: 'note.txt', mimeType: 'text/plain', base64: 'YQ==' }]
  for (const agent of ['builtin', 'chat']) {
    assert.equal(canInjectFollowUp(agent, { uploads }), false)
    assert.equal(canInjectFollowUp(agent, { uploads: [] }), true)
  }
  assert.equal(canInjectFollowUp('codex', { uploads }), true)
  assert.equal(canInjectFollowUp('codex', { uploads: [], skillId: 'skill' }), false)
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

test('deviceFollowUpScope shares active-turn queue across verified Direct/Link routes of the same device and isolates mismatched or unverified routes', () => {
  const directRoute = { key: 'direct-1', environmentId: 'env-shared', hostKeyId: 'pin-abc', status: 'online' }
  const linkRoute = { key: 'link-1', environmentId: 'env-shared', hostKeyId: 'pin-abc', status: 'online' }
  const mismatchedRoute = { key: 'link-bad', environmentId: 'env-shared', hostKeyId: 'pin-abc', status: 'mismatch' }

  const directScope = deviceFollowUpScope(directRoute, 'chat-42')
  const linkScope = deviceFollowUpScope(linkRoute, 'chat-42')
  const mismatchScope = deviceFollowUpScope(mismatchedRoute, 'chat-42')
  clearFollowUpScope(directScope)
  clearFollowUpScope(mismatchScope)

  assert.equal(directScope, linkScope)
  assert.notEqual(directScope, mismatchScope)

  enqueueFollowUp(directScope, { id: 'q_failover', text: 'Wi-Fi 切蜂窝后继续发送' })
  assert.equal(getQueuedFollowUps(linkScope)[0]?.text, 'Wi-Fi 切蜂窝后继续发送')

  // Removing directRoute while linkRoute remains keeps the logical device queue alive
  pruneFollowUpScopes(
    new Set([
      `${linkRoute.key}\u0000${linkRoute.environmentId}`,
      `${deviceFollowUpHostKey(linkRoute)}\u0000${linkRoute.environmentId}`,
    ]),
  )
  assert.equal(getQueuedFollowUps(linkScope).length, 1)

  // Once all routes of the logical device are removed, pruning clears the queue
  pruneFollowUpScopes(new Set())
  assert.equal(getQueuedFollowUps(linkScope).length, 0)
})

const steer = { runId: 'run', mode: 'steer' } as const
const queue = { runId: 'run', mode: 'queue' } as const
const receipt = (id: string, mode: 'steer' | 'queue' = 'steer') => {
  const name = mode === 'steer' ? 'user_steer' : 'user_follow_up'
  return {
    tools: [{
      id: 'native-card',
      name,
      source: 'native',
      status: 'success',
      structured: { type: name, [mode === 'steer' ? 'steer_id' : 'followUpId']: id },
    }],
  }
}

test('guidance reserves its local entry until a matching native history receipt arrives', async () => {
  const scope = 'receipt'
  const item = enqueueFollowUp(scope, { text: 'Change the output' })
  const send = offerFollowUp(scope, item, async (id) => id === item.id, steer)
  const reserved = getQueuedFollowUps(scope)[0]!
  assert.equal(reserved.host, 'pending')
  assert.equal(readyFollowUp(getQueuedFollowUps(scope)), undefined)
  assert.equal(removeQueuedFollowUp(scope, item.id), undefined)
  assert.equal(prioritizeFollowUp(scope, item.id), false)
  const duplicate = offerFollowUp(scope, item, () => assert.fail('duplicate RPC'), steer)
  const next = enqueueFollowUp(scope, { text: 'Follow-up' })
  assert.equal(await send, 'accepted')
  assert.equal(await duplicate, 'stale')
  assert.equal(getQueuedFollowUps(scope)[0]?.host, 'submitted')
  assert.equal(removeQueuedFollowUp(scope, item.id), undefined)
  reconcileFollowUps(scope, [receipt(item.id)], 'run', false)
  assert.deepEqual(getQueuedFollowUps(scope), [next])
  clearFollowUpScope(scope)
})

test('only explicit refusal allows automatic queue delivery', async () => {
  const scope = 'refusal'
  const item = enqueueFollowUp(scope, { text: 'Please continue' })
  assert.equal(await offerFollowUp(scope, item, async () => false, queue), 'queued')
  assert.equal(readyFollowUp(getQueuedFollowUps(scope)), item)
  assert.equal(await offerFollowUp(scope, item, async () => { throw new Error('timeout') }, queue), 'uncertain')
  assert.equal(readyFollowUp(getQueuedFollowUps(scope)), undefined)
  const reserved = getQueuedFollowUps(scope)[0]!
  assert.equal(reserved.host, 'uncertain')
  assert.equal(await offerFollowUp(scope, reserved, () => assert.fail('duplicate RPC'), steer), 'stale')
  assert.equal(removeQueuedFollowUp(scope, item.id)?.text, item.text)
  assert.equal(getQueuedFollowUps(scope).length, 0)
})

test('a turn change before injection pauses the original text and files until manually restored', async () => {
  for (const offered of [steer, queue]) {
    const scope = 'paused-upload-' + offered.mode
    const file = { name: 'screen.png', mimeType: 'image/png', base64: 'YQ==' }
    const item = enqueueFollowUp(scope, { text: 'For the original turn', uploads: [file] })
    const sending = offerFollowUp(scope, item, async () => { throw new Error('FOLLOW_UP_TURN_CHANGED') }, offered)
    assert.equal(await sending, 'paused')
    const paused = getQueuedFollowUps(scope)[0]!
    assert.equal(paused.host, 'paused')
    assert.equal(paused.offered, undefined)
    assert.equal(editableFollowUp(paused), true)
    reconcileFollowUps(scope, [receipt(item.id, offered.mode)], 'other-turn', false)
    reconcileFollowUps(scope, [], undefined, true)
    assert.equal(readyFollowUp(getQueuedFollowUps(scope)), undefined)
    assert.equal(await restoreFollowUp(scope, item.id, async (draft) => {
      assert.equal(draft.text, item.text)
      assert.deepEqual(draft.uploads, [file])
    }), true)
    assert.deepEqual(getQueuedFollowUps(scope), [])
    clearFollowUpScope(scope)
  }
})

test('a late receipt cannot remove a new draft or restore a cleared one', async () => {
  const scope = 'cleared'
  const item = enqueueFollowUp(scope, { id: 'same', text: 'first' })
  const send = offerFollowUp(scope, item, async () => false, queue)
  clearFollowUpScope(scope)
  const replacement = enqueueFollowUp(scope, { id: 'same', text: 'second' })
  assert.equal(await send, 'stale')
  assert.deepEqual(getQueuedFollowUps(scope), [replacement])
  clearFollowUpScope(scope)
})

test('same text is tracked by injection ID and device, including late and early history receipts', async (t) => {
  const one = followUpScope('a', 'local', 'thread')
  const two = followUpScope('b', 'local', 'thread')
  t.after(() => {
    clearFollowUpScope(one)
    clearFollowUpScope(two)
  })
  const first = enqueueFollowUp(one, { text: 'repeat' })
  const second = enqueueFollowUp(one, { text: 'repeat' })
  const other = enqueueFollowUp(two, { text: 'repeat', id: first.id })
  await offerFollowUp(one, first, async () => true, queue)
  await offerFollowUp(one, second, async () => true, steer)
  await offerFollowUp(two, other, async () => true, queue)

  const fake = receipt(second.id)
  fake.tools[0]!.source = 'mcp'
  reconcileFollowUps(one, [receipt(first.id, 'queue'), fake, receipt(second.id, 'queue')], 'run', false)
  assert.deepEqual(getQueuedFollowUps(one).map((x) => x.id), [second.id])
  assert.equal(getQueuedFollowUps(two)[0]?.host, 'submitted')
  reconcileFollowUps(one, [], undefined, false)
  assert.equal(getQueuedFollowUps(one)[0]?.host, 'submitted')
  reconcileFollowUps(one, [], undefined, true)
  assert.equal(getQueuedFollowUps(one)[0]?.host, 'uncertain')
  assert.equal(readyFollowUp(getQueuedFollowUps(one)), undefined)

  const priority = enqueueFollowUp(one, { text: 'now' }, 'interrupt')
  assert.equal(readyFollowUp(getQueuedFollowUps(one)), priority)
  reconcileFollowUps(one, [receipt(second.id)], undefined, true)
  assert.deepEqual(getQueuedFollowUps(one), [priority])
  const early = offerFollowUp(one, priority, async () => true, steer)
  reconcileFollowUps(one, [receipt(priority.id)], 'run', false)
  assert.equal(await early, 'stale')
  assert.equal(getQueuedFollowUps(one).length, 0)
  reconcileFollowUps(two, [], 'next-run', false)
  assert.equal(getQueuedFollowUps(two)[0]?.host, 'uncertain')
})

test('failed attachment restoration preserves the original, blocks auto-send and supports retry', async (t) => {
  const scope = 'restore-files'
  t.after(() => clearFollowUpScope(scope))
  const uploads = [{ name: 'one.txt', mimeType: 'text/plain', base64: 'YWJj' }]
  const item = enqueueFollowUp(scope, { text: 'retry', uploads })
  await assert.rejects(
    restoreFollowUp(scope, item.id, async () => {
      assert.equal(removeQueuedFollowUp(scope, item.id), undefined)
      assert.equal(readyFollowUp(getQueuedFollowUps(scope)), undefined)
      throw Error('STORAGE')
    }),
    /STORAGE/,
  )
  const retained = getQueuedFollowUps(scope)[0]!
  assert.equal(editableFollowUp(retained), true)
  assert.deepEqual(retained.uploads, uploads)
  assert.equal(readyFollowUp(getQueuedFollowUps(scope)), undefined)
  const restored = await restoreFollowUp(scope, item.id, async (entry) => {
    assert.equal(entry.text, 'retry')
    assert.deepEqual(entry.uploads, uploads)
  })
  assert.equal(restored, true)
  assert.equal(getQueuedFollowUps(scope).length, 0)
})

test('native queued-text recovery consumes one matching offered text, never attachments or ordinary drafts', async (t) => {
  const scope = 'restore-native'
  t.after(() => clearFollowUpScope(scope))
  const item = enqueueFollowUp(scope, { text: 'same' })
  const file = enqueueFollowUp(scope, {
    text: 'same',
    uploads: [{ name: 'one.txt', mimeType: 'text/plain', base64: 'YQ==' }],
  })
  const next = enqueueFollowUp(scope, { text: 'same' })
  const local = enqueueFollowUp(scope, { text: 'same' })
  for (const entry of [item, file, next]) await offerFollowUp(scope, entry, async () => true, queue)
  acknowledgeRestoredFollowUps(scope, ['same'])
  assert.deepEqual(getQueuedFollowUps(scope).map((x) => x.id), [file.id, next.id, local.id])
  acknowledgeRestoredFollowUps(scope, ['same', 'same'])
  assert.deepEqual(getQueuedFollowUps(scope).map((x) => x.id), [file.id, local.id])
})

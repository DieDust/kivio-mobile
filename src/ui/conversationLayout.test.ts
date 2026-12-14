import assert from 'node:assert/strict'
import test from 'node:test'
import type { Pending } from '../core/types'
import { keepAnswer, readAnswer } from './answerMemory'
import {
  formKey,
  messageGap,
  requestHeight,
  requestKey,
  requestSelection,
  revealField,
  toolLabel,
  toolSteps,
} from './conversationLayout'

test('new turns separate from replies and adjacent message parts', () => {
  assert.equal(messageGap('user', 'assistant'), 20)
  assert.equal(messageGap('assistant', 'user'), 12)
  assert.equal(messageGap('assistant', 'assistant'), 8)
  assert.equal(messageGap('user'), 8)
})

test('collapsed tools use host names and retain a late failure without exposing arguments or output', () => {
  const tools = [
    { id: '1', name: 'read_file', status: 'completed', arguments: 'private' },
    { id: '2', name: 'list_files', status: 'running' },
    { id: '3', name: 'write_file', status: 'denied', output: 'private' },
    { id: '4', name: 'check', status: 'done', error: 'private' },
  ]
  assert.deepEqual(toolSteps(tools.slice(0, 2)), {
    names: ['read_file', 'list_files'],
    failures: 0,
    more: false,
  })
  assert.deepEqual(toolSteps(tools), { names: ['write_file', 'check'], failures: 2, more: false })
  assert.equal(toolSteps([...tools, { id: '5', name: 'x', status: 'ERROR' }]).more, true)
})

test('one known tool gets a plain name, one unknown tool keeps its name, with failures explicit', () => {
  const tool = { id: 'id', name: 'ask_user', status: 'running' }
  const zh = (text: string) => text
  assert.equal(toolLabel(1, toolSteps([tool]), zh), '询问用户')
  assert.equal(toolLabel(1, toolSteps([{ ...tool, status: 'failed' }]), zh), '询问用户 · 失败')
  assert.equal(toolLabel(1, toolSteps([{ ...tool, name: 'custom_app' }]), zh), 'custom_app')
  assert.equal(
    toolLabel(1, toolSteps([tool]), (_, en) => en),
    'Ask user',
  )
})

test('large text with a 236dp pane above the keyboard leaves a visible input and pinned submit', () => {
  const height = requestHeight(236, 2, true, 48)
  assert.equal(height + 12, 236)
  assert.ok(height - 48 - 76 >= 2 * 24 + 22)
  assert.ok(requestHeight(483, 2, false, 48) <= 483 - 2 * 48 - 12)
  assert.ok(requestHeight(756, 1, false, 48) <= (756 * 2) / 3)
  assert.equal(requestHeight(0, 1, false, 44), 0)
})

test('only the normal question scroller follows the focused field on IME resize', () => {
  assert.equal(revealField(0, 108, 100, 340, 60), 198)
  assert.equal(revealField(198, 108, 100, 142, 60), 198)
  assert.equal(revealField(198, 108, 100, 94, 60), 178)
  assert.equal(revealField(8, 108, 100, 42, 60), 0)
  assert.equal(revealField(80, 108, 0, 288, 60), 80)
})

test('switch and fold preserve the chosen request without expanding a replacement for a stale request', () => {
  const keys = ['one', 'two', 'three']
  assert.deepEqual(requestSelection(keys, 'three'), { expanded: true, selected: 'three', next: 'one' })
  assert.deepEqual(requestSelection(keys, undefined, 'two'), {
    expanded: false,
    selected: 'two',
    next: 'three',
  })
  assert.deepEqual(requestSelection(['two'], 'one', 'one'), {
    expanded: false,
    selected: 'two',
    next: undefined,
  })
  assert.equal(requestSelection([]).selected, undefined)
})

function question(): Pending {
  return {
    ownerKey: 'a',
    kind: 'input',
    conversationId: 'c',
    interactionId: 'p',
    runId: 'r',
    createdAt: 5,
    questions: [
      {
        id: 'q',
        prompt: 'Test network switching?',
        options: [{ id: 'wifi', label: 'Wi-Fi only', description: null }],
        allowCustom: true,
        allowMultiple: false,
      },
    ],
  }
}

const host = { key: 'a', environmentId: 'env', writable: true, status: 'online' as const }
const draft = { answers: { q: { customText: 'Check Wi-Fi first' } }, other: new Set(['q']) }

test('local form identity survives refresh but changes with option meaning, authorization and prompt', () => {
  const p = question()
  const key = requestKey(host, p)
  const form = formKey(key, p)
  const refreshed = question()
  assert.equal(formKey(key, refreshed), form)
  refreshed.questions![0].options[0].label = 'Cellular only'
  assert.notEqual(formKey(key, refreshed), form)
  refreshed.questions![0].prompt = 'Changed'
  assert.notEqual(formKey(key, refreshed), form)
  assert.notEqual(requestKey({ ...host, environmentId: 'other' }, p), key)
  assert.notEqual(requestKey(host, { ...p, runId: 'other' }), key)
})

test('returning to the live request restores ordinary answers only until expiry or submission', () => {
  const p = question()
  const h = { ...host, pending: [p] }
  keepAnswer(h, p, draft, 0)
  assert.equal(readAnswer(h, p, 10), draft)
  assert.equal(readAnswer(h, p, 600_000), undefined)
  assert.equal(readAnswer({ ...h, environmentId: 'other' }, p, 10), undefined)
  assert.equal(readAnswer({ ...h, key: 'other' }, p, 10), undefined)
  assert.equal(readAnswer({ ...h, status: 'revoked' }, p, 10), undefined)
  assert.equal(readAnswer({ ...h, pending: [] }, p, 10), undefined)
  const replacement = question()
  assert.equal(readAnswer({ ...h, pending: [replacement] }, replacement, 10), undefined)
  keepAnswer(h, p)
  assert.equal(readAnswer(h, p, 10), undefined)
})

test('secrets, approvals and private-looking text are excluded from answer restoration', () => {
  const secret = question()
  secret.questions![0].isSecret = true
  for (const p of [
    secret,
    { ...question(), sensitivity: 'high' },
    { ...question(), kind: 'approval' as const },
  ]) {
    const h = { ...host, pending: [p] }
    keepAnswer(h, p, draft)
    assert.equal(readAnswer(h, p), undefined)
  }
  const p = question()
  const h = { ...host, pending: [p] }
  keepAnswer(h, p, draft)
  keepAnswer(h, p, { ...draft, answers: { q: { customText: 'token=private' } } })
  assert.equal(readAnswer(h, p), undefined)
})

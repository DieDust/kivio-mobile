import assert from 'node:assert/strict'
import test from 'node:test'
import { memorySources, outstandingGoals, phoneTaskTurn, remainingDraft, resultFirst, reviewWebResult, taskSurface } from './phoneTaskTurn'

const zh = (value: string) => value
const en = (_: string, value: string) => value
const webResult = '网页 · 当前版本 1.2.3\nhttps://example.org/releases'
const turn = { prompt: '查网页和 X', task: 't1', text: webResult + '\n\n正在执行手机任务…', webResult }
const device = { background: '打开 X', taskKey: 't1' }

test('settled replies lead with the result, reviews and live actions keep the existing controls first', () => {
  const done = { ...turn, reported: true, completed: true }
  assert.equal(resultFirst(done, false, false), true)
  assert.equal(resultFirst(done, true, false), false)
  assert.equal(resultFirst(done, false, true), false)
  assert.equal(resultFirst(turn, false, false), false)
  assert.equal(resultFirst({ ...done, error: 'partial' }, false, false), false)
  assert.equal(resultFirst({ ...done, action: { kind: 'desktop', label: 'Review', value: '' } }, false, false), false)
})

test('show only remaining goals after partial receipt and never replay a message', () => {
  const first = { app: 'Web', goal: 'Aurora', state: 'done' as const }
  const second = { app: 'Web', goal: 'Borealis', state: 'pending' as const }
  const partial = { ...turn, reported: true, completed: false, checklist: [first, second] }
  assert.deepEqual(outstandingGoals(partial), [second])
  assert.deepEqual(outstandingGoals({ ...partial, messageOutcome: 'unverified' }), [])
  assert.deepEqual(outstandingGoals({ ...partial, privateResult: true }), [])
  assert.deepEqual(outstandingGoals({ ...partial, activity: [{ kind: 'submit_text', state: 'sent' }] }), [])
  assert.deepEqual(outstandingGoals({ ...partial, completed: true }), [])
  assert.deepEqual(outstandingGoals({ ...partial, reported: false }), [])
  const retry = { ...partial, prompt: '对比 Aurora 和 Borealis', retryTask: true, recordId: 'reply' }
  const draft = remainingDraft(retry, zh)!
  assert.ok(draft.includes('Borealis') && !draft.includes('Aurora'))
  assert.equal(remainingDraft({ ...retry, prompt: '查版本' }, zh), undefined)
  assert.equal(remainingDraft({ ...retry, messageOutcome: 'unverified' }, zh), undefined)
  assert.equal(remainingDraft({ ...retry, checklist: [first, second, second] }, zh), undefined)
})

test('memory source summaries contain categories and counts only on settled public records', () => {
  const item = { prompt: 'demo', recordId: 'r', memoryUse: { manual: true, notes: 2, preferences: true, title: 'private' } }
  assert.equal(memorySources(item, zh), '手动记忆 · 表达偏好 · 2 条笔记')
  assert.equal(memorySources({ ...item, privateResult: true }, zh), '')
  assert.equal(memorySources({ ...item, task: 'pending' }, zh), '')
  assert.equal(memorySources({ ...item, memoryUse: { method: true } }, en), 'App reading method')
  assert.equal(memorySources({ ...item, memoryUse: { notes: -4 } }, zh), '')
})

test('only a visible question for this paused turn replaces the duplicate controls', () => {
  const paused = { ...device, taskPhase: 'paused' as const }
  assert.equal(taskSurface(paused, [turn], true, 't1'), 'review')
  assert.equal(taskSurface(paused, [turn], true), 'review')
  assert.equal(taskSurface(paused, [turn], false, 't1'), 'inline')
  assert.equal(taskSurface(paused, [turn], false, 'old'), 'toolbar')
  assert.equal(taskSurface(paused, [{ ...turn, task: 'other' }], true, 't1'), 'toolbar')
  assert.equal(taskSurface(paused, [{ ...turn, reported: true }], true), 'toolbar')
  assert.equal(taskSurface({ ...paused, taskKey: undefined }, [turn], true), 'toolbar')
  for (const taskPhase of ['running', 'permission'] as const) {
    assert.equal(taskSurface({ ...device, taskPhase }, [turn], true, 't1'), 'toolbar')
  }
  assert.equal(taskSurface({}, [turn], true), undefined)
})

test('a live display card owns progress while the same turn keeps its web result once', () => {
  for (const taskPhase of ['running', 'permission', 'paused'] as const) {
    const shown = phoneTaskTurn(turn, { ...device, taskPhase }, true, zh)
    assert.equal(shown.text, webResult)
    assert.equal(reviewWebResult(shown, false), undefined)
  }
  assert.equal(turn.text, webResult + '\n\n正在执行手机任务…')
})

test('without a display card the web answer precedes the current localized status', () => {
  assert.equal(phoneTaskTurn(turn, device, false, zh).text, webResult + '\n\n正在后台处理…')
  assert.equal(phoneTaskTurn(turn, { ...device, taskPhase: 'paused' }, false, en).text,
    webResult + '\n\nPaused. Resume from the task notification.')
  assert.equal(phoneTaskTurn(turn, { ...device, taskPhase: 'permission' }, false, zh).text,
    webResult + '\n\n需要你允许使用当前模型。点任务通知继续。')
})

test('a review card can show web evidence before launch and relinquishes it when the display takes over', () => {
  const setup = { prompt: turn.prompt, text: webResult + '\n\n在主屏继续？', webResult }
  assert.equal(phoneTaskTurn(setup, device, false, zh), setup)
  assert.equal(reviewWebResult(setup, true), webResult)
  assert.equal(reviewWebResult(setup, false), undefined)
  const started = phoneTaskTurn(turn, device, false, zh)
  assert.equal(reviewWebResult(started, true), webResult)
  assert.equal(reviewWebResult(started, false), undefined)
  assert.equal(phoneTaskTurn(started, device, true, zh).text, webResult)
})

test('final, unrelated and detached turns preserve the native answer without another web result', () => {
  const final = { ...turn, webResult: undefined, text: webResult + '\n\nX · 未核实', reported: true, completed: false }
  assert.equal(phoneTaskTurn(final, device, true, zh), final)
  assert.equal(reviewWebResult(final, true), undefined)
  assert.equal(phoneTaskTurn(turn, { ...device, taskKey: 'other' }, true, zh), turn)
  assert.equal(phoneTaskTurn(turn, { taskKey: turn.task }, false, zh), turn)
})

test('the device explanation belongs to the native question once, and returns to the transcript on dismissal', () => {
  const detail = 'X 上找到 Ardia 官方账号，未找到搜索框。请接管继续查找。'
  const evidence = 'Ardia 1.2.3 · 2026-12-22\nhttps://github.com/example/ardia/releases/tag/v1.2.3'
  const final = {
    ...turn, reported: true, completed: false,
    activity: [{ kind: 'search', state: 'done' as const }],
    text: evidence + '\n\n' + detail, webResult: evidence,
  }
  assert.equal(reviewWebResult(final, true), evidence)
  assert.equal(reviewWebResult(final, false), undefined)
  assert.equal(phoneTaskTurn(final, device, false, zh).text, evidence + '\n\n' + detail)
})

test('structured evidence retains all web and earlier app results without guessing paragraph boundaries', () => {
  const previous = webResult + '\n\nDocs\nhttps://example.org/docs\n\nReader · installed 1.2.0'
  const final = {
    ...turn, reported: true, completed: false,
    webResult: previous,
    text: previous + '\nX · No search field.\n\nWhere should I look next?',
  }
  assert.equal(reviewWebResult(final, true), previous)
  assert.equal(reviewWebResult({ ...final, webResult: '' }, true), undefined)
})

test('older joined receipts keep source paragraphs and preserve ambiguous reports', () => {
  const final = {
    prompt: turn.prompt,
    task: turn.task,
    text: webResult + '\n\nX · 未找到匹配的帖子',
    reported: true,
    completed: false,
    activity: [{ kind: 'search', state: 'done' as const }],
  }
  assert.equal(reviewWebResult(final, true), webResult)
  const inApp = { kind: 'search', state: 'sent' as const, target: 'X', queries: ['Ardia'] }
  assert.equal(reviewWebResult({ ...final, activity: [inApp] }, true), undefined)
  assert.equal(reviewWebResult({ ...final, activity: [...final.activity, inApp] }, true), webResult)
  const other = 'Docs\nhttps://example.org/docs'
  const two = { ...final, activity: [...final.activity, ...final.activity], text: other + '\n\n' + final.text }
  assert.equal(reviewWebResult(two, true), other + '\n\n' + webResult)
  assert.equal(reviewWebResult({ ...final, text: webResult }, true), webResult)
  const multiline = { ...final, text: final.text + '\n\nReader · 1.1' }
  assert.equal(reviewWebResult(multiline, true), multiline.text)
  const priorApp = {
    ...final,
    text: webResult + '\n\nReader · 1.1\nX · 未找到匹配的帖子',
    checklist: ['Web', 'Reader', 'X'].map(app => ({ app, goal: '查版本', state: app === 'X' ? 'pending' as const : 'done' as const })),
  }
  assert.equal(reviewWebResult(priorApp, true), priorApp.text)
  assert.equal(reviewWebResult(final, false), undefined)
  assert.equal(reviewWebResult({ ...final, activity: [{ kind: 'find_contact', state: 'failed' }] }, true), undefined)
})

test('no web result keeps the ordinary device-only card and fallback behavior', () => {
  const ordinary = { prompt: '打开 X', task: turn.task }
  assert.equal(phoneTaskTurn(ordinary, device, true, zh).text, '')
  assert.equal(phoneTaskTurn(ordinary, device, false, en).text, 'Working in the background…')
  assert.equal(reviewWebResult(ordinary, true), undefined)
})

import test from 'node:test'
import assert from 'node:assert/strict'
import {
  importClusters,
  effectiveSelection,
  chosen,
  plainTurns,
  splitTurns,
  readDesktopChat,
  importCopies,
  CopyProblem,
  type CopyRequest,
} from './desktopImport'
import { copyIntoApple, initialApplePrefs, restoreApplePrefs, upsertThread } from '../ui/applePreferences'
import type { Host, Thread, Message } from './types'
import type { ReadLibrary } from './libraryRemote'

const thread: Thread = { id: 'c1', title: '海风书店', projectId: 'x', updatedAt: 35, createdAt: 1 }
const host = {
  environmentId: 'pc',
  hostKeyId: 'identity1',
  key: 'direct',
  status: 'online',
  full: true,
  sets: [
    { id: 'x', name: '演出' },
    { id: 'empty', name: '新的一集' },
  ],
  projects: [{ id: 'x', name: '行程', workspaceRoot: 'private-root' }],
  threads: [
    thread,
    { ...thread, id: 'c2', projectId: undefined, setId: 'x' },
    { ...thread, id: 'c3', projectId: undefined },
    { ...thread, id: 'hidden', archived: true },
  ],
} as Host
const msg = (i: number) => ({
  id: 'msg-' + i,
  role: i % 2 ? 'assistant' : 'user',
  timestamp: 1,
  content: '正文 ' + i,
})
const start = {
  success: true,
  history_total: 8,
  history_start: 2,
  history_gap: { start: 4, end: 6 },
  history_source: 'server',
  conversation: {
    id: 'c1',
    project_id: 'x',
    revision: 2,
    title: '海风书店',
    agent_runtime: { kind: 'external' },
    updated_at: 636,
    messages: [msg(2), msg(3), msg(6), msg(7)],
  },
}
function reader(revision = 2): ReadLibrary {
  return async (command, args) => {
    assert.equal(args?.conversationId, 'c1')
    assert.equal(args?.deferToolResults, true)
    if (command === 'chat_get_conversation_window') {
      assert.equal(args?.markViewed, false)
      return start
    }
    assert.equal(command, 'chat_get_conversation_page')
    const n = Number(args?.before)
    assert.ok(n === 6 || n === 2)
    assert.equal(args?.after, n === 6 ? 4 : undefined)
    return {
      success: true,
      revision,
      history_source: 'server',
      start: n - 2,
      end: n,
      messages: [msg(n - 2), msg(n - 1)],
    }
  }
}
test('project and set ids may coincide without mixing members or PC identities', () => {
  const groups = importClusters(host)
  assert.equal(groups.length, 4)
  assert.equal(new Set(groups.map((g) => g.folder?.source)).size, 4)
  assert.ok(!JSON.stringify(groups).includes('private-root'))
  assert.deepEqual(
    chosen(groups, effectiveSelection(groups, { kind: 'project', id: 'x' })).map((g) => g.thread?.id),
    ['c1'],
  )
  assert.deepEqual(
    chosen(groups, effectiveSelection(groups, { kind: 'set', id: 'x' })).map((g) => g.thread?.id),
    ['c2'],
  )
  assert.equal(chosen(groups, effectiveSelection(groups, { kind: 'chat', id: 'c2' }))[0].folder?.name, '演出')
  assert.equal(chosen(groups, effectiveSelection(groups, { kind: 'set', id: 'empty' }))[0].thread, undefined)
  assert.equal(effectiveSelection(groups, { kind: 'chat', id: 'hidden' }).size, 0)
  assert.equal(groups[0].folder?.source, importClusters({ ...host, key: 'link' })[0].folder?.source)
  assert.notEqual(
    groups[0].folder?.source,
    importClusters({ ...host, hostKeyId: 'identity2' })[0].folder?.source,
  )
})
test('view-only RPC fills history gaps before oldest pages and binds each revision', async () => {
  let count = 0
  const chat = await readDesktopChat(host, { thread }, reader(), () => count++)
  assert.equal(count, 3)
  assert.equal(chat.length, 1)
  assert.equal(chat[0].turns.length, 4)
  assert.deepEqual(chat[0].turns[0], { prompt: '正文 0', text: '正文 1' })
  assert.deepEqual(chat[0].turns.at(-1), { prompt: '正文 6', text: '正文 7' })
  assert.deepEqual(chat, await readDesktopChat({ ...host, key: 'new route' }, { thread }, reader(), () => {}))
  await assert.rejects(
    readDesktopChat(host, { thread }, reader(3), () => {}),
    (e: unknown) => e instanceof CopyProblem && e.code === 'changed',
  )
  await assert.rejects(
    readDesktopChat(host, { thread: { ...thread, status: 'running' } }, reader(), () => {}),
    /busy/,
  )
})
test('PC tools, private artifacts, reasoning, bot messages and failed replies have no executable representation', () => {
  const hidden = 'secret-text'
  const rows: Message[] = [
    { id: 'a', role: 'system', content: hidden, createdAt: 0 },
    { id: 'b', role: 'user', content: 'ask', attachments: [{ name: hidden, content: hidden }], createdAt: 1 },
    {
      id: 'c',
      role: 'assistant',
      content: 'say',
      reasoning: hidden,
      tools: [{ id: 't', name: 'launch', status: 'done', output: hidden }],
      createdAt: 2,
    },
    { id: 'd', role: 'assistant', content: hidden, error: 'failed', createdAt: 3 },
    {
      id: 'e',
      role: 'assistant',
      content: hidden,
      ircMessage: { fromAgent: 'x', toAgent: 'y', content: hidden },
      createdAt: 4,
    },
    { id: 'f', role: 'assistant', content: hidden, delegationTaskId: '1', createdAt: 5 },
  ]
  assert.deepEqual(plainTurns(rows), [{ prompt: 'ask', text: 'say' }])
})
test('rows split on full turns with a UTF-8 byte budget, single oversized messages are explicit errors', () => {
  const turns = Array.from({ length: 3 }, (_, i) => ({ prompt: String(i), text: '🎨'.repeat(100) }))
  const pages = splitTurns(turns, 650)
  assert.equal(pages.length, 3)
  assert.deepEqual(pages.flat(), turns)
  assert.throws(() => splitTurns(turns, 200), /oversize/)
})
test('revoked and cancelled reads do not commit partially read chats', async () => {
  for (const cancelled of [true, false]) {
    let step = 0,
      saved = 0
    const summary = await importCopies({
      host,
      entries: [{ thread }],
      read: reader(),
      write: async () => {
        saved++
        throw Error()
      },
      onChange: 'copy',
      live: () => cancelled || step < 2,
      cancel: () => cancelled && step >= 2,
      progress: (p) => {
        step = p.pages
      },
    })
    assert.equal(saved, 0)
    assert.equal(step, 2)
    assert.equal(cancelled ? summary.stopped : summary.issues[0].code === 'offline', true)
  }
})
test('a repeated import preserves local title, replies, folder and source across relaunches', async () => {
  const [chat] = await readDesktopChat(host, { thread }, reader(), () => {})
  const folder = importClusters(host)[0].folder
  const request: CopyRequest = { folder, chat, onChange: 'copy' }
  const first = copyIntoApple(initialApplePrefs(), request, 'current', 'a')
  assert.equal(first.saved.folderCreated, true)
  const prefs = restoreApplePrefs(JSON.stringify(first.next))
  prefs.threads[0].title = '专属标题'
  const prior = prefs.threads[0]
  assert.ok(prior.turns.every((t) => !t.applied.length && !t.reply.actions.length))
  prefs.threads = upsertThread(prefs.threads, 'a', '', [
    ...prior.turns,
    { ...prior.turns[0], id: 91, question: '续聊' },
  ])
  const same = copyIntoApple(prefs, request, 'other', 'b')
  assert.equal(same.saved.result, 'existing')
  assert.deepEqual(same.next, prefs)
  assert.equal(same.next.threads[0].folder, folder?.source)
  assert.equal(same.next.threads[0].turns.at(-1)?.question, '续聊')
  const update = { ...chat, version: 'v2', turns: [...chat.turns, { prompt: '新增', text: '内容' }] }
  const keep = copyIntoApple(prefs, { ...request, chat: update, onChange: 'keep' }, 'changed', 'b')
  assert.equal(keep.saved.result, 'kept')
  assert.deepEqual(keep.next, prefs)
  const copy = copyIntoApple(prefs, { ...request, chat: update }, 'changed', 'c')
  assert.equal(copy.next.threads.length, 2)
  assert.equal(copy.next.folders?.length, 1)
  assert.equal(copy.next.threads[1].title, '专属标题')
  assert.equal(copy.next.threads[0].turns.at(-1)?.reply.text, '内容')
  assert.equal(copyIntoApple(copy.next, { ...request, chat: update }, 'changed', 'd').saved.id, 'c')
})

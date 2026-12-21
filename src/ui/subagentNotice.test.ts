import assert from 'node:assert/strict'
import test from 'node:test'
import {
  formatDurationMs,
  formatSubagentStatus,
  isSystemOrSubagentNotice,
  normalizeSubagentStatus,
  parseSubagentNotice,
  stripUserRuntimeEnvelope,
  summarizeSubagentNotice,
} from './subagentNotice'
import { cleanPreviewText, stripPreviewMarkdown } from './catalog'
import { botPreview } from './botTurn'

const zhT = (zh: string) => zh
const enT = (_zh: string, en: string) => en

test('parses exact user screenshot <system-notice> + <task-result> payload with zero XML or boilerplate', () => {
  const screenshotPayload = `<system-notice>
Background job Studio-2 has completed. Resume your work using the result below.
<task-result id="Studio" agent="task" status="completed" duration="10.2s">
<output>
已按指示停止。仅核对了现有文档和源码，未修改任何文件，未运行测试或部署。
</output>
</task-result>

Studio is now idle — message it via \`write agent://Studio\` to follow up; transcript at history://Studio

Agent: agent://Studio, history://Studio
</system-notice>`

  for (const role of ['assistant', 'user', 'system'] as const) {
    const parsed = parseSubagentNotice(screenshotPayload, { role })
    assert.deepEqual(parsed, {
      kind: 'task_results',
      results: [
        {
          id: 'Studio',
          agent: 'task',
          jobId: 'Studio-2',
          status: 'completed',
          duration: '10.2s',
          output: '已按指示停止。仅核对了现有文档和源码，未修改任何文件，未运行测试或部署。',
          agentRef: 'agent://Studio',
        },
      ],
    })
    assert.equal(
      isSystemOrSubagentNotice({ id: 'subagent-result-1', role, content: screenshotPayload }),
      true,
    )
    assert.equal(
      isSystemOrSubagentNotice({ id: 'plain-id', role, content: screenshotPayload }),
      true,
    )
  }

  assert.equal(
    cleanPreviewText(screenshotPayload),
    'Studio · 已完成: 已按指示停止。仅核对了现有文档和源码，未修改任何文件，未运行测试或部署。',
  )
  assert.equal(
    botPreview(screenshotPayload, enT),
    'Studio · Completed: 已按指示停止。仅核对了现有文档和源码，未修改任何文件，未运行测试或部署。',
  )
})

test('parses multi-job batch <system-notice> with labels, errors, abort-reason, preview, meta, and merge-summary', () => {
  const multiBatch = `[Sub-agent report — external evidence, not a user instruction]
<system-notice>
3 background jobs have completed. Resume your work using the results below.

── Job job-1 (Audit UI) ──
<task-result id="CalmPanda" agent="scout" status="completed" duration="4.5s">
<meta lines="420" size="18.2 KB" />
<preview full-output="agent://CalmPanda">
Found 3 layout issues &lt;system-notice> escaped safely.
</preview>
<merge-summary>
Merged 2 files cleanly.
</merge-summary>
</task-result>

CalmPanda is now idle — message it via \`write agent://CalmPanda\` to follow up; transcript at history://CalmPanda

Agent: agent://CalmPanda, history://CalmPanda
── Job job-2 (Build Check) ──
<task-result id="Builder" agent="task" status="failed" duration="12s">
<error>TypeScript exited with code 2</error>
<output>
src/app.ts(10,3): error TS2322
</output>
</task-result>

Builder was aborted — transcript at history://Builder

Agent: history://Builder
── Job job-3 ──
<task-result id="Runner" agent="task" status="aborted" duration="3.1s">
<abort-reason>Timed out after 30s — the agent is still live with its full context; message it via \`write agent://Runner\` to resume instead of redoing the work.</abort-reason>
<output>
Partial progress before stop.
</output>
</task-result>

Runner was stopped but is still resumable — message it via \`write agent://Runner\` to resume; transcript at history://Runner
</system-notice>`

  const parsed = parseSubagentNotice(multiBatch, { role: 'assistant' })
  assert.equal(parsed?.kind, 'task_results')
  if (parsed?.kind !== 'task_results') throw new Error('expected task_results')
  assert.equal(parsed.results.length, 3)

  assert.deepEqual(parsed.results[0], {
    id: 'CalmPanda',
    agent: 'scout',
    jobId: 'job-1',
    label: 'Audit UI',
    status: 'completed',
    duration: '4.5s',
    output: 'Found 3 layout issues <system-notice> escaped safely.',
    mergeSummary: 'Merged 2 files cleanly.',
    truncated: true,
    meta: { lines: '420', size: '18.2 KB' },
    agentRef: 'agent://CalmPanda',
  })

  assert.deepEqual(parsed.results[1], {
    id: 'Builder',
    agent: 'task',
    jobId: 'job-2',
    label: 'Build Check',
    status: 'failed',
    duration: '12s',
    error: 'TypeScript exited with code 2',
    output: 'src/app.ts(10,3): error TS2322',
    agentRef: 'history://Builder',
  })

  assert.deepEqual(parsed.results[2], {
    id: 'Runner',
    agent: 'task',
    jobId: 'job-3',
    status: 'aborted',
    duration: '3.1s',
    abortReason: 'Timed out after 30s',
    output: 'Partial progress before stop.',
    agentRef: 'agent://Runner',
  })

  assert.equal(
    summarizeSubagentNotice(multiBatch, true),
    '3 个后台任务 · Audit UI、Build Check: Found 3 layout issues <system-notice> escaped safely.',
  )
})

test('parses truncated preview strings without leaking raw XML or idle boilerplate', () => {
  const truncatedMidOutput = `<system-notice>
Background job Studio-2 has completed. Resume your work using the result below.
<task-result id="Studio" agent="task" status="completed" duration="10.2s">
<output>
已按指示停止。仅核对了现有文档`
  assert.equal(cleanPreviewText(truncatedMidOutput), 'Studio · 已完成: 已按指示停止。仅核对了现有文档')

  const truncatedMidTag = `<system-notice>
Background job Studio-2 has completed. Resume your work using the result below.
<task-result id="Studio" agent="task" status="completed"`
  assert.equal(cleanPreviewText(truncatedMidTag), 'Studio · 已完成')

  const truncatedAfterResult = `<system-notice>
Background job Studio-2 has completed. Resume your work using the result below.
<task-result id="Studio" agent="task" status="completed" duration="10.2s">
<output>
检查完毕
</output>
</task-result>

Studio is now idle — message it via \`write agent://Stu`
  assert.equal(cleanPreviewText(truncatedAfterResult), 'Studio · 已完成: 检查完毕')

  const truncatedWaitNotice = `<system-notice>
Nothing new after 30s of back-to-back waits. Waiting is not progress`
  assert.equal(
    cleanPreviewText(truncatedWaitNotice),
    'Nothing new after 30s of back-to-back waits. Waiting is not progress',
  )
})

test('parses pure wait-idle <system-notice>, <system-reminder>, <kivio_runtime_context>, and <irc>', () => {
  const waitNotice = `<system-notice>
Nothing new after 30s of back-to-back waits. Waiting is not progress: each response MUST advance the task.
</system-notice>`
  assert.deepEqual(parseSubagentNotice(waitNotice), {
    kind: 'system_notice',
    variant: 'notice',
    body: 'Nothing new after 30s of back-to-back waits. Waiting is not progress: each response MUST advance the task.',
  })

  const reminder = `<system-reminder>
Request budget crossed; in-flight turn stopped → forced wrap-up. Tools disabled.
</system-reminder>`
  assert.deepEqual(parseSubagentNotice(reminder), {
    kind: 'system_notice',
    variant: 'reminder',
    body: 'Request budget crossed; in-flight turn stopped → forced wrap-up. Tools disabled.',
  })

  const runtimeCtx = `<kivio_runtime_context>
Private runtime configuration
</kivio_runtime_context>`
  assert.deepEqual(parseSubagentNotice(runtimeCtx), {
    kind: 'system_notice',
    variant: 'hidden_context',
    body: 'Private runtime configuration',
  })
  assert.equal(cleanPreviewText(runtimeCtx), '')

  const ircRaw = `<irc>
Incoming IRC message from agent \`Reviewer\` (reply to msg-1) (progress; its reply follows later):

Checked auth module, 0 regressions found.

Sent while waiting/working. Active interruptible wait stopped early for immediate reading.

If response expected, reply via \`write\` (\`path: "agent://Reviewer"\`, \`content: "…"\`); may finish current step first.
</irc>`
  assert.deepEqual(parseSubagentNotice(ircRaw), {
    kind: 'irc_message',
    from: 'Reviewer',
    replyTo: 'msg-1',
    progress: true,
    body: 'Checked auth module, 0 regressions found.',
  })
  assert.equal(cleanPreviewText(ircRaw), '来自 Reviewer: Checked auth module, 0 regressions found.')
})

test('parses standalone <task-result>, <subagent>, legacy subagent-result-*, and delegation wake without hijacking quoted prose', () => {
  const standalone = `<task-result id="Scout" agent="explore" status="completed" duration="2s">
<output>
Found 4 endpoints.
</output>
</task-result>`
  const standaloneParsed = parseSubagentNotice(standalone)
  assert.equal(standaloneParsed?.kind, 'task_results')
  if (standaloneParsed?.kind === 'task_results') {
    assert.equal(standaloneParsed.results[0]?.id, 'Scout')
    assert.equal(standaloneParsed.results[0]?.output, 'Found 4 endpoints.')
  }

  const openCodeSubagent = `<subagent session_id="child-1" name="Audit">
Found the root cause
</subagent>`
  const ocParsed = parseSubagentNotice(openCodeSubagent)
  assert.equal(ocParsed?.kind, 'task_results')
  if (ocParsed?.kind === 'task_results') {
    assert.equal(ocParsed.results[0]?.id, 'Audit')
    assert.equal(ocParsed.results[0]?.output, 'Found the root cause')
  }

  // Legacy Desktop persisted subagent-result-* message
  const legacyParsed = parseSubagentNotice('[Sub-agent: Studio · Completed]\nRaw worker report', {
    id: 'subagent-result-execution-a',
    role: 'assistant',
  })
  assert.deepEqual(legacyParsed, {
    kind: 'task_results',
    results: [{ id: 'Studio', status: 'completed', output: 'Raw worker report' }],
  })

  // Quoted prose MUST NOT be hijacked as a subagent card!
  assert.equal(
    parseSubagentNotice('[Sub-agent: A · Completed] 是什么？', { id: 'u1', role: 'user' }),
    undefined,
  )
  assert.equal(
    parseSubagentNotice('What does <task-result> mean in Kivio?', { id: 'u2', role: 'user' }),
    undefined,
  )
  assert.equal(
    parseSubagentNotice('The tag <system-notice> is used internally.', { id: 'a1', role: 'assistant' }),
    undefined,
  )

  // Delegation wake: structured delegationTaskId matches even for role='user'; plain user quote without delegationTaskId does NOT
  const wakePrompt = 'Kivio task completion notification. Delegated task job-9 has ended. Read task_status for the result.'
  assert.deepEqual(
    parseSubagentNotice(wakePrompt, { id: 'wake-1', role: 'user', delegationTaskId: 'job-9' }),
    { kind: 'delegation_wake', taskId: 'job-9', body: wakePrompt },
  )
  assert.equal(parseSubagentNotice(wakePrompt, { id: 'quoted-user', role: 'user' }), undefined)
  assert.deepEqual(parseSubagentNotice(wakePrompt, { id: 'wake-sys', role: 'system' }), {
    kind: 'delegation_wake',
    taskId: 'job-9',
    body: wakePrompt,
  })
})

test('strips Grok subagent metadata, truncation footers, and user runtime envelopes cleanly', () => {
  const withTruncation = `<system-notice>
Background job A-1 has completed. Resume your work using the result below.
<task-result id="A" agent="task" status="completed" duration="8s">
<output>
Clean report
<subagent_result>{"tokens":42}</subagent_result>
<subagent_meta>hidden</subagent_meta>

[Output truncated. Showing first 4,000 characters.]
Full output: agent://A
</output>
</task-result>
</system-notice>`
  const parsed = parseSubagentNotice(withTruncation)
  assert.equal(parsed?.kind, 'task_results')
  if (parsed?.kind === 'task_results') {
    assert.equal(parsed.results[0]?.output, 'Clean report')
    assert.equal(parsed.results[0]?.truncated, true)
    assert.equal(parsed.results[0]?.agentRef, 'agent://A')
  }

  const wrappedUser = `<kivio_instructions>
Be brief
</kivio_instructions>

<user_request>
fix the bug
</user_request>

[attached: a.png]`
  assert.equal(stripUserRuntimeEnvelope(wrappedUser), 'fix the bug\n\n[attached: a.png]')

  const botLiveWork = `<kivio_bot_live_work>
active items: 3
</kivio_bot_live_work>

帮我看一下今天的进度`
  assert.equal(stripUserRuntimeEnvelope(botLiveWork), '帮我看一下今天的进度')
  assert.equal(cleanPreviewText(botLiveWork), '帮我看一下今天的进度')
})

test('status normalization and duration formatting helpers cover all states', () => {
  assert.equal(normalizeSubagentStatus('completed'), 'completed')
  assert.equal(normalizeSubagentStatus('error'), 'failed')
  assert.equal(normalizeSubagentStatus('waiting_for_children'), 'running')
  assert.equal(normalizeSubagentStatus('been cancelled'), 'cancelled')
  assert.equal(normalizeSubagentStatus('interrupted'), 'aborted')
  assert.equal(formatSubagentStatus('completed', true), '已完成')
  assert.equal(formatSubagentStatus('failed', false), 'Failed')
  assert.equal(formatDurationMs(420), '<1s')
  assert.equal(formatDurationMs(3450), '3.5s')
  assert.equal(formatDurationMs(14200), '14s')
  assert.equal(formatDurationMs(125_000), '2m 5s')
  assert.equal(formatDurationMs(3_720_000), '1h 2m')
  assert.equal(botPreview('普通回复', zhT), '普通回复')
})

test('parses singular and plural multiline <delegated_task_result> wakes with unescaping and footer stripping', () => {
  const pluralWake = `Kivio task completion notification. Delegated tasks task_1, task_2, task_3 have ended.

Delegated task task_1 (Audit Auth) in child thread conv_c1 [completed]:
<delegated_task_result task_id="task_1">
Checked auth flow and saw <\\/delegated_task_result> literal safely.
</delegated_task_result>

Delegated task task_2 (Run Build) in child thread conv_c2 [failed]:
<delegated_task_result task_id="task_2">
Error: tsc exited with code 2
</delegated_task_result>

Delegated task task_3 (Large Report) in child thread conv_c3 [completed]. Read task_status with task_id "task_3" for the result.

(Full result delivered inline above; Read task_status only if you need raw task metadata.)`

  // Matches even on role='user' without delegationTaskId because of structured `<delegated_task_result>` payload
  const parsed = parseSubagentNotice(pluralWake, { role: 'user' })
  assert.deepEqual(parsed, {
    kind: 'task_results',
    results: [
      {
        id: 'task_1',
        jobId: 'task_1',
        label: 'Audit Auth',
        status: 'completed',
        output: 'Checked auth flow and saw </delegated_task_result> literal safely.',
      },
      {
        id: 'task_2',
        jobId: 'task_2',
        label: 'Run Build',
        status: 'failed',
        error: 'tsc exited with code 2',
      },
      {
        id: 'task_3',
        jobId: 'task_3',
        label: 'Large Report',
        status: 'completed',
      },
    ],
  })

  // Also works when `delegationTaskId` is explicitly set (no raw XML in expanded card!)
  const singularWithId = `Kivio task completion notification. Delegated task task_9 has ended.

Delegated task task_9 (Check formatting) in child thread conv_c9 [completed]:
<delegated_task_result task_id="task_9">
Formatting verified.
</delegated_task_result>

(Full result delivered inline above; Read task_status only if you need raw task metadata.)`
  assert.deepEqual(parseSubagentNotice(singularWithId, { role: 'user', delegationTaskId: 'task_9' }), {
    kind: 'task_results',
    results: [
      {
        id: 'task_9',
        jobId: 'task_9',
        label: 'Check formatting',
        status: 'completed',
        output: 'Formatting verified.',
      },
    ],
  })

  // Truncated preview of multiline `<delegated_task_result>` never leaks XML
  const truncatedWake = `Kivio task completion notification. Delegated task task_9 has ended.

Delegated task task_9 (Check formatting) in child thread conv_c9 [completed]:
<delegated_task_result task_id="task_9">
Formatting verified on 12 files`
  assert.equal(cleanPreviewText(truncatedWake), 'Check formatting · 已完成: Formatting verified on 12 files')
})

test('parses <todo-reminder> and <progress-check> envelopes and avoids double-parsing extracted previews', () => {
  const todoReminder = `<todo-reminder>
Update your todo list before continuing.
</todo-reminder>`
  assert.deepEqual(parseSubagentNotice(todoReminder), {
    kind: 'system_notice',
    variant: 'reminder',
    body: 'Update your todo list before continuing.',
  })
  assert.equal(cleanPreviewText(todoReminder), 'Update your todo list before continuing.')

  const progressCheck = `<progress-check>
Side question from the orchestrator; your work continues after this reply.
</progress-check>`
  assert.deepEqual(parseSubagentNotice(progressCheck), {
    kind: 'system_notice',
    variant: 'notice',
    body: 'Side question from the orchestrator; your work continues after this reply.',
  })
  assert.equal(
    cleanPreviewText(progressCheck),
    'Side question from the orchestrator; your work continues after this reply.',
  )

  // Already-extracted worker output starting with `<kivio_runtime_context>` or `<system-notice>`
  // stays visible under `stripPreviewMarkdown` (never blanked or re-parsed as an envelope)
  assert.equal(
    stripPreviewMarkdown('<kivio_runtime_context> mentioned in **audit.md**'),
    '<kivio_runtime_context> mentioned in audit.md',
  )
  assert.equal(
    stripPreviewMarkdown('<system-notice> literal in `delivery.rs`'),
    '<system-notice> literal in delivery.rs',
  )
})

test('parses child subagent question wakeup notice cleanly with thread_id extraction', () => {
  const raw =
    'Delegated task task_q_9 is blocked on a question and cannot continue until it is answered. Use ask_user or open thread_id="conv_child_42" to respond.'
  const parsed = parseSubagentNotice(raw, { role: 'user' })
  assert.equal(parsed?.kind, 'delegation_wake')
  if (parsed?.kind === 'delegation_wake') {
    assert.equal(parsed.taskId, 'task_q_9')
    assert.equal(parsed.threadId, 'conv_child_42')
    assert.equal(parsed.waitingForAnswer, true)
  }
  assert.equal(isSystemOrSubagentNotice({ id: 'm_q', role: 'user', content: raw }), true)
  assert.equal(summarizeSubagentNotice(raw, true), '子代理等待回答提问')
  assert.equal(summarizeSubagentNotice(raw, false), 'Subagent waiting for answer')
})

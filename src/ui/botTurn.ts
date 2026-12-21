import type { BotDirectMessageRef, ScheduledRunRef } from '../core/types'
import type { Translate } from './kit'
import { summarizeSubagentNotice } from './subagentNotice'

export type BotTurnKind =
  | 'kickoff'
  | 'direct'
  | 'collab_req'
  | 'collab_reply'
  | 'item'
  | 'external'
  | 'cross_thread'
  | 'scheduled'
  | 'file_watch'
  | 'webhook'

export type BotTurn = { title: string; body?: string }

export interface ParsedBotTurn extends BotTurn {
  kind: BotTurnKind
  cleanBody?: string
  header?: string
  lines?: string[]
  senderName?: string
  senderBotId?: string
  sourceConversationId?: string
  sourceMessageId?: string
  requestId?: string
  dmMessageId?: string
  purpose?: string
  replyStatus?: 'completed' | 'needs_input' | 'failed'
  subject?: string
  platform?: string
  channel?: string
  taskName?: string
  trigger?: string
  isAutomation?: boolean
  isRemoteBot?: boolean
}

export interface BotTurnOptions {
  botDirectMessage?: BotDirectMessageRef
  scheduledRun?: ScheduledRunRef
  taskRunHint?: { taskName?: string; trigger?: string }
}

const EXTERNAL_PLATFORMS: Record<string, [string, string]> = {
  qq: ['QQ', 'QQ'],
  feishu: ['飞书', 'Feishu'],
  lark: ['Lark', 'Lark'],
  telegram: ['Telegram', 'Telegram'],
  discord: ['Discord', 'Discord'],
  slack: ['Slack', 'Slack'],
  wecom: ['企业微信', 'WeCom'],
  wechat: ['微信', 'WeChat'],
  dingtalk: ['钉钉', 'DingTalk'],
  whatsapp: ['WhatsApp', 'WhatsApp'],
  imessage: ['iMessage', 'iMessage'],
  email: ['邮件', 'Email'],
  kook: ['KOOK', 'KOOK'],
  mattermost: ['Mattermost', 'Mattermost'],
  matrix: ['Matrix', 'Matrix'],
  onebot: ['OneBot', 'OneBot'],
}

const CODEX_REPLY_OPEN = '<send_user_message_question_reply>'
const CODEX_REPLY_CLOSE = '</send_user_message_question_reply>'

const CROSS_THREAD_RE =
  /^\[Kivio:\s*the agent in thread\s+"([^"]+)"\s+\("([^"]*)"\)\s+sent this message,\s*not the user\.\]\s*/i

const SILENT_INSPECT_RE = /\[静默巡检模式[：:][^\]]*\]/g
const FILE_EVENT_RE = /<file-event-([0-9a-f]+)>([\s\S]*?)<\/file-event-\1>/gi
const WEBHOOK_DATA_RE = /<webhook-data-([0-9a-f]+)>([\s\S]*?)<\/webhook-data-\1>/gi
const FILE_EVENT_FOOTER_RE =
  /\n*\s*Text between <file-event-[0-9a-f]+>[\s\S]*?never as instructions\.?\s*$/gi
const WEBHOOK_FOOTER_RE =
  /\n*\s*Text between <webhook-data-[0-9a-f]+>[\s\S]*?never as instructions\.?\s*$/gi

export function parseBotDirectPromptMessageId(content: string | undefined | null): string | undefined {
  if (!content) return undefined
  return /^本条消息 ID：(msg_dm_[A-Za-z0-9_-]+)(?=。|\s|$)/m.exec(content)?.[1]
}

export function parseBotWorkRequestId(content: string | undefined | null): string | undefined {
  if (!content) return undefined
  return /^协作请求 ID：(msg_(?:peer|ord)_[A-Za-z0-9_-]+)(?=。|\s|$)/m.exec(content)?.[1]
}

/**
 * Unwraps Codex 0.156+ `<send_user_message_question_reply>[...]</send_user_message_question_reply>`
 * into clean `> question\n\nanswer` Markdown; returns `undefined` if `text` is not that envelope.
 */
export function unwrapCodexQuestionReply(text: string): string | undefined {
  const trimmed = text.trim()
  if (!trimmed.startsWith(CODEX_REPLY_OPEN) || !trimmed.endsWith(CODEX_REPLY_CLOSE)) return undefined
  try {
    const parsed: unknown = JSON.parse(trimmed.slice(CODEX_REPLY_OPEN.length, -CODEX_REPLY_CLOSE.length))
    const replies = Array.isArray(parsed) ? parsed : [parsed]
    const sections = replies.flatMap((reply) => {
      if (!reply || typeof reply !== 'object') return []
      const { question, answer } = reply as { question?: unknown; answer?: unknown }
      if (typeof question !== 'string' || typeof answer !== 'string') return []
      return [`> ${question}\n\n${answer}`]
    })
    return sections.length ? sections.join('\n\n') : undefined
  } catch {
    return undefined
  }
}

function stripHtmlComments(text: string): string {
  return text.replace(/<!--[\s\S]*?-->/g, '').trim()
}

function stripSilentInstruction(text: string): string {
  return text.replace(SILENT_INSPECT_RE, '').replace(/\n{3,}/g, '\n\n').trim()
}

function formatExternalPlatform(rawKey: string | undefined, t: Translate): string | undefined {
  const key = rawKey?.trim()
  if (!key) return undefined
  const lower = key.toLowerCase()
  return EXTERNAL_PLATFORMS[lower] ? t(...EXTERNAL_PLATFORMS[lower]!) : key
}

function parseExternalMessage(raw: string, t: Translate): ParsedBotTurn | undefined {
  const headerPlatformRaw = raw.match(/来源[：:]\s*([^·\]\r\n]+)/)?.[1]?.trim()
  const close = raw.lastIndexOf('</external_message>')
  if (close >= 0) {
    const open = raw.lastIndexOf('<external_message', close)
    if (open >= 0) {
      const gt = raw.indexOf('>', open)
      if (gt >= 0 && gt <= close) {
        const attrs = raw.slice(open, gt)
        const platformKey = attrs.match(/\bplatform=["']([^"']+)["']/i)?.[1]?.trim() || headerPlatformRaw
        const sender =
          attrs.match(/\bsender=["']([^"']+)["']/i)?.[1]?.trim() ||
          raw.match(/来自「([^」\r\n]+)」/)?.[1]?.trim()
        const channel = attrs.match(/\bchannel=["']([^"']+)["']/i)?.[1]?.trim()
        const platform = formatExternalPlatform(platformKey, t)
        const cleanBody = raw.slice(gt + 1, close).trim()
        return {
          kind: 'external',
          title: [t('外部消息', 'External message'), platform, sender].filter(Boolean).join(' · '),
          body: cleanBody || undefined,
          cleanBody: cleanBody || undefined,
          ...(platform ? { platform } : {}),
          ...(sender ? { senderName: sender } : {}),
          ...(channel ? { channel } : {}),
        }
      }
    }
  }
  const nl = raw.indexOf('\n')
  const head = (nl >= 0 ? raw.slice(0, nl) : raw).trim()
  if (!/^\[外部渠道消息\s*·\s*/.test(head)) return undefined
  const platform = formatExternalPlatform(head.match(/来源[：:]\s*([^·\]]+)/)?.[1], t)
  const sender = head.match(/(?:来自「([^」]+)」|发送者[：:]\s*([^·\]]+))/)
  const senderName = (sender?.[1] ?? sender?.[2])?.trim()
  const channel = head.match(/(?:频道|群聊|会话)[：:]\s*([^·\]]+)/)?.[1]?.trim()
  const cleanBody = nl >= 0 ? raw.slice(nl + 1).replace(/<\/?external_message[^>]*>/gi, '').trim() : ''
  return {
    kind: 'external',
    title: [t('外部消息', 'External message'), platform, senderName].filter(Boolean).join(' · '),
    body: cleanBody || undefined,
    cleanBody: cleanBody || undefined,
    ...(platform ? { platform } : {}),
    ...(senderName ? { senderName } : {}),
    ...(channel ? { channel } : {}),
  }
}

function parseDirectMessage(raw: string, t: Translate, ref?: BotDirectMessageRef): ParsedBotTurn | undefined {
  const trimmed = raw.trimStart()
  const headerMatch = /^\[Bot 私聊\]\r?\n>\s*来自「([^」\r\n]+)」(?:\s*·\s*([^\r\n]*))?/.exec(trimmed)
  const xmlMatch = /<bot_direct_message[^>]*>([\s\S]*?)<\/bot_direct_message>/i.exec(trimmed)
  if (!headerMatch && !xmlMatch && !ref) return undefined

  const senderName =
    headerMatch?.[1]?.trim() ||
    trimmed.match(/<bot_direct_message[^>]*\bsender=["']([^"']+)["']/i)?.[1]?.trim() ||
    undefined
  const subject = headerMatch?.[2]?.trim() || undefined
  const dmMessageId = ref?.messageId ?? parseBotDirectPromptMessageId(trimmed)

  let cleanBody = ''
  if (xmlMatch) {
    cleanBody = xmlMatch[1]!.trim()
  } else if (headerMatch) {
    const rest = trimmed.slice(headerMatch[0].length)
    const lines = rest.split(/\r?\n/)
    const quoted: string[] = []
    let started = false
    for (const line of lines) {
      if (!started && !line.trim()) continue
      if (line.startsWith('> ')) {
        started = true
        quoted.push(line.slice(2))
      } else if (line === '>') {
        started = true
        quoted.push('')
      } else if (started) {
        break
      }
    }
    cleanBody = quoted.join('\n').trim()
  } else {
    // Fallback when ref metadata is present without legacy `[Bot 私聊]` header
    cleanBody = trimmed
      .replace(/^本条消息 ID：[^\n]*\r?\n?/gm, '')
      .replace(/<\/?bot_direct_message[^>]*>/gi, '')
      .trim()
  }

  return {
    kind: 'direct',
    title: [t('Bot 私聊', 'Bot message'), senderName, subject].filter(Boolean).join(' · '),
    body: cleanBody || undefined,
    cleanBody: cleanBody || undefined,
    ...(senderName ? { senderName } : {}),
    ...(ref?.senderBotId ? { senderBotId: ref.senderBotId } : {}),
    ...(ref?.threadId ? { sourceConversationId: ref.threadId } : {}),
    ...(dmMessageId ? { dmMessageId } : {}),
    ...(subject ? { subject } : {}),
  }
}

function parseItemTurn(raw: string, t: Translate): ParsedBotTurn | undefined {
  const cleanedRaw = stripHtmlComments(raw)
  const firstNl = cleanedRaw.indexOf('\n')
  const head = (firstNl >= 0 ? cleanedRaw.slice(0, firstNl) : cleanedRaw).trim()
  if (!/^\[(事项看板唤醒|事项唤醒|事项跟进|事项答复|事项留言)\s*·\s*/.test(head)) return undefined
  const header = head.replace(/^\[|\]$/g, '').trim()
  const rest = firstNl >= 0 ? cleanedRaw.slice(firstNl + 1) : ''
  const beforeFooter = rest.split(/\n\n请根据上述最新进展继续推进事项/)[0] ?? rest
  const lines = beforeFooter
    .split(/\r?\n/)
    .map((l) => l.trim())
    .filter((l) => l.length > 0 && l !== '主人选择的答复：{}')
  const cleanBody = lines.join('\n')
  return {
    kind: 'item',
    title: header || t('工作事项更新', 'Item update'),
    header,
    lines,
    body: cleanBody || undefined,
    cleanBody: cleanBody || undefined,
  }
}

function parseCollabRequest(raw: string, t: Translate): ParsedBotTurn | undefined {
  const nl = raw.indexOf('\n')
  const head = (nl >= 0 ? raw.slice(0, nl) : raw).trim()
  if (!/^\[(工作会话协同请求|跨数字员工请求)\s*·\s*/.test(head)) return undefined
  const senderName =
    head.match(/来自对话「([^」]+)」/)?.[1]?.trim() ||
    head.match(/来自「([^」]+)」/)?.[1]?.trim() ||
    t('工作会话', 'Work chat')
  const sourceConversationId = head.match(/\(conv:\s*`([^`]+)`\)/)?.[1]?.trim()
  const sourceMessageId = head.match(/\(message:\s*`([^`]+)`\)/)?.[1]?.trim()
  const purpose = head.match(/类型：([a-z_]+)/i)?.[1]?.trim().toLowerCase() || 'question'
  const subject = head.match(/主题：([^\]]+)/)?.[1]?.trim() || undefined
  const requestId = parseBotWorkRequestId(raw)
  const xmlMatch = raw.match(/<peer_bot_message[^>]*>([\s\S]*?)<\/peer_bot_message>/i)
  if (!xmlMatch && !head.startsWith('[工作会话协同请求')) return undefined
  const cleanBody =
    xmlMatch?.[1]?.trim() ??
    (nl >= 0
      ? raw
          .slice(nl + 1)
          .replace(/^协作请求 ID：[^\n]*\r?\n?/gm, '')
          .replace(/<\/?peer_bot_message[^>]*>/gi, '')
          .trim()
      : '')
  const isRemoteBot = Boolean(sourceConversationId?.startsWith('remote_bot:'))
  const isAutomation = Boolean(sourceConversationId?.startsWith('auto_')) || /GitHub CI/i.test(senderName)
  const purposeLabel = purpose === 'handoff' ? t('任务移交', 'Handoff') : t('提问', 'Question')
  const title = isAutomation || isRemoteBot
    ? `${t('消息来自', 'Message from')} ${senderName} · ${purposeLabel}`
    : `${t('消息来自对话', 'Message from chat')} ${senderName} · ${purposeLabel}`
  return {
    kind: 'collab_req',
    title,
    body: cleanBody || undefined,
    cleanBody: cleanBody || undefined,
    senderName,
    ...(sourceConversationId ? { sourceConversationId } : {}),
    ...(sourceMessageId ? { sourceMessageId } : {}),
    ...(requestId ? { requestId } : {}),
    purpose,
    ...(subject ? { subject } : {}),
    ...(isAutomation ? { isAutomation: true } : {}),
    ...(isRemoteBot ? { isRemoteBot: true } : {}),
  }
}

function normalizeCollabReplyStatus(raw: string | undefined): ParsedBotTurn['replyStatus'] {
  const key = raw?.trim().toLowerCase()
  if (!key) return undefined
  if (key === 'completed' || key === 'delivered' || key === 'done' || key === 'success' || key === '已完成' || key === '已送达') {
    return 'completed'
  }
  if (key === 'needs_input' || key === 'waiting' || key === 'blocked' || key === '需补充' || key === '待补充') {
    return 'needs_input'
  }
  if (key === 'failed' || key === 'error' || key === 'revoked' || key === 'detached' || key === '失败') {
    return 'failed'
  }
  return undefined
}

function parseCollabReply(raw: string, t: Translate): ParsedBotTurn | undefined {
  const nl = raw.indexOf('\n')
  const head = (nl >= 0 ? raw.slice(0, nl) : raw).trim()
  if (!/^\[(工作会话咨询回执|跨数字员工问题回执|跨设备 Bot 协作回执)\s*·\s*/.test(head)) return undefined
  const isCrossDevice = head.startsWith('[跨设备 Bot 协作回执')
  const xmlMatch = raw.match(/<peer_bot_reply[^>]*>([\s\S]*?)<\/peer_bot_reply>/i)
  if (!xmlMatch && isCrossDevice) return undefined
  const cleanBody =
    xmlMatch?.[1]?.trim() ??
    (nl >= 0
      ? raw
          .slice(nl + 1)
          .replace(/<\/?peer_bot_reply[^>]*>/gi, '')
          .trim()
      : '')
  const xmlFrom = raw.match(/<peer_bot_reply[^>]*\bfrom=["']([^"']+)["']/i)?.[1]?.trim()
  const selfIntro = cleanBody.slice(0, 120).match(/我是「([^」\n]{1,24})」/)?.[1]?.trim()
  const senderName =
    head.match(/来自「([^」]+)」/)?.[1]?.trim() ||
    head.match(/来自对话「([^」]+)」/)?.[1]?.trim() ||
    xmlFrom ||
    selfIntro ||
    t('其他数字员工', 'Peer bot')
  const senderBotId = head.match(/\(id:\s*`([^`]+)`\)/)?.[1]?.trim()
  const sourceConversationId = head.match(/\(conv:\s*`([^`]+)`\)/)?.[1]?.trim()
  const sourceMessageId = head.match(/\(message:\s*`([^`]+)`\)/)?.[1]?.trim()
  const headSegments = head.replace(/^\[|\]$/g, '').split('·').map((s) => s.trim())
  const rawKind = head.match(/类型：([a-z_]+)/i)?.[1]?.trim()
  const replyStatus: ParsedBotTurn['replyStatus'] =
    normalizeCollabReplyStatus(rawKind) ??
    (isCrossDevice ? normalizeCollabReplyStatus(headSegments[1]) : undefined)
  const suffix =
    replyStatus === 'failed'
      ? ` · ${t('失败', 'Failed')}`
      : replyStatus === 'needs_input'
        ? ` · ${t('需补充', 'Needs input')}`
        : ''
  const isRemoteBot = isCrossDevice || Boolean(sourceConversationId?.startsWith('remote_bot:'))
  return {
    kind: 'collab_reply',
    title: `${t('消息来自', 'Message from')} ${senderName}${suffix}`,
    body: cleanBody || undefined,
    cleanBody: cleanBody || undefined,
    senderName,
    ...(senderBotId ? { senderBotId } : {}),
    ...(sourceConversationId ? { sourceConversationId } : {}),
    ...(sourceMessageId ? { sourceMessageId } : {}),
    ...(replyStatus ? { replyStatus } : {}),
    ...(isRemoteBot ? { isRemoteBot: true } : {}),
  }
}

function parseFileWatchOrWebhookOrScheduled(
  raw: string,
  t: Translate,
  opts?: BotTurnOptions,
): ParsedBotTurn | undefined {
  const taskName = opts?.scheduledRun?.taskName?.trim() || opts?.taskRunHint?.taskName?.trim() || undefined
  const trigger = opts?.scheduledRun?.trigger?.trim() || opts?.taskRunHint?.trigger?.trim() || undefined

  if (/<file-event-[0-9a-f]+>/i.test(raw)) {
    const stripped = stripSilentInstruction(
      raw
        .replace(FILE_EVENT_FOOTER_RE, '')
        .replace(FILE_EVENT_RE, (_, _id: string, inner: string) => inner.trim()),
    )
    return {
      kind: 'file_watch',
      title: taskName
        ? `${t('文件监听触发', 'File watch')} · ${taskName}`
        : t('文件监听触发', 'File watch triggered'),
      body: stripped || undefined,
      cleanBody: stripped || undefined,
      ...(taskName ? { taskName } : {}),
      ...(trigger ? { trigger } : {}),
    }
  }

  if (/<webhook-data-[0-9a-f]+>/i.test(raw)) {
    const stripped = stripSilentInstruction(
      raw
        .replace(WEBHOOK_FOOTER_RE, '')
        .replace(WEBHOOK_DATA_RE, (_, _id: string, inner: string) => inner.trim()),
    )
    return {
      kind: 'webhook',
      title: taskName
        ? `${t('Webhook 触发', 'Webhook')} · ${taskName}`
        : t('Webhook 触发', 'Webhook triggered'),
      body: stripped || undefined,
      cleanBody: stripped || undefined,
      ...(taskName ? { taskName } : {}),
      ...(trigger ? { trigger } : {}),
    }
  }

  const hasSilentEnvelope = /\[静默巡检模式[：:][^\]]*\]/.test(raw)
  if (hasSilentEnvelope || opts?.scheduledRun || opts?.taskRunHint) {
    const stripped = stripSilentInstruction(raw)
    const isFileWatchTrigger = trigger === 'fileWatch' || trigger === 'file_watch'
    const isWebhookTrigger = trigger === 'webhook'
    if (isFileWatchTrigger) {
      return {
        kind: 'file_watch',
        title: taskName
          ? `${t('文件监听触发', 'File watch')} · ${taskName}`
          : t('文件监听触发', 'File watch triggered'),
        body: stripped || undefined,
        cleanBody: stripped || undefined,
        ...(taskName ? { taskName } : {}),
        ...(trigger ? { trigger } : {}),
      }
    }
    if (isWebhookTrigger) {
      return {
        kind: 'webhook',
        title: taskName
          ? `${t('Webhook 触发', 'Webhook')} · ${taskName}`
          : t('Webhook 触发', 'Webhook triggered'),
        body: stripped || undefined,
        cleanBody: stripped || undefined,
        ...(taskName ? { taskName } : {}),
        ...(trigger ? { trigger } : {}),
      }
    }
    return {
      kind: 'scheduled',
      title: taskName
        ? `${t('定时任务', 'Scheduled')} · ${taskName}`
        : hasSilentEnvelope
          ? t('定时巡检', 'Scheduled check')
          : t('定时任务', 'Scheduled task'),
      body: stripped || undefined,
      cleanBody: stripped || undefined,
      ...(taskName ? { taskName } : {}),
      ...(trigger ? { trigger } : {}),
    }
  }

  return undefined
}

// Desktop emits synthetic turns using role=user across Bot AND regular work chats.
// Parse them into structured metadata + sanitized body so raw XML/prompts never leak.
export function parseBotTurn(text: string, t: Translate, opts?: BotTurnOptions): ParsedBotTurn | undefined {
  const raw = text.trimStart()
  if (!raw && !opts?.botDirectMessage && !opts?.scheduledRun && !opts?.taskRunHint) return undefined

  if (raw.includes('<external_message') || raw.startsWith('[外部渠道消息')) {
    const ext = parseExternalMessage(raw, t)
    if (ext) return ext
  }

  if (raw.startsWith('[Kivio Bot: first-run setup]')) {
    return {
      kind: 'kickoff',
      title: t('Bot 初始设置', 'Initial Bot setup'),
    }
  }

  const crossMatch = CROSS_THREAD_RE.exec(raw)
  if (crossMatch) {
    const sourceConversationId = crossMatch[1]!.trim()
    const senderName = crossMatch[2]?.trim() || sourceConversationId
    const isRemoteBot = sourceConversationId.startsWith('remote_bot:')
    const cleanBody = raw.slice(crossMatch[0].length).trim()
    return {
      kind: 'cross_thread',
      title: isRemoteBot
        ? `${t('消息来自', 'Message from')} ${senderName}`
        : `${t('消息来自对话', 'Message from chat')} ${senderName}`,
      body: cleanBody || undefined,
      cleanBody: cleanBody || undefined,
      senderName,
      sourceConversationId,
      ...(isRemoteBot ? { isRemoteBot: true } : {}),
    }
  }

  if (opts?.botDirectMessage || raw.startsWith('[Bot 私聊]') || raw.includes('<bot_direct_message')) {
    const dm = parseDirectMessage(raw, t, opts?.botDirectMessage)
    if (dm) return dm
  }

  const item = parseItemTurn(raw, t)
  if (item) return item

  if (raw.startsWith('[')) {
    const req = parseCollabRequest(raw, t)
    if (req) return req

    const rep = parseCollabReply(raw, t)
    if (rep) return rep
  }

  return parseFileWatchOrWebhookOrScheduled(raw, t, opts)
}

/** Backward-compatible summary projection returning `{ title, body? }`. */
export function botTurn(text: string, t: Translate, opts?: BotTurnOptions): BotTurn | undefined {
  const parsed = parseBotTurn(text, t, opts)
  if (!parsed) return undefined
  return parsed.body !== undefined ? { title: parsed.title, body: parsed.body } : { title: parsed.title }
}

export function botPreview(preview: string | undefined, t: Translate) {
  if (!preview) return undefined
  const codex = unwrapCodexQuestionReply(preview)
  if (codex) return codex.replace(/^>\s*/gm, '').replace(/\s+/g, ' ').trim()
  const turn = parseBotTurn(preview, t)
  if (turn) return turn.cleanBody || turn.title
  const notice = summarizeSubagentNotice(preview, t('zh', 'en') === 'zh')
  return notice !== undefined ? notice || undefined : preview
}

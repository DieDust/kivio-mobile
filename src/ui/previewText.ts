import { parseBotTurn, unwrapCodexQuestionReply } from './botTurn'
import { summarizeSubagentNotice } from './subagentNotice'

const zhIdentity = (z: string) => z

const TABLE_SEP_RE = /^\s*\|?(?:\s*:?-{2,}:?\s*\|)+\s*:?-{2,}:?\s*\|?\s*$/gm

function flattenMarkdownTables(input: string): string {
  if (!input.includes('|')) return input
  const withoutSep = input.replace(TABLE_SEP_RE, '')
  return withoutSep
    .split(/\r?\n/)
    .map((line) => {
      const trimmed = line.trim()
      if (!trimmed.includes('|')) return line
      const pipeCount = (trimmed.match(/\|/g) || []).length
      if (pipeCount < 2 && !(trimmed.startsWith('|') && trimmed.endsWith('|'))) return line
      const cells = trimmed
        .replace(/^\|/, '')
        .replace(/\|$/, '')
        .split('|')
        .map((cell) => cell.trim())
        .filter(Boolean)
      return cells.length ? cells.join(' · ') : ''
    })
    .join('\n')
}

export function stripPreviewMarkdown(input: string): string {
  const withoutComments = input.replace(/<!--[\s\S]*?-->/g, '')
  const flattenedTables = flattenMarkdownTables(withoutComments)
  return flattenedTables
    .replace(
      /!?\[([^\]]+)\]\(<?(?:https?:\/\/|file:\/\/|sandbox:|artifact:|\/|[A-Za-z]:[\\/])[^)\n]*>?\)?/gi,
      '$1',
    )
    .replace(/(^|\n)\s*#{1,6}\s+/g, '$1')
    .replace(/(^|\n)\s*>\s+/g, '$1')
    .replace(/(^|\n)\s*[-*+]\s+/g, '$1')
    .replace(/`([^`\n]+)`/g, '$1')
    .replace(/\*\*([^*\n]+)\*\*/g, '$1')
    .replace(/(^|\s)\*{1,2}(?=\S)|(?<=\S)\*{1,2}(?=\s|$|[.…,，。！？：:;；)])/g, '$1')
    .replace(/^\s*#{1,6}\s+/, '')
    .replace(/\s+/g, ' ')
    .trim()
}

const SYNTHETIC_PREFIX_STRIP_RE =
  /^(?:\[Bot 私聊\]|\[(?:事项看板唤醒|事项唤醒|事项跟进|事项答复|事项留言)[^\]]*\]?|\[Kivio Bot:[^\]]*\]?|\[Kivio:\s*the agent in thread[^\]]*\]?|\[(?:工作会话协同请求|工作会话咨询回执|跨数字员工请求|跨数字员工问题回执|跨设备 Bot 协作回执|外部渠道消息)[^\]]*\]?|\[静默巡检模式[：:][^\]]*\]?)\s*/i

export function cleanPreviewText(input: string): string {
  const trimmed = input.trim()
  if (!trimmed) return ''

  const codex = unwrapCodexQuestionReply(trimmed)
  if (codex) {
    return stripPreviewMarkdown(codex.replace(/^>\s*/gm, ''))
  }

  const notice = summarizeSubagentNotice(trimmed)
  if (notice !== undefined) {
    return stripPreviewMarkdown(notice)
  }

  const turn = parseBotTurn(trimmed, zhIdentity)
  if (turn) {
    return stripPreviewMarkdown(turn.cleanBody || turn.title)
  }

  const envelope = trimmed.match(
    /<(?:external_message|peer_bot_message|peer_bot_reply|bot_direct_message|file-event-[0-9a-f]+|webhook-data-[0-9a-f]+)(?:\s[^>]*)?>([\s\S]*?)(?:<\/(?:external_message|peer_bot_message|peer_bot_reply|bot_direct_message|file-event-[0-9a-f]+|webhook-data-[0-9a-f]+)>|$)/i,
  )
  if (envelope) {
    return stripPreviewMarkdown(envelope[1] ?? '')
  }

  // Handle truncated synthetic headers when preview string was cut off mid-envelope
  const strippedSynthetic = trimmed
    .replace(/<!--[\s\S]*?-->/g, '')
    .trimStart()
    .replace(SYNTHETIC_PREFIX_STRIP_RE, '')
    .replace(/<\/?(?:external_message|peer_bot_message|peer_bot_reply|bot_direct_message|send_user_message_question_reply|file-event-[0-9a-f]+|webhook-data-[0-9a-f]+)[^>]*>/gi, '')
    .trim()

  return stripPreviewMarkdown(strippedSynthetic || trimmed)
}

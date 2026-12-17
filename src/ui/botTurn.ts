import type { Translate } from './kit'
import { summarizeSubagentNotice } from './subagentNotice'

export type BotTurn = { title: string; body?: string }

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
}

function parseExternalMessage(raw: string, t: Translate): BotTurn | undefined {
  const close = raw.lastIndexOf('</external_message>')
  if (close < 0) return
  const open = raw.lastIndexOf('<external_message', close)
  if (open < 0) return
  const gt = raw.indexOf('>', open)
  if (gt < 0 || gt > close) return
  const attrs = raw.slice(open, gt)
  const platformKey = attrs.match(/\bplatform=["']([^"']+)["']/i)?.[1]?.trim().toLowerCase()
  const sender = attrs.match(/\bsender=["']([^"']+)["']/i)?.[1]?.trim()
  const platform = platformKey
    ? EXTERNAL_PLATFORMS[platformKey]
      ? t(...EXTERNAL_PLATFORMS[platformKey]!)
      : platformKey
    : undefined
  const body = raw.slice(gt + 1, close).trim()
  return {
    title: [t('外部消息', 'External message'), platform, sender].filter(Boolean).join(' · '),
    body: body || undefined,
  }
}

// Desktop emits system turns using role=user. Their transport instructions
// belong in expandable details, separate from what the person actually wrote.
// Parsed text is never used as an authorization, jump target or action.
export function botTurn(text: string, t: Translate): BotTurn | undefined {
  const raw = text.trimStart()
  if (raw.includes('<external_message')) {
    const ext = parseExternalMessage(raw, t)
    if (ext) return ext
  }
  if (!raw.startsWith('[')) return
  if (raw.startsWith('[Kivio Bot: first-run setup]')) return { title: t('Bot 初始设置', 'Initial Bot setup') }
  const [head, ...lines] = raw.split(/\r?\n/)
  if (head === '[Bot 私聊]') {
    const first = lines.shift()?.match(/^> 来自「([^」]+)」(?: · (.*))?$/)
    if (!first) return
    const body = []
    for (const line of lines) {
      if (!line.startsWith('> ')) break
      body.push(line.slice(2))
    }
    return {
      title: [t('Bot 私聊', 'Bot message'), first[1], first[2]].filter(Boolean).join(' · '),
      body: body.join('\n').trim(),
    }
  }
  if (head.startsWith('[事项看板唤醒 · ')) {
    const body = lines.join('\n').split('\n\n请根据上述最新进展继续推进事项')[0].trim()
    return { title: t('工作事项更新', 'Item update'), body }
  }
  const request = /^\[(工作会话协同请求|跨数字员工请求) · /.test(head)
  const reply = /^\[(工作会话咨询回执|跨数字员工问题回执|跨设备 Bot 协作回执) · /.test(head)
  if (!request && !reply) return
  const tag = request ? 'peer_bot_message' : 'peer_bot_reply'
  const start = raw.indexOf('<' + tag)
  if (start < 0) return
  const marker = raw.indexOf('>', start)
  const end = raw.indexOf('</' + tag + '>', marker)
  if (marker < 0 || end < marker) return
  const sender = head.match(/来自(?:对话)?「([^」]+)」/)?.[1]
  const title = request ? t('协作请求', 'Collaboration request') : t('协作回传', 'Collaboration reply')
  return { title: [title, sender].filter(Boolean).join(' · '), body: raw.slice(marker + 1, end).trim() }
}

export function botPreview(preview: string | undefined, t: Translate) {
  if (!preview) return undefined
  const turn = botTurn(preview, t)
  if (turn) return turn.body || turn.title
  const notice = summarizeSubagentNotice(preview, t('zh', 'en') === 'zh')
  return notice !== undefined ? notice || undefined : preview
}

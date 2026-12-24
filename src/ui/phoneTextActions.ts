import type { PhoneView, Turn } from '../../modules/kivio-agent'
import { formatQuotedMarkdown } from './followUpQueue'
import { replyActions, replyKeys, type ReplyKey, type ReplyLayout } from './replyStats'

export type MessageRole = 'user' | 'assistant'
export type DraftBlock = 'readonly' | 'busy' | 'draft'

// A task may have expanded a prompt with internal context. Only offer what
// the person actually sees in their own bubble.
export function displayedPrompt(turn: Pick<Turn, 'prompt' | 'originalPrompt'>) {
  return turn.originalPrompt ?? turn.prompt
}

export type MessageAccess = { block?: DraftBlock; canRevise: boolean; canHandoff: boolean }
export type MessageTarget = {
  role: MessageRole
  text: string
  turn: Turn
  allowed?: readonly string[]
  guidance?: boolean
}

export function canReviseReply(state: Pick<PhoneView, 'id' | 'queueAnchor' | 'queueScope' | 'queue'>) {
  return !!(state.id && state.queueAnchor && state.queueScope && !state.queue?.length)
}

// The bar and long press share the same capabilities. A question or piece of
// follow-up guidance must not acquire assistant-only actions by changing layout.
export function phoneReplyKeys(turn: Turn, access: MessageAccess, allowed?: readonly string[]) {
  const { block, canRevise, canHandoff } = access
  return replyKeys.filter((key) => {
    if (allowed && !allowed.includes(key)) return false
    if (key === 'copy') return true
    if (block === 'readonly' || block === 'busy') return false
    if (key === 'handoff') return canHandoff
    if (key === 'repeat') return !!displayedPrompt(turn).trim()
    if (key === 'branch' || key === 'regenerate' || key === 'deleteTurn') {
      if (block || !canRevise || !turn.recordId || (turn.task && !turn.reported)) return false
      const prompt = displayedPrompt(turn).trim()
      return key !== 'regenerate' || (!!prompt && prompt.length <= 8000)
    }
    return true
  })
}

const questionLayout: ReplyLayout = { main: ['copy', 'repeat'], extra: ['branch', 'deleteTurn'] }
export function messageActions(target: MessageTarget, access: MessageAccess, layout?: ReplyLayout, slots = 4) {
  const { role, turn, allowed, guidance } = target
  const keys = phoneReplyKeys(turn, access, allowed).filter((key) =>
    role === 'assistant' || key === 'copy' || key === 'repeat' ||
    (!guidance && (key === 'branch' || key === 'deleteTurn')),
  )
  const { main, extra } = replyActions(keys, layout ?? (role === 'user' ? questionLayout : undefined), slots)
  const local: ReplyKey[] = []
  if (keys.includes('copy')) local.push('selectText')
  if (access.block !== 'readonly' && access.block !== 'busy' && (!allowed || allowed.includes('repeat')))
    local.push('quote')
  main.splice(main.indexOf('copy') + 1, 0, ...local)
  return { main, extra }
}

export function messageValue(target: MessageTarget, key: ReplyKey) {
  return key === 'repeat' && target.role === 'assistant' ? displayedPrompt(target.turn) : target.text
}

export function messageDraftBlock(
  readonly: boolean,
  busy: boolean,
  draft: { input: string; attachment?: unknown } | undefined,
  reserved: boolean,
): DraftBlock | undefined {
  if (readonly) return 'readonly'
  if (busy) return 'busy'
  if (reserved || draft?.input || draft?.attachment) return 'draft'
}

// Inserting a quote is a text edit. Never enqueue a follow-up or truncate a
// long answer into something the user didn't choose.
export function messageDraft(action: 'repeat' | 'quote', text: string, block?: DraftBlock) {
  if (block || !text.trim()) return { error: block || 'empty' } as const
  const input = action === 'quote' ? formatQuotedMarkdown(text.replace(/\r\n?|[\u2028\u2029]/g, '\n')) + '\n\n' : text
  return input.length > 8000 ? ({ error: 'length' } as const) : ({ input } as const)
}

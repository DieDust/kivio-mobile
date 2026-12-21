import { formatAgentName } from '../core/decode'
import type {
  AgentHandoff,
  CompactionMarker,
  Host,
  Message,
  Pending,
  TurnModelSelection,
  TurnModelTransition,
} from '../core/types'

// The timeline is inverted. The older neighbour is at index + 1.
// DSH Go semantic turn rhythm: 24px between turns (assistant -> next user),
// 8px within a turn (user -> assistant), 10px same-role consecutive.
export function messageGap(role: Message['role'], older?: Message['role']) {
  if (!older) return 8
  if (older === role) return 10
  return role === 'user' ? 24 : 8
}

export const TIMESTAMP_GROUP_GAP_MS = 20 * 60 * 1000

/**
 * Show a quiet centered timestamp divider before the first chronological message
 * or whenever the gap from the older message is at least 20 minutes.
 */
export function shouldShowTimestampDivider(currentAt?: number, olderAt?: number): boolean {
  if (!currentAt || currentAt <= 0) return false
  if (!olderAt || olderAt <= 0) return true
  return currentAt - olderAt >= TIMESTAMP_GROUP_GAP_MS
}

export type InvertedRowLayout = {
  gap: number
  showTimestamp: boolean
  isFirstChronological: boolean
}

const EMPTY_ROW_LAYOUTS: ReadonlyMap<string, InvertedRowLayout> = new Map()

/**
 * Computes top-of-row spacing and timestamp divider placement for an `inverted` FlatList
 * (`invertedMessages[0]` = newest at visual bottom, `invertedMessages[i + 1]` = older message visually above `i`).
 * Preserves per-row object and outer `Map` references across 30fps token deltas so settled cells never re-render,
 * while producing a new `Map` reference whenever insertions or history pagination change any row's layout.
 */
export function computeInvertedRowLayouts(
  invertedMessages: readonly Pick<Message, 'id' | 'role' | 'createdAt'>[],
  hasMore: boolean,
  prev: ReadonlyMap<string, InvertedRowLayout> = EMPTY_ROW_LAYOUTS,
): ReadonlyMap<string, InvertedRowLayout> {
  if (invertedMessages.length === 0) {
    return prev.size === 0 ? prev : EMPTY_ROW_LAYOUTS
  }
  const next = new Map<string, InvertedRowLayout>()
  let allSame = prev.size === invertedMessages.length
  for (let i = 0; i < invertedMessages.length; i++) {
    const cur = invertedMessages[i]!
    const older = invertedMessages[i + 1]
    const isFirstChronological = !older && !hasMore
    const showTimestamp = older
      ? shouldShowTimestampDivider(cur.createdAt, older.createdAt)
      : !hasMore && shouldShowTimestampDivider(cur.createdAt, undefined)
    const gap = messageGap(cur.role, older?.role)
    const existing = prev.get(cur.id)
    if (
      existing &&
      existing.gap === gap &&
      existing.showTimestamp === showTimestamp &&
      existing.isFirstChronological === isFirstChronological
    ) {
      next.set(cur.id, existing)
    } else {
      allSame = false
      next.set(cur.id, { gap, showTimestamp, isFirstChronological })
    }
  }
  return allSame ? prev : next
}

export function formatEffortLabel(effort?: string): string | undefined {
  const raw = effort?.trim()
  if (!raw) return undefined
  switch (raw.toLowerCase()) {
    case 'xhigh':
      return 'XHigh'
    case 'high':
      return 'High'
    case 'medium':
      return 'Medium'
    case 'low':
      return 'Low'
    case 'minimal':
      return 'Minimal'
    case 'auto':
      return 'Auto'
    default:
      return raw.charAt(0).toUpperCase() + raw.slice(1)
  }
}

function titleToken(token: string): string {
  const lower = token.toLowerCase()
  if (lower === 'ai') return 'AI'
  if (lower === 'pro') return 'Pro'
  if (lower === 'flash') return 'Flash'
  if (lower === 'lite') return 'Lite'
  if (lower === 'mini') return 'Mini'
  if (lower === 'nano') return 'Nano'
  if (lower === 'max') return 'Max'
  if (lower === 'plus') return 'Plus'
  if (lower === 'turbo') return 'Turbo'
  if (/^v\d/i.test(token)) return 'V' + token.slice(1)
  return token.charAt(0).toUpperCase() + token.slice(1).toLowerCase()
}

/** Concise human-friendly model/runtime label for the chat header & empty state. */
export function shortModelLabel(model?: string, agent?: string): string | undefined {
  const raw = model?.trim()
  if (raw) {
    let clean = raw.replace(/^[a-z0-9_.-]+\//i, '').trim()
    clean = clean.replace(/-(?:20\d{6}|20\d{2}-\d{2}-\d{2}|latest)$/i, '')
    const lower = clean.toLowerCase()

    const orchestrator = lower.match(/^(?:gemini-pro-)?orchestrator-([a-z0-9-]+)$/)
    if (orchestrator) {
      const tier = orchestrator[1]!.split(/[-_]+/).filter(Boolean).map(titleToken).join(' ')
      return `Orchestrator ${tier}`
    }
    const geminiCodename = lower.match(/^gemini-(?:\d+(?:\.\d+)?-)?(neon|carbon|helium|hydrogen)(?:-(.+))?$/)
    if (geminiCodename) {
      const tier = titleToken(geminiCodename[1]!)
      const extra = geminiCodename[2]
        ? ' ' + geminiCodename[2].split(/[-_]+/).filter(Boolean).map(titleToken).join(' ')
        : ''
      return `Gemini ${tier}${extra}`
    }
    const claude = clean.match(/^claude-(opus|sonnet|haiku)-(\d+)(?:[.-](\d+))?$/i)
    if (claude) {
      const family = claude[1]!.charAt(0).toUpperCase() + claude[1]!.slice(1).toLowerCase()
      const version = claude[3] ? `${claude[2]}.${claude[3]}` : claude[2]
      return `Claude ${family} ${version}`
    }
    const claudeVerFirst = clean.match(/^claude-(\d+)(?:[.-](\d+))?-(opus|sonnet|haiku)$/i)
    if (claudeVerFirst) {
      const family = claudeVerFirst[3]!.charAt(0).toUpperCase() + claudeVerFirst[3]!.slice(1).toLowerCase()
      const version = claudeVerFirst[2] ? `${claudeVerFirst[1]}.${claudeVerFirst[2]}` : claudeVerFirst[1]
      return `Claude ${family} ${version}`
    }
    const glm = clean.match(/^glm-(\d+(?:\.\d+)?)(?:-(.+))?$/i)
    if (glm) {
      const extra = glm[2] ? ' ' + glm[2].split(/[-_]+/).filter(Boolean).map(titleToken).join(' ') : ''
      return `GLM ${glm[1]}${extra}`
    }
    const deepseek = clean.match(/^deepseek-v(\d+(?:\.\d+)?)(?:-(.+))?$/i)
    if (deepseek) {
      const extra = deepseek[2] ? ' ' + deepseek[2].split(/[-_]+/).filter(Boolean).map(titleToken).join(' ') : ''
      return `DeepSeek V${deepseek[1]}${extra}`
    }
    return clean
  }
  return formatAgentName(agent)
}

export function toolSteps(tools: NonNullable<Message['tools']>) {
  const failed = tools.filter((tool) => !!tool.error || /^(failed|error|denied)$/i.test(tool.status))
  // A failed step stays visible even at the end of a long run. Do not infer
  // purpose or success from arguments, output, or the surrounding answer.
  const visible = failed.length ? failed : tools
  const names = visible.slice(0, 2).map(({ name }) => {
    const chars = Array.from(name.replace(/\s+/g, ' ').trim())
    return chars.length > 28 ? chars.slice(0, 27).join('') + '…' : chars.join('')
  })
  return { names, failures: failed.length, more: visible.length > names.length }
}

export function toolLabel(
  count: number,
  steps: ReturnType<typeof toolSteps>,
  t: (zh: string, en: string) => string,
) {
  const names = steps.names.map((name) => (name === 'ask_user' ? t('询问用户', 'Ask user') : name))
  return [
    count > 1 && t(count + ' 个工具步骤', count + ' tool steps'),
    count > 1 && steps.failures && t(steps.failures + ' 个失败', steps.failures + ' failed'),
    names.join(t('、', ', ')) + (steps.more ? '…' : ''),
    count === 1 && steps.failures && t('失败', 'Failed'),
  ]
    .filter(Boolean)
    .join(' · ')
}

export function requestKey(h: Pick<Host, 'key' | 'environmentId'>, p: Pending) {
  return JSON.stringify([h.key, h.environmentId, p.conversationId, p.runId, p.interactionId, p.kind])
}

export function formKey(key: string, p: Pending) {
  // Retain a folded form across host refreshes, never across changed prompts.
  return JSON.stringify([
    key,
    p.questions?.map((q) => [
      q.id,
      q.prompt,
      q.isSecret,
      q.required,
      q.allowCustom,
      q.allowMultiple,
      q.valueSchema,
      q.options.map((o) => [o.id, o.label, o.description]),
    ]),
  ])
}

export function requestSelection(keys: string[], active?: string, folded?: string) {
  const expanded = !!active && keys.includes(active)
  const selected = expanded ? active : folded && keys.includes(folded) ? folded : keys[0]
  const index = selected ? keys.indexOf(selected) : -1
  const next = keys.length > 1 ? keys[(index + 1) % keys.length] : undefined
  return { expanded, selected, next }
}

// Keep history above an ordinary request. On a short or keyboard-sized pane
// make room for a field, the collapse control and a fixed row of actions.
export function requestHeight(viewport: number, fontScale: number, keyboard: boolean, touch: number) {
  const space = Math.max(0, viewport - 12)
  if (keyboard) return space
  // Header, three choices, submit, two prompt lines and the gaps between them.
  const shortForm = 5 * touch + 2 * 24 * fontScale + 32
  return Math.min(space, Math.max(shortForm, Math.floor((space * 2) / 3)))
}

export const EMPTY_COMPACTIONS_MAP: ReadonlyMap<string, readonly CompactionMarker[]> = new Map()
export const EMPTY_HANDOFFS_MAP: ReadonlyMap<string, readonly AgentHandoff[]> = new Map()

function sameArrayItems<T>(a: readonly T[] | undefined, b: readonly T[]): boolean {
  if (!a || a.length !== b.length) return false
  for (let i = 0; i < a.length; i++) {
    if (a[i] !== b[i]) return false
  }
  return true
}

/**
 * Groups Compaction/Clear markers by `afterMessageId`, preserving ALL markers
 * sharing the same `afterMessageId` in order (instead of overwriting prior entries).
 */
export function groupCompactionsByMessageId(
  prev: ReadonlyMap<string, readonly CompactionMarker[]>,
  compactions?: readonly CompactionMarker[],
): ReadonlyMap<string, readonly CompactionMarker[]> {
  if (!compactions?.length) return EMPTY_COMPACTIONS_MAP
  const map = new Map<string, CompactionMarker[]>()
  for (const marker of compactions) {
    if (!marker.afterMessageId) continue
    const list = map.get(marker.afterMessageId)
    if (list) list.push(marker)
    else map.set(marker.afterMessageId, [marker])
  }
  if (map.size === 0) return EMPTY_COMPACTIONS_MAP
  let allSame = prev.size === map.size
  const next = new Map<string, readonly CompactionMarker[]>()
  for (const [k, list] of map) {
    const oldList = prev.get(k)
    if (sameArrayItems(oldList, list)) {
      next.set(k, oldList!)
    } else {
      allSame = false
      next.set(k, list)
    }
  }
  return allSame ? prev : next
}

export function groupHandoffsByMessageId(
  prev: ReadonlyMap<string, readonly AgentHandoff[]>,
  handoffs?: readonly AgentHandoff[],
): ReadonlyMap<string, readonly AgentHandoff[]> {
  if (!handoffs?.length) return EMPTY_HANDOFFS_MAP
  const map = new Map<string, AgentHandoff[]>()
  for (const handoff of handoffs) {
    if (!handoff.afterMessageId) continue
    const list = map.get(handoff.afterMessageId)
    if (list) list.push(handoff)
    else map.set(handoff.afterMessageId, [handoff])
  }
  if (map.size === 0) return EMPTY_HANDOFFS_MAP
  let allSame = prev.size === map.size
  const next = new Map<string, readonly AgentHandoff[]>()
  for (const [k, list] of map) {
    const oldList = prev.get(k)
    if (sameArrayItems(oldList, list)) {
      next.set(k, oldList!)
    } else {
      allSame = false
      next.set(k, list)
    }
  }
  return allSame ? prev : next
}

function formatModelDeltaEndpoint(
  sel: TurnModelSelection,
  showProvider: boolean,
  showModel: boolean,
  showEffort: boolean,
): string {
  const modelLabel = sel.modelName || shortModelLabel(sel.model) || 'Auto'
  return [
    showProvider ? sel.providerName || formatAgentName(sel.provider) : undefined,
    showModel ? modelLabel : undefined,
    showEffort ? formatEffortLabel(sel.effort) || 'Auto' : undefined,
  ]
    .filter(Boolean)
    .join(' ')
}

export function formatTurnModelDelta(
  turn?: TurnModelTransition,
): { left: string; right: string; providerChanged: boolean } | null {
  if (!turn?.previous) return null
  const from = turn.previous
  const to = turn.current
  const providerChanged = Boolean(from.provider && to.provider && from.provider !== to.provider)
  const modelChanged = providerChanged || (from.model ?? '') !== (to.model ?? '')
  const effortChanged =
    (from.effort ?? '') !== (to.effort ?? '') && (!modelChanged || Boolean(from.effort && to.effort))
  if (!modelChanged && !effortChanged) return null
  const left = formatModelDeltaEndpoint(from, providerChanged, modelChanged, effortChanged)
  const right = formatModelDeltaEndpoint(to, providerChanged, modelChanged, effortChanged)
  if (!left || !right || left === right) return null
  return { left, right, providerChanged }
}

export function revealField(
  offset: number,
  top: number,
  height: number,
  fieldTop: number,
  fieldHeight: number,
) {
  if (height <= 0 || fieldHeight <= 0) return offset
  const inset = Math.min(6, Math.max(0, (height - fieldHeight) / 2))
  const bottom = top + height - inset
  const delta = fieldTop < top + inset ? fieldTop - top - inset : Math.max(0, fieldTop + fieldHeight - bottom)
  return Math.max(0, offset + delta)
}

export type BotTurnHeaderMode = 'none' | 'work_log' | 'live_indicator' | 'standalone'

/**
 * Resolves the Bot owning a conversation across main Bot home threads,
 * Bot sub-topics, and scheduled threads.
 */
export function resolveConversationBot<T extends { id: string; homeConversationId?: string }>(
  bots: readonly T[],
  conversationId: string,
  chatBotId?: string,
  threadBotId?: string,
): T | undefined {
  const explicitBotId = chatBotId || threadBotId
  if (explicitBotId) {
    const byId = bots.find((b) => b.id === explicitBotId)
    if (byId) return byId
  }
  return bots.find((b) => b.homeConversationId === conversationId)
}

/**
 * Picks the single header slot that renders the Bot avatar (`BotFace`) and
 * bottom horizontal divider for an assistant message, guaranteeing zero
 * duplicate headers and zero layout shift across streaming transitions.
 */
export function resolveBotTurnHeaderMode({
  hasBot,
  isUser,
  hasLeadingWorkLog,
  isLiveWaitIndicator,
  hasVisibleBody,
}: {
  hasBot: boolean
  isUser: boolean
  hasLeadingWorkLog: boolean
  isLiveWaitIndicator: boolean
  hasVisibleBody: boolean
}): BotTurnHeaderMode {
  if (!hasBot || isUser) return 'none'
  if (hasLeadingWorkLog) return 'work_log'
  if (isLiveWaitIndicator) return 'live_indicator'
  return hasVisibleBody ? 'standalone' : 'none'
}

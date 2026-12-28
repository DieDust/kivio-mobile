import { routesOf } from '../core/devices'
import { isPlain } from '../core/journal'
import { findRemoteModel } from '../core/modelEffort'
import type { Agent, Host, Mobile } from '../core/types'
import { needsAuth } from './feed'
import type { Page } from './flow'

export type ComposeTarget = {
  hostId: string
  environmentId: string
  hostKeyId?: string
  projectId?: string
  setId?: string
}

export type ComposeRunDefaults = {
  agentId?: string
  modelId?: string
  providerId?: string
  reasoning?: string
}

export type ComposeMemory = {
  target?: ComposeTarget
  byScope?: Record<string, ComposeRunDefaults>
  lastRun?: ComposeRunDefaults
}

function safeId(value: unknown): value is string {
  return typeof value === 'string' && value.length > 0 && value.length <= 512 && isPlain(value)
}

export function composeScopeKey(environmentId: string, projectId?: string, setId?: string) {
  return JSON.stringify([environmentId, projectId || '', setId || ''])
}

function readRunDefaults(raw: unknown): ComposeRunDefaults | undefined {
  if (!raw || typeof raw !== 'object') return undefined
  const obj = raw as Record<string, unknown>
  const agentId = safeId(obj.agentId) ? obj.agentId : undefined
  const modelId = safeId(obj.modelId) ? obj.modelId : undefined
  const providerId = safeId(obj.providerId) ? obj.providerId : undefined
  if (!agentId && !modelId) return undefined
  const reasoning = modelId && safeId(obj.reasoning) && obj.reasoning.length <= 64 ? obj.reasoning : undefined
  return { agentId, modelId, providerId, ...(reasoning && reasoning !== 'default' ? { reasoning } : {}) }
}

function readTarget(raw: unknown): ComposeTarget | undefined {
  if (!raw || typeof raw !== 'object') return
  const { hostId, environmentId, hostKeyId, projectId, setId } = raw as Record<string, unknown>
  if (!safeId(hostId) || !safeId(environmentId) ||
    (hostKeyId !== undefined && !safeId(hostKeyId)) ||
    (projectId !== undefined && !safeId(projectId)) ||
    (setId !== undefined && !safeId(setId)) ||
    (projectId !== undefined && setId !== undefined)) return
  return {
    hostId, environmentId,
    ...(hostKeyId ? { hostKeyId } : {}),
    ...(projectId ? { projectId } : setId ? { setId } : {}),
  }
}

export function readComposeMemory(raw: string | null): ComposeMemory {
  if (!raw || raw.length > 16384) return {}
  try {
    const data = JSON.parse(raw) as Record<string, unknown>
    if (!data || typeof data !== 'object') return {}
    const result: ComposeMemory = {}
    const target = readTarget(data.target)
    if (target) result.target = target
    const lastRun = readRunDefaults(data.lastRun)
    if (lastRun) result.lastRun = sharedRun(lastRun)
    if (data.byScope && typeof data.byScope === 'object') {
      const entries: [string, ComposeRunDefaults][] = []
      for (const [k, v] of Object.entries(data.byScope as Record<string, unknown>)) {
        if (entries.length >= 24) break
        if (!safeId(k)) continue
        const parsed = readRunDefaults(v)
        if (parsed) entries.push([k, parsed])
      }
      if (entries.length) result.byScope = Object.fromEntries(entries)
    }
    return result
  } catch {
    return {}
  }
}

export function rememberComposeTarget(memory: ComposeMemory, target: ComposeTarget): ComposeMemory {
  const checked = readTarget(target)
  return checked ? { ...memory, target: checked } : memory
}

// Restore an explicit effort in its own workspace only, never on an
// unrelated computer just because it publishes the same model id.
function sharedRun({ agentId, modelId, providerId }: ComposeRunDefaults): ComposeRunDefaults {
  return { agentId, modelId, providerId }
}

export function rememberComposeRun(
  memory: ComposeMemory,
  scopeKey: string,
  run: ComposeRunDefaults,
): ComposeMemory {
  const clean = readRunDefaults(run)
  if (!clean || !safeId(scopeKey)) return memory
  const prev = memory.byScope || {}
  const entries = Object.entries(prev).filter(([k]) => k !== scopeKey)
  entries.push([scopeKey, clean])
  const trimmed = entries.slice(-24)
  return {
    ...memory,
    lastRun: sharedRun(clean),
    byScope: Object.fromEntries(trimmed),
  }
}

// Absence is an explicit chat scope. An obsolete or malformed group never
// becomes a request to send the same text outside that group.
export function canComposeIn(host: Host, projectId?: string, setId?: string) {
  if (!host.writable || host.status !== 'online' || host.directoryReady === false) return false
  if (projectId !== undefined)
    return setId === undefined && !!projectId && host.projects.some((p) => p.id === projectId)
  if (setId !== undefined) return !!setId && host.sets.some((s) => s.id === setId)
  return true
}

export function currentComposeHost(
  client: Pick<Mobile, 'snapshot'>,
  owner: Pick<Host, 'key' | 'environmentId' | 'hostKeyId'>,
  projectId?: string,
  setId?: string,
) {
  const host = routesOf(client.snapshot()).find((item) => item.key === owner.key)
  if (!host || needsAuth(host) || host.environmentId !== owner.environmentId || host.hostKeyId !== owner.hostKeyId)
    throw Error('REVOKED')
  if (!canComposeIn(host, projectId, setId)) throw Error('STALE')
  return host
}

// Generic compose shortcuts restore an explicit choice. The computer's
// All chats button bypasses this heuristic and always opens its own draft.
export function resolveComposePage(hosts: Host[], memory?: ComposeMemory): Page {
  const usable = hosts.filter((h) => canComposeIn(h))
  const remembered = memory?.target
  if (remembered) {
    const match = usable.find((h) => h.key === remembered.hostId &&
      h.environmentId === remembered.environmentId &&
      (!remembered.hostKeyId || h.hostKeyId === remembered.hostKeyId))
    const { projectId, setId } = remembered
    if (!match || !canComposeIn(match, projectId, setId)) return { name: 'choose' }
    return { name: 'new', hostId: match.key, ...(projectId ? { projectId } : setId ? { setId } : {}) }
  }

  let recent: { updatedAt: number; page: Extract<Page, { name: 'new' }> } | undefined
  for (const host of usable) {
    for (const { archived, botId, projectId, setId, updatedAt } of host.threads) {
      if (archived || botId || !canComposeIn(host, projectId, setId)) continue
      if (!recent || updatedAt > recent.updatedAt) {
        recent = {
          updatedAt,
          page: { name: 'new', hostId: host.key, ...(projectId ? { projectId } : setId ? { setId } : {}) },
        }
      }
    }
  }
  if (recent) return recent.page
  return usable.length === 1 ? { name: 'new', hostId: usable[0]!.key } : { name: 'choose' }
}

/** Resolve initial agent/model from remembered defaults without forcing stale errors on first load. */
export function resolveDefaultRun(agents?: Agent[], saved?: ComposeRunDefaults) {
  if (!agents?.length) return { agent: undefined, model: undefined }
  const savedAgent = saved?.agentId ? agents.find((a) => a.id === saved.agentId && !a.unavailable) : undefined
  const agent = savedAgent || agents.find((a) => !a.unavailable)
  if (!agent) return { agent: undefined, model: undefined }
  if (savedAgent && saved?.modelId) {
    const matched = findRemoteModel(agent.models, saved.modelId, saved.providerId)
    if (matched) {
      const exact = matched.id === saved.modelId && matched.providerId === saved.providerId
      const level = exact ? saved.reasoning : undefined
      const valid = level && (['builtin', 'chat'].includes(agent.id) || matched.effortLevels?.includes(level))
      return { agent, model: matched, effort: valid ? level : undefined }
    }
    if (agent.models.some((m) => m.id === saved.modelId))
      return { agent, model: undefined, needsProvider: true }
  }
  return { agent, model: agent.models[0] }
}

/** Concise model/agent label for the model control (e.g. "Claude Code · Opus 4.6"). */
export function formatComposerModelLabel(agentName?: string, modelName?: string) {
  const a = agentName?.trim()
  const m = modelName?.trim()
  if (!a && !m) return ''
  if (!m) return a || ''
  if (!a || a === 'Kivio Agent' || a === 'Kivio') return m
  const lowerA = a.toLowerCase()
  const lowerM = m.toLowerCase()
  if (lowerM === lowerA || lowerM.startsWith(lowerA + ' ')) return m
  const firstWord = a.split(/\s+/)[0] || ''
  if (firstWord.length >= 4 && lowerM.startsWith(firstWord.toLowerCase() + ' ')) {
    const trimmed = m.slice(firstWord.length).trim()
    if (trimmed) return `${a} · ${trimmed}`
  }
  return `${a} · ${m}`
}

// Re-resolve a prior choice after reconnecting. An explicit provider/model
// selection must never silently turn into the first model in a new catalog.
export function conversationModel(agent?: Agent, choice?: Agent['models'][number]) {
  return choice
    ? agent?.models.find((m) => m.id === choice.id && m.providerId === choice.providerId)
    : agent?.models[0]
}

export async function moveFirstMessage(
  client: Pick<Mobile, 'snapshot' | 'draft'>,
  owner: Pick<Host, 'key' | 'environmentId' | 'hostKeyId'>,
  origin: string,
  target: string,
  text: string,
) {
  const current = () => currentComposeHost(client, owner)
  const initial = current()
  const existing = initial.drafts[target]
  if (
    origin === target ||
    initial.drafts[origin] !== text ||
    (existing && existing !== text) ||
    initial.uploads[target]?.length
  )
    return false

  // The journal publishes an edit synchronously and coalesces pending saves.
  // Re-check both ends after each write before clearing or sending anything.
  await client.draft(owner.key, target, text)
  const saved = current()
  if (saved.drafts[origin] !== text || saved.drafts[target] !== text || saved.uploads[target]?.length)
    return false
  await client.draft(owner.key, origin, '')
  const ready = current()
  return ready.drafts[target] === text && !ready.uploads[target]?.length
}

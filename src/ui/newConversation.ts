import { routesOf } from '../core/devices'
import { isPlain } from '../core/journal'
import { findRemoteModel } from '../core/modelEffort'
import type { Agent, Host, Mobile } from '../core/types'
import { needsAuth } from './feed'
import type { Page } from './flow'

export type ComposeTarget = {
  hostId: string
  environmentId: string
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

export function readComposeMemory(raw: string | null): ComposeMemory {
  if (!raw || raw.length > 16384) return {}
  try {
    const data = JSON.parse(raw) as Record<string, unknown>
    if (!data || typeof data !== 'object') return {}
    const result: ComposeMemory = {}
    const t = data.target as Record<string, unknown> | undefined
    if (
      t &&
      typeof t === 'object' &&
      safeId(t.hostId) &&
      safeId(t.environmentId) &&
      (safeId(t.projectId) || safeId(t.setId))
    ) {
      result.target = {
        hostId: t.hostId,
        environmentId: t.environmentId,
        ...(safeId(t.projectId) ? { projectId: t.projectId } : { setId: t.setId as string }),
      }
    }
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
  if (!safeId(target.hostId) || !safeId(target.environmentId)) return memory
  if (!safeId(target.projectId) && !safeId(target.setId)) return memory
  return {
    ...memory,
    target: {
      hostId: target.hostId,
      environmentId: target.environmentId,
      ...(safeId(target.projectId) ? { projectId: target.projectId } : { setId: target.setId }),
    },
  }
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

function hostHasTarget(host: Host, projectId?: string, setId?: string) {
  if (projectId) return host.projects.some((p) => p.id === projectId)
  if (setId) return host.sets.some((s) => s.id === setId)
  return false
}

/** Resolve the single-tap compose destination (like T3 Code's remembered draft project).
 * Falls back to the project/set chooser only when no usable host has a project or set yet. */
export function resolveComposePage(hosts: Host[], memory?: ComposeMemory): Page {
  const usable = hosts.filter((h) => !needsAuth(h) && h.status !== 'upgrade')
  if (!usable.length) return { name: 'choose' }

  // 1. Honor the user's last remembered host + project/set when still valid.
  const remembered = memory?.target
  if (remembered) {
    const match = usable.find(
      (h) =>
        h.key === remembered.hostId &&
        h.environmentId === remembered.environmentId &&
        hostHasTarget(h, remembered.projectId, remembered.setId),
    )
    if (match) {
      return {
        name: 'new',
        hostId: match.key,
        ...(remembered.projectId ? { projectId: remembered.projectId } : { setId: remembered.setId }),
      }
    }
  }

  // 2. Otherwise pick the project/set of the most recently active thread (preferring online hosts).
  const ordered = [
    ...usable.filter((h) => h.status === 'online'),
    ...usable.filter((h) => h.status !== 'online'),
  ]
  let bestThread: { updatedAt: number; online: boolean; page: Extract<Page, { name: 'new' }> } | undefined
  for (const h of ordered) {
    const online = h.status === 'online'
    for (const thread of h.threads) {
      if (thread.archived) continue
      const page: Extract<Page, { name: 'new' }> | undefined =
        thread.projectId && hostHasTarget(h, thread.projectId, undefined)
          ? { name: 'new', hostId: h.key, projectId: thread.projectId }
          : thread.setId && hostHasTarget(h, undefined, thread.setId)
            ? { name: 'new', hostId: h.key, setId: thread.setId }
            : undefined
      if (!page) continue
      if (
        !bestThread ||
        (online && !bestThread.online) ||
        (online === bestThread.online && thread.updatedAt > bestThread.updatedAt)
      ) {
        bestThread = { updatedAt: thread.updatedAt, online, page }
      }
    }
  }
  if (bestThread) return bestThread.page

  // 3. Otherwise pick the first available project or set on the first usable host.
  for (const h of ordered) {
    if (h.projects[0]) return { name: 'new', hostId: h.key, projectId: h.projects[0].id }
    if (h.sets[0]) return { name: 'new', hostId: h.key, setId: h.sets[0].id }
  }

  return { name: 'choose' }
}

// The phone's "all chats" button is tied to one already verified host.
// Never jump to a different computer or hide a project-less draft.
export function scopedPhoneCompose(
  host: Host,
  memory: ComposeMemory,
  fallback: Extract<Page, { name: 'new' }>,
): Extract<Page, { name: 'new' }> {
  if (host.key !== fallback.hostId || fallback.projectId || fallback.setId ||
    host.drafts['new:' + JSON.stringify([null, null])]?.trim()) return fallback
  const target = memory.target
  const known = target?.hostId === host.key && target.environmentId === host.environmentId &&
    hostHasTarget(host, target.projectId, target.setId)
  if (!known && host.projects.length + host.sets.length !== 1) return fallback
  const page = resolveComposePage([host], memory)
  return page.name === 'new' ? page : fallback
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
  owner: Pick<Host, 'key' | 'environmentId'>,
  origin: string,
  target: string,
  text: string,
) {
  const current = () => {
    const host = routesOf(client.snapshot()).find((h) => h.key === owner.key && h.environmentId === owner.environmentId)
    if (!host || needsAuth(host)) throw Error('REVOKED')
    return host
  }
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

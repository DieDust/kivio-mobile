import type { AppleProfile } from '../system'
import type { AppleMode } from './appleTask'
import { decisionOnly, type ModelChoices, type ModelSource } from './modelRoles'

export type AppleGroup = ModelSource & { entries: { id: string; model: string; levels: string }[] }

export function appleGroups(profile: AppleProfile): AppleGroup[] {
  const groups: AppleGroup[] = []
  const ids = new Set(['device', 'off'])
  try {
    const raw: unknown = JSON.parse(profile.catalog || '[]')
    if (!Array.isArray(raw)) return []
    for (const g of raw) {
      if (
        !g ||
        typeof g.id !== 'string' ||
        !g.id ||
        ids.has(g.id) ||
        typeof g.name !== 'string' ||
        typeof g.base !== 'string' ||
        !Array.isArray(g.entries)
      )
        return []
      ids.add(g.id)
      const entries: AppleGroup['entries'] = []
      for (const entry of g.entries) {
        if (
          !entry ||
          typeof entry.id !== 'string' ||
          !entry.id ||
          ids.has(entry.id) ||
          typeof entry.model !== 'string' ||
          !entry.model
        )
          return []
        ids.add(entry.id)
        entries.push({
          id: entry.id,
          model: entry.model,
          levels: typeof entry.levels === 'string' ? entry.levels : '',
        })
      }
      groups.push({
        id: g.id,
        name: g.name,
        endpoint: g.base,
        models: entries.map((row) => row.model),
        entries,
      })
    }
  } catch {
    return []
  }
  return groups
}

export function appleModels(profile: AppleProfile, groups: AppleGroup[], deviceLabel: string): ModelChoices {
  return {
    installed: true,
    profiles: [
      { id: 'device', model: deviceLabel, endpoint: 'device' },
      ...groups.flatMap((g) =>
        g.entries.map(({ id, model }) => ({
          id,
          model,
          name: g.name,
          service: g.id,
          endpoint: g.endpoint,
        })),
      ),
    ],
    assignments: {
      chat: profile.enabled === 'yes' ? profile.chatId || '' : 'device',
      decision: profile.decisionId || '',
      light: profile.lightOff === 'yes' ? 'off' : profile.lightId || '',
    },
  }
}

export function separatePlanner(profile: AppleProfile) {
  // An explicit empty ID means off, even if a stale label remains in a
  // cached snapshot. Older bridges had only the saved model names.
  if (profile.enabled !== 'yes' || !profile.decision || profile.decisionId === '') return false
  return profile.decisionId && profile.chatId
    ? profile.decisionId !== profile.chatId
    : profile.decision !== profile.model
}

export type ApplePlanningRoute = 'chat' | 'shared' | 'planner' | 'classifier'

/** Resolve every new request, including a correction. An uploaded document,
 * a rewrite or an explicitly selected private skill stays on the chat path.
 * A classifier gets only plain standalone text and a closed choice list. */
export function applePlanningRoute(profile: AppleProfile, input: {
  mode: AppleMode
  attachment: boolean
  revision: boolean
  manualSkill: boolean
  spoken: boolean
  hasContext: boolean
}): ApplePlanningRoute {
  if (profile.enabled !== 'yes' || !profile.model || !profile.decision ||
      input.mode !== 'plan' || input.attachment || input.revision || input.manualSkill) return 'chat'
  if (profile.decisionId && profile.decisionId === profile.chatId && profile.decision === profile.model &&
      !decisionOnly(profile.model)) return 'shared'
  if (!separatePlanner(profile)) return 'chat'
  if (decisionOnly(profile.decision)) return input.spoken || input.hasContext ? 'chat' : 'classifier'
  return 'planner'
}

// Keep manually entered IDs and saved models when a provider returns only a partial list.
export function groupSelection(selected: string[], manual: string) {
  const tokens = manual.split(/[\s,，]+/).filter(Boolean)
  return [...new Set([...selected, ...tokens])]
}
export function appleModelRows(selected: string[], fetched: string[], query: string) {
  const match = query.trim().toLowerCase()
  return [...new Set([...fetched, ...selected])].filter((model) =>
    model.toLowerCase().includes(match) || (decisionOnly(model) && 'openai decisions 决策模型'.includes(match)))
}

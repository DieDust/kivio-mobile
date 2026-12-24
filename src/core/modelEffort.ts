import { check, object, record, str, type Row } from './decode'
import type { Agent } from './types'

export type RemoteModel = Agent['models'][number]

function options(raw: unknown) {
  if (!Array.isArray(raw)) return []
  const values = raw.slice(0, 32).map((x) => str(record(x) ? x.id : x)?.trim())
  return [
    ...new Set(
      values.filter(
        (v): v is string =>
          !!v && v.length <= 64 && !/[\x00-\x1f\x7f]/.test(v) && v.toLowerCase() !== 'default',
      ),
    ),
  ]
}

// This is the desktop conversation protocol. A separate CLI can support its own effort IDs.
export function desktopEffort(raw: unknown) {
  const value = object(raw)
  check(Array.isArray(value.levels))
  const off = value.offMode ?? value.off_mode
  if (off === 'not_applicable') return []
  const values = options(value.levels).filter((v) => v !== 'off')
  if (
    off === 'supported' ||
    off === 'upfront_only' ||
    (off !== 'unsupported' && value.levels.includes('off'))
  ) {
    // For a toggle-only provider the desktop encodes "On" as high.
    return ['off', ...(values.length || off !== 'supported' ? values : ['high'])]
  }
  return values
}

export function externalEffort(agentId: string, models: RemoteModel[], source: Row) {
  const raw = source.reasoningByModel ?? source.reasoning_by_model
  const byId = record(raw) ? raw : {}
  const shared = options(source.reasoningOptions ?? source.reasoning_options)
  const switches = shared.every((v) => /^(on|off|true|false|enabled|disabled)$/i.test(v))
  for (const model of models) {
    // Older Antigravity snapshots baked the effort into the model instead of a separate setting.
    if (
      agentId === 'antigravity' &&
      model.id !== 'default' &&
      (/-(low|medium|high|xhigh|max)$/i.test(model.id) ||
        /\((low|medium|high|xhigh|max)\)\s*$/i.test(model.name))
    )
      continue
    const levels = Object.hasOwn(byId, model.id) ? options(byId[model.id]) : switches ? [] : shared
    if (levels.length) model.effortLevels = levels
  }
}

export function findRemoteModel(models: RemoteModel[], model?: string, providerId?: string) {
  if (!model) return undefined
  const exact = models.filter((m) => m.id === model)
  const pool = exact.length ? exact : models.filter((m) => m.name === model)
  const matches = providerId ? pool.filter((m) => m.providerId === providerId) : pool
  // A bare id can be published by several providers. Never choose a provider implicitly.
  return matches.length === 1 ? matches[0] : undefined
}

export function remoteChoiceKey(agentId?: string, model?: RemoteModel) {
  return JSON.stringify([agentId, model?.providerId, model?.id])
}

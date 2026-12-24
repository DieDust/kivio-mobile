import type { Agent } from '../core/types'

/** Rows with no ambiguous choice can be committed directly. Opening another
 * agent's catalog must not change the current conversation on the desktop. */
export function agentTap(agent: Agent, activeId: string | undefined, locked: boolean, readOnly: boolean) {
  if (readOnly || agent.unavailable || (locked && agent.id !== activeId)) return 'disabled'
  if (agent.id === activeId) return 'current'
  if (agent.models.length === 0) return 'default'
  if (agent.models.length === 1) return 'single'
  return 'models'
}

/** Track is inset from both curved ends of the menu. No visible track at rest. */
export function catalogThumb(view: number, content: number) {
  if (view < 42 || content <= view + 1 || !Number.isFinite(content)) return
  const top = 6,
    track = view - 2 * top
  const height = Math.min(track * 0.78, Math.max(22, (track * view) / content))
  return { top, height, travel: track - height, range: content - view }
}

export function orderedAgents(agents: readonly Agent[], selectedId?: string) {
  const active = agents.filter((a) => a.id === selectedId)
  const others = agents.filter((a) => a.id !== selectedId)
  return [...active, ...others.filter((a) => !a.unavailable), ...others.filter((a) => a.unavailable)]
}

import type { PhoneView, PhoneGroup } from '../../modules/kivio-agent'
import type { Host } from '../core/types'
import { matchesTerms, searchTerms } from './filters'

export type Thread = PhoneView['history'][number]
export type Kind = PhoneGroup['kind']
export type Shelf = 'recent' | Kind | 'archived'

/** Work in the inset workspace above the IME. On a book fold the project
 * belongs to the left pane. Keep the dialog and its center off the hinge. */
export function editorFrame(width: number, height: number, pane?: number) {
  const safe = Math.max(0, Math.min(width, pane ?? width))
  // Short windows can use both columns or a single row of real touch targets.
  const span = Math.min(safe, height < 220 ? 596 : 438)
  return { left: (safe - span) / 2 + 12, width: Math.max(0, span - 24), height: Math.max(0, height) }
}

/** The layout receives the measured span, including both 12dp margins. */
export function editorLayout(width: number, height: number, fields: number) {
  const available = Math.max(0, Math.floor(height * 0.96) - 1)
  const compact = height > 0 && available < (fields === 2 ? 320 : 225)
  // Below two 48dp rows keep the editor mounted, but put both fields and
  // two accessible icon buttons on the same line above the IME.
  const inline = compact && fields > 0 && available < 118 && width >= 238
  const side = inline || (compact && fields === 2 && available < 206 && width >= 270)
  const inset = inline ? Math.min(8, Math.max(0, Math.floor((available - 44) / 2))) : compact ? 8 : 16
  const gap = inline ? 4 : compact ? 6 : 12
  const column = inline ? 88 + gap : side ? Math.min(116, Math.round((width - 24) * 0.34)) : 0
  // When there is only one line above the actions, spend it on the
  // editable text. The title remains part of the field's accessible name.
  const showTitle = !fields || !compact || available >= (side ? 162 : fields * 50 + 101)
  return { compact, side, column, inset, gap, showTitle, inline }
}

export const threadTitle = (t: Thread, state: Pick<PhoneView, 'bots'>, deletedBot = '已删除员工') =>
  (t.bot ? (state.bots?.[t.bot]?.name ?? deletedBot) + ' · ' : '') + t.title

export function organize(state: Pick<PhoneView, 'history' | 'groups' | 'bots'>, query: string, shelf: Shelf, deletedBot?: string) {
  const terms = searchTerms(query)
  const grouped = shelf === 'project' || shelf === 'set'
  const groups = new Map(state.groups.map((g) => [g.id, g]))
  const children = new Map<string, Thread[]>()
  const flat: Thread[] = []
  let archived = 0
  const byRecency = (a: Thread, b: Thread) => Number(!!b.pinned) - Number(!!a.pinned) || b.updated - a.updated
  for (const t of state.history) {
    if (t.archived) archived++
    if (!!t.archived !== (shelf === 'archived')) continue
    const parent = groups.get(t.folder)
    if (grouped && parent?.kind !== shelf) continue
    if (!matchesTerms(terms, threadTitle(t, state, deletedBot), parent?.name)) continue
    if (!grouped || !parent) flat.push(t)
    else {
      const list = children.get(parent.id) ?? []
      list.push(t)
      children.set(parent.id, list)
    }
  }
  for (const items of children.values()) items.sort(byRecency)
  const folders = state.groups.filter((g) => g.kind === shelf && (matchesTerms(terms, g.name) || children.has(g.id)))
  return { folders, children, flat: flat.sort(byRecency), archived, term: terms.length !== 0 }
}

/** Keep the selected row reachable, and never truncate matches or the list being selected. */
export function folderPreview<T extends { id: string }>(
  threads: readonly T[], showAll: boolean, expanded: boolean, selected?: string,
) {
  const limit = 5
  const remaining = Math.max(0, threads.length - limit)
  const reveal = !!selected && threads.findIndex((t) => t.id === selected) >= limit
  if (!remaining || showAll || reveal) return { rows: threads, more: 0 }
  return { rows: expanded ? threads : threads.slice(0, limit), more: remaining }
}

export function menuPlacement(
  width: number,
  height: number,
  button: { right: number; top: number; bottom: number },
  required: number,
) {
  const room = Math.max(0, height - 16)
  const h = Math.min(room, required)
  const w = Math.min(218, Math.max(0, width - 16))
  const flip = button.bottom + 5 + h > height - 8 && button.top > height - button.bottom
  const y = flip ? button.top - 5 - h : button.bottom + 5
  return {
    left: Math.max(8, Math.min(width - 8 - w, button.right - w)),
    top: Math.max(8, Math.min(y, height - 8 - h)),
    width: w,
    maxHeight: room,
    flip,
  }
}

export function remoteFolders(host: Host, query: string, only?: Kind) {
  if (host.status !== 'online' || host.directoryReady === false) return []
  const terms = searchTerms(query)
  const kinds: readonly Kind[] = only ? [only] : ['project', 'set']
  const byGroup = { project: new Map<string, Host['threads']>(), set: new Map<string, Host['threads']>() }
  for (const t of host.threads) {
    if (t.archived) continue
    for (const kind of kinds) {
      const id = kind === 'project' ? t.projectId : t.setId
      if (!id) continue
      const rows = byGroup[kind].get(id)
      if (rows) rows.push(t)
      else byGroup[kind].set(id, [t])
    }
  }
  return kinds.flatMap((kind) =>
    (kind === 'project' ? host.projects : host.sets).flatMap((group) => {
      const candidates = byGroup[kind].get(group.id) ?? []
      const match = matchesTerms(terms, group.name, host.label, host.machine)
      const threads = (match ? candidates : candidates.filter((t) =>
        matchesTerms(terms, group.name, host.label, host.machine, t.title))).sort(
        (a, b) => Number(!!b.pinned) - Number(!!a.pinned) || b.updatedAt - a.updatedAt,
      )
      if (!threads.length && !match) return []
      const token = JSON.stringify([host.key, host.environmentId, host.hostKeyId, kind, group.id])
      const target =
        kind === 'project'
          ? { hostId: host.key, phoneProjectId: group.id }
          : { hostId: host.key, phoneSetId: group.id }
      return [{ token, kind, group, threads, target: host.writable ? target : undefined }]
    }),
  )
}

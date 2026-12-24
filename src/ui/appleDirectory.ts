import type { LocalFolder } from '../core/desktopImport'
import type { ApplePrefs, AppleThread } from './applePreferences'
import type { DirectoryTab } from './phonePlaces'
import { folderPreview } from './phoneLibrary'
import { matchesTerms, searchTerms } from './filters'

type AppleRow =
  | { type: 'chat'; key: string; thread: AppleThread }
  | { type: 'folder'; key: string; folder: LocalFolder; count: number; expanded: boolean }
  | { type: 'more'; key: string; count: number; expanded: boolean }

/** AppleShelf already maintains recency, including local continuations of
 * imported chats. Folder names are labels, only source identifies a copy. */
export function appleDirectory(
  prefs: Pick<ApplePrefs, 'threads' | 'folders' | 'bots'>,
  tab: DirectoryTab,
  query: string,
  toggled: ReadonlySet<string>,
  selected?: string,
) {
  const terms = searchTerms(query)
  const groups = new Map((prefs.folders ?? []).map((folder) =>
    [folder.source, { folder, items: [] as AppleThread[] }]))
  const rows: AppleRow[] = []
  const folders: string[] = []
  const add = (thread: AppleThread) => rows.push({ type: 'chat', key: 'chat:' + thread.id, thread })
  for (const thread of prefs.threads) {
    const matched = thread.folder ? groups.get(thread.folder) : undefined
    if (!matchesTerms(terms, matched?.folder.name, thread.title, prefs.bots[thread.bot]?.name)) continue
    if (tab === 'recent') add(thread)
    else if (matched?.folder.kind === tab) matched.items.push(thread)
  }
  if (tab !== 'recent') for (const { folder, items } of groups.values()) {
    if (folder.kind !== tab || (!items.length && !matchesTerms(terms, folder.name))) continue
    const key = 'folder:' + folder.source
    const expanded = items.length > 0 && !toggled.has(key)
    if (items.length) folders.push(key)
    rows.push({ type: 'folder', key, folder, count: items.length, expanded })
    if (!expanded) continue
    const more = 'more:' + folder.source
    const full = toggled.has(more)
    const preview = folderPreview(items, !!terms.length, full, selected)
    for (const item of preview.rows) add(item)
    if (preview.more) rows.push({ type: 'more', key: more, count: preview.more, expanded: full })
  }
  return { rows, folders, allClosed: folders.every((key) => toggled.has(key)) }
}

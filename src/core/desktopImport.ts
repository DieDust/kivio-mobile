import { sha256 } from '@noble/hashes/sha2'
import { bytesToHex, utf8ToBytes } from '@noble/hashes/utils'
import { appendHistory, readWindow } from './chat'
import { libraryDevice, type ReadLibrary } from './libraryRemote'
import type { Host, Message, Thread } from './types'

// A local copy is deliberately detached from remote workspace paths, agents,
// credentials and all executable state. The source is an opaque, device-scoped
// id. A renamed computer, or a new route to a verified host, keeps that id.
export type LocalFolder = { source: string; kind: 'project' | 'set'; name: string }
export type ImportTarget = { kind: 'project' | 'set' | 'chat'; id: string }
export type Candidate = { thread: Thread; folder?: LocalFolder }
export type Cluster = { folder?: LocalFolder; remote?: ImportTarget; rows: Candidate[] }
export type CopyTurn = { prompt: string; text: string }
export type CopyChat = {
  source: string
  version: string
  title: string
  turns: CopyTurn[]
  updated: number
  part: number
  parts: number
}
export type CopyRequest = { folder?: LocalFolder; chat?: CopyChat; onChange: 'keep' | 'copy' }
export type Copied = { id: string; result: 'created' | 'existing' | 'kept'; folderCreated: boolean }
export type CopyWriter = (req: CopyRequest) => Promise<Copied>
export type Progress = { complete: number; total: number; label: string; pages: number }
export type ImportError = 'changed' | 'oversize' | 'empty' | 'offline' | 'busy' | 'read' | 'save'
export type ImportSummary = {
  chats: number
  folders: number
  existing: number
  kept: number
  parts: number
  first?: string
  issues: { title: string; code: ImportError }[]
  stopped: boolean
}
const digest = (x: unknown) => bytesToHex(sha256(utf8ToBytes(JSON.stringify(x))))
const source = (host: Host, kind: ImportTarget['kind'], id: string) => digest([libraryDevice(host), kind, id])
const name = (v: string, len: number) =>
  Array.from(v.replace(/[\u0000-\u001f\u007f]/gu, ' ').trim())
    .slice(0, len)
    .join('')
const bytes = (s: string) => utf8ToBytes(s).length
export class CopyProblem extends Error {
  constructor(readonly code: ImportError) {
    super(code)
  }
}
export function importClusters(host: Host): Cluster[] {
  const list: Cluster[] = []
  const lookup = new Map<string, Cluster>()
  for (const [kind, folders] of [
    ['project', host.projects],
    ['set', host.sets],
  ] as const) {
    for (const g of folders) {
      const cluster: Cluster = {
        remote: { kind, id: g.id },
        folder: { source: source(host, kind, g.id), name: name(g.name, 48) || 'Kivio', kind },
        rows: [],
      }
      list.push(cluster)
      lookup.set(kind + ':' + g.id, cluster)
    }
  }
  const unfiled: Cluster = { rows: [] }
  const seen = new Set<string>()
  for (const thread of [...host.threads].sort((a, b) => b.updatedAt - a.updatedAt)) {
    if (thread.archived || seen.has(thread.id)) continue
    seen.add(thread.id)
    const cluster =
      (thread.projectId ? lookup.get('project:' + thread.projectId) : undefined) ??
      (thread.setId ? lookup.get('set:' + thread.setId) : undefined) ??
      unfiled
    cluster.rows.push({ thread, folder: cluster.folder })
  }
  return unfiled.rows.length ? [...list, unfiled] : list
}

export function effectiveSelection(clusters: Cluster[], target?: ImportTarget): Set<string> {
  const ids = new Set<string>()
  if (!target) return ids
  for (const c of clusters) {
    if (target.kind !== 'chat' && c.remote?.kind === target.kind && c.remote.id === target.id) {
      if (c.folder && !c.rows.length) ids.add('f:' + c.folder.source)
      for (const { thread } of c.rows) ids.add('t:' + thread.id)
    } else if (target.kind === 'chat' && c.rows.some((row) => row.thread.id === target.id))
      ids.add('t:' + target.id)
  }
  return ids
}

export type Choice = Candidate | { folder: LocalFolder; thread?: never }
export function chosen(clusters: Cluster[], selection: Set<string>): Choice[] {
  const result: Choice[] = []
  for (const { folder, rows } of clusters) {
    if (!rows.length && folder && selection.has('f:' + folder.source)) result.push({ folder })
    for (const row of rows) if (selection.has('t:' + row.thread.id)) result.push(row)
  }
  return result
}

export function plainTurns(messages: Message[]): CopyTurn[] {
  const result: CopyTurn[] = []
  for (const m of messages) {
    if (
      m.role === 'system' ||
      m.ircMessage ||
      m.delegationTaskId ||
      m.error ||
      m.streaming ||
      !m.content.trim()
    )
      continue
    if (m.role === 'user') {
      result.push({ prompt: m.content, text: '' })
    } else if (m.role === 'assistant') {
      if (!result.length) result.push({ prompt: '', text: m.content })
      else {
        const last = result[result.length - 1]
        last.text = last.text ? last.text + '\n\n' + m.content : m.content
      }
    }
  }
  return result
}

// Leave room for local follow-up turns and their tool results in a phone row.
// Never silently truncate a message. Long histories split at turn boundaries.
export function splitTurns(turns: CopyTurn[], budget = 240_000): CopyTurn[][] {
  const groups: CopyTurn[][] = []
  let size = 2
  let group: CopyTurn[] = []
  for (const turn of turns) {
    const cost = bytes(JSON.stringify(turn)) + 96
    if (cost + 2 > budget) throw new CopyProblem('oversize')
    if (size + cost > budget) {
      groups.push(group)
      group = []
      size = 2
    }
    group.push(turn)
    size += cost
  }
  if (group.length) groups.push(group)
  return groups
}
export async function readDesktopChat(
  host: Host,
  row: Candidate,
  read: ReadLibrary,
  beforeRead: () => void,
): Promise<CopyChat[]> {
  const t = row.thread
  if (t.status === 'running') throw new CopyProblem('busy')
  const base = { conversationId: t.id, deferToolResults: true }
  beforeRead()
  let w = readWindow(await read('chat_get_conversation_window', { ...base, markViewed: false }), t.id)
  if (
    w.chat.archived ||
    (w.chat.projectId && w.chat.projectId !== t.projectId) ||
    (w.chat.setId && w.chat.setId !== t.setId)
  )
    throw new CopyProblem('changed')
  let pages = 1
  let length = 0
  const known = new Set<string>()
  for (;;) {
    for (const m of w.chat.messages)
      if (!known.has(m.id)) {
        known.add(m.id)
        length += m.content.length
      }
    if (length > 4_000_000 || known.size > 30_000 || pages > 240) throw new CopyProblem('oversize')
    if (!w.chat.hasMore) break
    beforeRead()
    const page = await read('chat_get_conversation_page', {
      ...base,
      before: w.gap?.end ?? w.start,
      after: w.gap?.start,
    })
    try {
      w = appendHistory(w, page)
    } catch {
      throw new CopyProblem('changed')
    }
    pages++
  }
  const groups = splitTurns(plainTurns(w.chat.messages))
  if (!groups.length) throw new CopyProblem('empty')
  const title = name(w.chat.title || t.title || groups[0][0].prompt, 76) || 'Kivio'
  const updated = Math.max(0, Math.min(Date.now(), Math.floor(w.chat.updatedAt || t.updatedAt || Date.now())))
  const origin = source(host, 'chat', t.id)
  return groups.map((turns, i) => ({
    source: i === 0 ? origin : digest([origin, i]),
    version: digest(turns),
    turns,
    updated,
    title: groups.length > 1 ? title + ' (' + (i + 1) + '/' + groups.length + ')' : title,
    part: i + 1,
    parts: groups.length,
  }))
}

export async function importCopies(options: {
  host: Host
  entries: Choice[]
  read: ReadLibrary
  write: CopyWriter
  onChange: CopyRequest['onChange']
  live: () => boolean
  cancel: () => boolean
  progress: (p: Progress) => void
}): Promise<ImportSummary> {
  const { host, entries, read, write, onChange, live, cancel, progress } = options
  const out: ImportSummary = {
    chats: 0,
    folders: 0,
    parts: 0,
    existing: 0,
    kept: 0,
    issues: [],
    stopped: false,
  }
  const check = () => {
    if (cancel() || !live()) throw new CopyProblem('offline')
  }
  for (const [i, row] of entries.entries()) {
    const label = row.thread?.title || row.folder?.name || 'Kivio'
    let pages = 0
    let saving = false
    try {
      check()
      const chats = row.thread
        ? await readDesktopChat(host, { thread: row.thread, folder: row.folder }, read, () => {
            check()
            progress({ label, complete: i, total: entries.length, pages: ++pages })
          })
        : [undefined]
      let created = false,
        kept = false,
        open = ''
      for (const chat of chats) {
        check()
        saving = true
        const copy = await write({ chat, folder: row.folder, onChange })
        if (copy.folderCreated) out.folders++
        if (chat) {
          if (copy.result === 'created') {
            out.parts++
            created = true
          }
          if (copy.result === 'kept') kept = true
          open = copy.id
        }
      }
      if (open) out.first ??= open
      if (created) out.chats++
      else if (kept) out.kept++
      else if (row.thread) out.existing++
    } catch (e) {
      if (cancel()) {
        out.stopped = true
        break
      }
      const code = e instanceof CopyProblem ? e.code : !live() ? 'offline' : saving ? 'save' : 'read'
      out.issues.push({ title: label, code })
      if (code === 'offline' || code === 'save') {
        out.stopped = i + 1 < entries.length
        break
      }
    }
    progress({ label, complete: i + 1, total: entries.length, pages })
  }
  return out
}

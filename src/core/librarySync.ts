import { sha256 } from '@noble/hashes/sha2'
import { bytesToHex } from '@noble/hashes/utils'
import { toByteArray } from 'base64-js'
import type { Host, Mobile } from './types'
import type { Transport } from '../../modules/kivio-transport'
import { check, errorCode } from './decode'
import {
  basicKinds,
  libraryKinds,
  libraryDevice,
  discoverLibrary,
  projectEntry,
  utf8Bytes,
  unbase64Size,
  type RemoteRow,
  type LibraryKind,
  type CardMeta,
  type Digest,
  type Reading,
  type Listing,
  type ProjectFile,
} from './libraryRemote'

export type Policy = 'ask' | 'replace' | 'keep'
export type Resolution = 'replace' | 'keep' | 'both' | 'append'
export type Settings = { auto: boolean; kinds: LibraryKind[]; policy: Policy; append: boolean }
export type ChunkRef = { blob: string; pages: number }
export type Snapshot = CardMeta &
  ChunkRef & { size: number; date: number; edited?: boolean; appended?: boolean; offsets?: number[] }
export type RecordFile = { current: Snapshot; pending?: Snapshot; ignored?: string; archived?: boolean }
export type SyncStats = {
  added: number
  changed: number
  skipped: number
  pending: number
  bytes: number
  issues: Reading[]
  cancelled?: boolean
}
export type Collection = {
  device: string
  label: string
  config: Settings
  records: RecordFile[]
  last?: number
  stats?: SyncStats
  blocked: string[]
  trash: ChunkRef[]
}
export type SyncStatus = {
  name?: string
  at: number
  total: number
  kind?: LibraryKind
  stage: 'scan' | 'sync' | 'saving'
  bytes: number
}
export type SyncView = {
  ready: boolean
  shelves: Collection[]
  working: Record<string, SyncStatus>
  failure?: boolean
}
type Files = Pick<Transport, 'read' | 'write' | 'removeFile'>
type Client = Pick<Mobile, 'snapshot' | 'subscribe' | 'library'>
const bookName = 'paired-local-library-v1'
const partialName = 'paired-local-partial-v1'
const bytesPerBlock = 96 * 1024
const empty = (): SyncStats => ({ added: 0, changed: 0, skipped: 0, pending: 0, bytes: 0, issues: [] })
const isBinary = (kind: LibraryKind) => kind === 'media' || kind === 'source'
const fresh = (h: Host): Collection => ({
  device: libraryDevice(h),
  label: h.label || h.machine,
  records: [],
  blocked: [],
  trash: [],
  config: { auto: false, kinds: [...basicKinds], policy: 'ask', append: false },
})
const pageId = (name: string, index: number) => 'paired-local-blob-v1/' + name + '/' + index
const ref = (r: ChunkRef): ChunkRef => ({ blob: r.blob, pages: r.pages })
const canUse = (h: Host) => h.status === 'online' && h.full && h.directoryReady !== false
export const recordOf = (s: Collection, key: string) => s.records.find((r) => r.current.key === key)
export const newcomers = (s: Collection) => s.records.filter((x) => x.pending)
export const sizeOf = (s: Collection) =>
  s.records.reduce((total, i) => total + i.current.size + (i.pending?.size ?? 0), 0)
export function disposition(book: Collection, meta: CardMeta) {
  if (book.blocked.includes(meta.key)) return 'skip'
  const row = recordOf(book, meta.key)
  if (!row) return 'add'
  if (row.current.revision === meta.revision) return row.pending || row.ignored ? 'revert' : 'skip'
  if (row.pending?.revision === meta.revision || row.ignored === meta.revision) return 'skip'
  if (meta.kind === 'memory' && book.config.append) return 'append'
  if (row.current.edited || row.current.appended) return 'ask'
  return book.config.policy
}
export const sectionSize = 6000
// A nominal UTF-16 boundary inside a surrogate pair belongs to the next section.
// Keep the two edges symmetric, including when they fall between stored pages.
export function textSection(text: string, index: number) {
  const safe = (n: number) => (n > 0 && n < text.length && /[\uD800-\uDBFF]/.test(text[n - 1]) ? n - 1 : n)
  return text.slice(safe(index * sectionSize), safe((index + 1) * sectionSize))
}
export const maxEditableBytes = 1024 * 1024
export function appendMemory(original: string, incoming: string) {
  const norm = (value: string) => value.trim().replace(/[ \t]+/g, ' ')
  const seen = new Set(original.split(/\r?\n/).map(norm))
  const add: string[] = []
  for (const line of incoming.split(/\r?\n/)) {
    const key = norm(line)
    if (key && !seen.has(key)) {
      add.push(line)
      seen.add(key)
    }
  }
  if (!add.length) return original
  return original + (original.trim() ? '\n\n' : '') + add.join('\n')
}
export function planStats(book: Collection, listing: Listing) {
  const result = empty()
  for (const { meta } of listing.entries) {
    const how = disposition(book, meta)
    if (how === 'skip' || how === 'keep' || how === 'revert') {
      result.skipped++
      continue
    }
    result.bytes += meta.bytes ?? 0
    if (how === 'add') result.added++
    else if (how === 'ask') result.pending++
    else result.changed++
  }
  result.issues = listing.issues
  return result
}
function available(book: Collection): ChunkRef[] {
  return book.records.flatMap((r) => (r.pending ? [r.current, r.pending] : [r.current]))
}
function replacing(book: Collection, entry: RecordFile): Collection {
  const key = entry.current.key
  const prior = recordOf(book, key)
  return {
    ...book,
    records: prior ? book.records.map((r) => (r.current.key === key ? entry : r)) : [...book.records, entry],
  }
}

// A single writer owns the index. Chunks are immutable. A replacement becomes
// visible only after its last page and an atomic index write. Interrupted
// transfers are reclaimed on restart, never mistaken for a finished snapshot.
export class LibrarySync {
  private value: SyncView = { ready: false, shelves: [], working: {} }
  private listeners = new Set<() => void>()
  private tail: Promise<unknown> = Promise.resolve()
  private active = new Map<string, { stop: boolean; automatic: boolean }>()
  private retry = new Set<string>()
  private loaded?: Promise<void>
  private online = new Map<string, string>()
  private disconnect?: () => void
  private timer?: ReturnType<typeof setInterval>
  private foreground = false
  private running = false

  constructor(
    private mobile: Client,
    private files: Files,
    private uuid: () => string,
    private digest: Digest,
    private now = Date.now,
  ) {}
  snapshot = () => this.value
  subscribe = (cb: () => void) => {
    this.listeners.add(cb)
    return () => {
      this.listeners.delete(cb)
    }
  }
  private update(patch: Partial<SyncView>) {
    this.value = { ...this.value, ...patch }
    for (const f of this.listeners) f()
  }
  private exclusive<T>(fn: () => Promise<T>) {
    const next = this.tail.then(fn, fn)
    this.tail = next.catch(() => {})
    return next
  }
  private async erase(ref: ChunkRef) {
    check(
      typeof ref.blob === 'string' &&
        Number.isSafeInteger(ref.pages) &&
        ref.pages >= 0 &&
        ref.pages <= 1_000_000,
    )
    for (let i = 0; i < ref.pages; i++) await this.files.removeFile(pageId(ref.blob, i))
  }
  private async recover() {
    const unfinished = await this.files.read(partialName)
    if (unfinished) {
      const pending = JSON.parse(unfinished) as ChunkRef
      if (!this.value.shelves.some((s) => available(s).some((f) => f.blob === pending.blob)))
        await this.erase(pending)
      await this.files.removeFile(partialName)
    }
  }
  init() {
    return (this.loaded ??= this.exclusive(async () => {
      const body = await this.files.read(bookName)
      const parsed = body === null ? { version: 1, shelves: [] } : JSON.parse(body)
      check(parsed.version === 1 && Array.isArray(parsed.shelves), 'STORAGE')
      const shelves = parsed.shelves as Collection[]
      check(
        shelves.every(
          (s) =>
            typeof s.device === 'string' &&
            Array.isArray(s.config.kinds) &&
            Array.isArray(s.trash) &&
            Array.isArray(s.records) &&
            Array.isArray(s.blocked),
        ),
        'STORAGE',
      )
      this.update({ shelves })
      await this.recover()
      for (const s of shelves) if (s.trash.length) await this.collect(s).catch(() => {})
      this.update({ ready: true, failure: false })
    }).catch((e) => {
      this.loaded = undefined
      this.update({ failure: true })
      throw e
    }))
  }
  shelf(h: Host) {
    return this.find(libraryDevice(h)) ?? fresh(h)
  }
  find(device: string) {
    return this.value.shelves.find((s) => s.device === device)
  }
  private async commit(next: Collection, remove = false) {
    const old = this.find(next.device)
    const kept = new Set(available(next).map((s) => s.blob))
    const obsolete = old
      ? available(old)
          .filter((x) => !kept.has(x.blob))
          .map(ref)
      : []
    if (obsolete.length) next = { ...next, trash: [...next.trash, ...obsolete] }
    const shelves = this.value.shelves.filter((s) => s.device !== next.device)
    if (!remove) shelves.push(next)
    await this.files.write(bookName, JSON.stringify({ version: 1, shelves }))
    this.update({ shelves })
    if (obsolete.length) await this.collect(next).catch(() => {})
  }
  private async collect(s: Collection) {
    const all = new Set(this.value.shelves.flatMap(available).map((v) => v.blob))
    for (const item of s.trash) if (!all.has(item.blob)) await this.erase(item)
    await this.commit({ ...s, trash: [] })
  }
  async configure(h: Host, patch: Partial<Settings>, startNow = true) {
    await this.init()
    const device = libraryDevice(h)
    if (
      this.active.get(device)?.automatic &&
      (patch.auto === false || patch.kinds || patch.policy || patch.append !== undefined)
    )
      this.cancel(device)
    await this.exclusive(async () => {
      const book = this.shelf(h)
      const config = { ...book.config, ...patch }
      config.kinds = libraryKinds.filter((k) => config.kinds.includes(k))
      if (!config.kinds.length) config.auto = false
      await this.commit({ ...book, config })
    })
    if (this.find(device)?.config.auto) {
      const current = this.route(device)
      if (current) this.online.set(device, current.key)
      else this.online.delete(device)
      if (startNow && patch.auto === true) this.kick(device, true)
    } else {
      this.online.delete(device)
      this.retry.delete(device)
    }
  }
  private progress(device: string, status?: SyncStatus) {
    const working = { ...this.value.working }
    if (status) working[device] = status
    else delete working[device]
    this.update({ working })
  }
  cancel(device: string) {
    this.retry.delete(device)
    const current = this.active.get(device)
    if (current) current.stop = true
  }
  private route(device: string) {
    const state = this.mobile.snapshot()
    return [...state.hosts, ...(state.routes ?? [])].find((h) => canUse(h) && libraryDevice(h) === device)
  }
  async preview(h: Host, kinds?: LibraryKind[]) {
    await this.init()
    const book = this.shelf(h),
      live = this.route(book.device)
    check(live, 'OFFLINE')
    return discoverLibrary(
      live,
      this.mobile.library(live.key),
      kinds ?? book.config.kinds,
      this.projects(book),
      this.digest,
    )
  }
  private projects(book: Collection) {
    return book.records.flatMap((f) => (!f.archived && f.current.project ? [f.current.project] : []))
  }
  async *pages(item: Snapshot) {
    for (let i = 0; i < item.pages; i++) {
      const data = await this.files.read(pageId(item.blob, i))
      check(data !== null, 'STORAGE')
      yield data
    }
  }
  async text(item: Snapshot, limit = Number.MAX_SAFE_INTEGER) {
    check(!isBinary(item.kind), 'BINARY')
    let result = ''
    for await (const page of this.pages(item)) {
      result += page
      if (result.length >= limit)
        return result.slice(0, limit > 0 && /[\uD800-\uDBFF]/.test(result[limit - 1]) ? limit - 1 : limit)
    }
    return result
  }
  async section(item: Snapshot, index: number) {
    check(!isBinary(item.kind) && Number.isSafeInteger(index) && index >= 0, 'SIZE')
    const first = index * sectionSize,
      end = first + sectionSize
    let offset = 0,
      raw = '',
      start = 0,
      i = 0
    const bounds = item.offsets
    if (bounds?.length === item.pages) {
      while (i < item.pages - 1 && bounds[i] <= first - 1) i++
      offset = start = i ? bounds[i - 1] : 0
    }
    for (; i < item.pages; i++) {
      const block = await this.files.read(pageId(item.blob, i))
      check(block !== null, 'STORAGE')
      if (offset + block.length > first - 1) {
        if (!raw) start = offset
        raw += block
      }
      offset += block.length
      if (offset > end) break
    }
    const at = (n: number) => (n > 0 && n < raw.length && /[\uD800-\uDBFF]/.test(raw[n - 1]) ? n - 1 : n)
    return { text: raw.slice(at(first - start), at(end - start)), hasNext: offset > end || i + 1 < item.pages }
  }
  async search(items: Snapshot[], query: string, live: () => boolean = () => true) {
    const term = query.trim().toLocaleLowerCase()
    if (!term) return items
    const found: Snapshot[] = []
    for (const item of items) {
      if (!live()) break
      if ((item.name + '\n' + item.group).toLocaleLowerCase().includes(term)) found.push(item)
      else if (!isBinary(item.kind)) {
        let previous = ''
        for await (const page of this.pages(item)) {
          if (!live()) break
          const value = previous + page.toLocaleLowerCase()
          if (value.includes(term)) {
            found.push(item)
            break
          }
          previous = value.slice(1 - term.length || value.length)
        }
      }
    }
    return found
  }

  private async install(
    book: Collection,
    row: RemoteRow,
    guard: () => void,
    change: (saved: Snapshot) => Collection,
    progress?: (n: number) => void,
  ) {
    await this.recover()
    const draft: ChunkRef = { blob: this.uuid(), pages: 0 }
    const verify =
      row.meta.kind === 'source' && /^[a-f0-9]{64}$/i.test(row.meta.hash ?? '') ? sha256.create() : undefined
    const offsets: number[] = []
    let size = 0,
      committed = false
    const put = async (value: string, bytes: number) => {
      guard()
      size += bytes
      draft.pages++
      if (!isBinary(row.meta.kind)) offsets.push((offsets[offsets.length - 1] || 0) + value.length)
      check(draft.pages <= 1_000_000, 'SIZE')
      await this.files.write(partialName, JSON.stringify(draft))
      await this.files.write(pageId(draft.blob, draft.pages - 1), value)
      progress?.(size)
    }
    try {
      for await (const value of row.content()) {
        if (isBinary(row.meta.kind)) {
          const length = unbase64Size(value)
          if (verify) verify.update(toByteArray(value))
          await put(value, length)
        } else {
          let start = 0
          while (start < value.length) {
            let end = Math.min(value.length, start + bytesPerBlock)
            if (end < value.length && /[\uD800-\uDBFF]/.test(value[end - 1])) end--
            const part = value.slice(start, end)
            await put(part, utf8Bytes(part))
            start = end
          }
        }
      }
      if (isBinary(row.meta.kind) && row.meta.bytes !== undefined) check(row.meta.bytes === size, 'STALE')
      if (verify) check(bytesToHex(verify.digest()) === row.meta.hash!.toLowerCase(), 'STALE')
      if (!draft.pages) await put('', 0)
      guard()
      const next = change({
        ...row.meta,
        ...draft,
        date: this.now(),
        size,
        offsets: draft.pages > 1 && offsets.length ? offsets : undefined,
      })
      check(next.device === book.device)
      await this.commit(next)
      committed = true
      return size
    } finally {
      if (!committed)
        await this.erase(draft)
          .then(() => this.files.removeFile(partialName))
          .catch(() => {})
      else await this.files.removeFile(partialName).catch(() => {})
    }
  }
  private async stagedText(
    book: Collection,
    meta: CardMeta,
    value: string,
    next: (s: Snapshot) => Collection,
    guard = () => {},
  ) {
    return this.install(
      book,
      {
        meta,
        async *content() {
          yield value
        },
      },
      guard,
      next,
    )
  }
  private async accept(
    book: Collection,
    row: RemoteRow,
    stats: SyncStats,
    guard: () => void,
    progress: (n: number) => void,
  ) {
    const item = row.meta
    const old = recordOf(book, item.key)
    const how = disposition(book, item)
    if (how === 'skip') {
      stats.skipped++
      return
    }
    if (old && (how === 'keep' || how === 'revert')) {
      await this.commit(
        replacing(book, { current: old.current, ignored: how === 'keep' ? item.revision : undefined }),
      )
      stats.skipped++
      return
    }
    if (old && how === 'append') {
      check(old.current.size <= maxEditableBytes, 'SIZE')
      let value = ''
      for await (const chunk of row.content()) {
        value += chunk
        check(value.length <= maxEditableBytes, 'SIZE')
      }
      const merged = appendMemory(await this.text(old.current), value)
      stats.bytes += await this.stagedText(
        book,
        item,
        merged,
        (s) => replacing(book, { current: { ...s, appended: true, edited: old.current.edited } }),
        guard,
      )
      stats.changed++
      return
    }
    stats.bytes += await this.install(
      book,
      row,
      guard,
      (saved) =>
        replacing(book, old && how === 'ask' ? { current: old.current, pending: saved } : { current: saved }),
      progress,
    )
    if (how === 'add') stats.added++
    else if (how === 'ask') stats.pending++
    else stats.changed++
  }
  async sync(h: Host, options: { automatic?: boolean; only?: LibraryKind[]; project?: ProjectFile } = {}) {
    await this.init()
    const device = libraryDevice(h)
    const host = this.route(device)
    check(host, 'OFFLINE')
    check(!this.active.has(device), 'BUSY')
    const job = { stop: false, automatic: !!options.automatic }
    const stats = empty()
    const guard = () => {
      check(!job.stop, 'CANCELLED')
      const state = this.mobile.snapshot()
      check(
        [...state.hosts, ...(state.routes ?? [])].some(
          (c) => c.key === host.key && canUse(c) && libraryDevice(c) === device,
        ),
        'OFFLINE',
      )
    }
    this.active.set(device, job)
    const progress: SyncStatus = { at: 0, total: 0, stage: 'scan', bytes: 0 }
    const notify = () => this.progress(device, { ...progress })
    notify()
    try {
      const session = this.mobile.library(host.key)
      const book = this.shelf(host)
      const selected = options.only ?? book.config.kinds
      if (options.automatic && !book.config.auto) return stats
      const listed: Listing = options.project
        ? { entries: [await projectEntry(session.file, options.project)], issues: [] }
        : await discoverLibrary(host, session, selected, this.projects(book), this.digest, guard, (kind) => {
            if (kind !== progress.kind) {
              progress.kind = kind
              notify()
            }
          })
      guard()
      stats.issues = listed.issues
      progress.total = listed.entries.length
      progress.stage = 'sync'
      for (const [i, row] of listed.entries.entries()) {
        guard()
        progress.name = row.meta.name
        progress.kind = row.meta.kind
        progress.at = i + 1
        progress.bytes = stats.bytes
        notify()
        try {
          await this.exclusive(async () => {
            guard()
            let latest = this.shelf(host)
            if (options.project)
              latest = { ...latest, blocked: latest.blocked.filter((k) => k !== row.meta.key) }
            await this.accept(latest, row, stats, guard, (n) => {
              progress.bytes = stats.bytes + n
              notify()
            })
          })
        } catch (e) {
          guard()
          const code = errorCode(e) ?? (e instanceof Error ? e.message : '')
          if (code === 'STORAGE') throw e
          stats.issues.push({
            kind: row.meta.kind,
            issue:
              code === 'STALE'
                ? 'changed'
                : code === 'TOO_LARGE' && row.meta.kind === 'media'
                  ? 'upgrade'
                  : 'unavailable',
            name: row.meta.name,
          })
        }
      }
      guard()
      if (!options.project && !options.only)
        await this.exclusive(async () => {
          guard()
          await this.commit({ ...this.shelf(host), label: host.label || host.machine, last: this.now(), stats })
        })
      return stats
    } catch (e) {
      if (job.stop) return { ...stats, cancelled: true }
      throw e
    } finally {
      this.active.delete(device)
      this.progress(device)
      if (this.retry.delete(device)) this.kick(device)
    }
  }
  async resolve(device: string, key: string, action: Resolution, expected: string, currentBlob?: string) {
    await this.exclusive(async () => {
      const book = this.find(device)
      check(book, 'MISSING')
      const row = recordOf(book, key)
      check(
        row?.pending && row.pending.blob === expected && (!currentBlob || currentBlob === row.current.blob),
        'STALE',
      )
      const { current, pending } = row
      if (action === 'append') {
        check(current.kind === 'memory' || current.kind === 'note')
        check(current.size <= maxEditableBytes && pending.size <= maxEditableBytes, 'SIZE')
        const combined = appendMemory(await this.text(current), await this.text(pending))
        await this.stagedText(book, pending, combined, (s) =>
          replacing(book, { current: { ...s, appended: true, edited: current.edited } }),
        )
        return
      }
      let next = replacing(
        book,
        action === 'keep' ? { current, ignored: pending.revision } : { current: pending },
      )
      if (action === 'both')
        next = {
          ...next,
          records: [
            ...next.records,
            {
              archived: true,
              current: { ...current, key: 'archive-' + this.uuid(), name: current.name + ' · 本机副本' },
            },
          ],
        }
      await this.commit(next)
    })
  }
  async edit(device: string, item: Snapshot, body: string) {
    return this.exclusive(async () => {
      const book = this.find(device)
      check(book && (item.kind === 'memory' || item.kind === 'note' || item.kind === 'bot'))
      const old = recordOf(book, item.key)
      check(old?.current.blob === item.blob, 'STALE')
      check(item.size <= maxEditableBytes && utf8Bytes(body) <= maxEditableBytes, 'SIZE')
      if (body === (await this.text(item))) return
      await this.stagedText(book, item, body, (s) =>
        replacing(book, { ...old, current: { ...s, edited: true } }),
      )
    })
  }
  async remove(device: string, key: string, expected?: string) {
    await this.exclusive(async () => {
      const shelf = this.find(device)
      check(shelf)
      const item = recordOf(shelf, key)
      if (!item) return
      check(!expected || item.current.blob === expected, 'STALE')
      await this.commit({
        ...shelf,
        records: shelf.records.filter((x) => x !== item),
        blocked: item.archived || item.current.kind === 'file' ? shelf.blocked : [...shelf.blocked, key],
      })
    })
  }
  async restore(device: string) {
    await this.exclusive(async () => {
      const s = this.find(device)
      check(s)
      await this.commit({ ...s, blocked: [] })
    })
  }
  async forget(device: string) {
    this.cancel(device)
    await this.exclusive(async () => {
      const book = this.find(device)
      if (!book) return
      const next = { ...book, records: [], blocked: [], config: { ...book.config, auto: false } }
      await this.commit(next)
      const clean = this.find(device)
      check(clean && !clean.trash.length, 'STORAGE')
      await this.commit(clean, true)
    })
  }
  private kick(device: string, onConnection = false) {
    if (!this.foreground || !this.running) return
    const h = this.route(device)
    if (!h || !this.find(device)?.config.auto) return
    if (this.active.has(device)) {
      // A quick reconnect can reuse the very same route key before an old request unwinds.
      if (onConnection) this.retry.add(device)
      return
    }
    void this.sync(h, { automatic: true }).catch(() => {})
  }
  private inspect = () => {
    if (!this.foreground || !this.running || !this.value.ready) return
    const connected = new Map<string, string>()
    for (const book of this.value.shelves) {
      if (!book.config.auto) continue
      const h = this.route(book.device)
      if (h) connected.set(book.device, h.key)
    }
    const old = this.online
    this.online = connected
    for (const [device, route] of connected) if (old.get(device) !== route) this.kick(device, true)
  }
  foregrounded(active: boolean) {
    const changed = active !== this.foreground
    this.foreground = active
    if (!active) {
      this.online.clear()
      this.retry.clear()
      for (const [id, job] of this.active) if (job.automatic) this.cancel(id)
    } else if (changed) this.inspect()
  }
  async start() {
    if (this.running) return
    this.running = true
    try {
      await this.init()
    } catch {
      this.running = false
      return
    }
    if (!this.running) return
    this.disconnect = this.mobile.subscribe(this.inspect)
    this.timer = setInterval(() => {
      if (this.foreground)
        for (const shelf of this.value.shelves) {
          if (shelf.config.auto && this.now() - (shelf.last ?? 0) > 120000) this.kick(shelf.device)
        }
    }, 60000)
    this.inspect()
  }
  stop() {
    this.running = false
    this.disconnect?.()
    this.disconnect = undefined
    if (this.timer) clearInterval(this.timer)
    this.timer = undefined
    this.online.clear()
    this.retry.clear()
    for (const k of this.active.keys()) this.cancel(k)
  }
}

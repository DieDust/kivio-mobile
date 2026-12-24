import type { Host } from './types'
import { check, id, integer, object, rows, str } from './decode'
import { filePage, type Page } from '../development/diff'

export const libraryReads = [
  'mobile_catalog',
  'chat_get_conversation_window',
  'chat_get_conversation_page',
  'chat_memory_get',
  'bots_read_home_doc',
  'notes_list',
  'notes_read',
  'kb_list_libraries',
  'kb_list_documents',
  'media_station_list',
  'media_station_read',
  'mobile_library_read',
] as const
export type LibraryCommand = (typeof libraryReads)[number]
export type ReadLibrary = (command: LibraryCommand, args?: Record<string, unknown>) => Promise<unknown>
export type LibrarySession = { read: ReadLibrary; file: (args: Record<string, unknown>) => Promise<unknown> }
export type LibraryKind = 'bot' | 'memory' | 'note' | 'knowledge' | 'media' | 'source' | 'preferences' | 'file'
export const libraryKinds: LibraryKind[] = [
  'bot',
  'memory',
  'knowledge',
  'note',
  'file',
  'source',
  'media',
  'preferences',
]
export const basicKinds: LibraryKind[] = ['bot', 'memory', 'knowledge', 'note', 'file']
export type ProjectFile = { workdir: string; path: string; conversationId?: string }
export type CardMeta = {
  key: string
  kind: LibraryKind
  name: string
  group: string
  revision: string
  bytes?: number
  mime?: string
  botId?: string
  hash?: string
  project?: ProjectFile
  noteId?: string
}
export type RemoteRow = { meta: CardMeta; content: () => AsyncGenerator<string> }
export type Reading = {
  kind: LibraryKind
  issue: 'upgrade' | 'changed' | 'unavailable' | 'incomplete'
  name?: string
}
export type Listing = { entries: RemoteRow[]; issues: Reading[] }
export type Digest = (text: string) => Promise<string>
export function libraryDevice(h: Pick<Host, 'environmentId' | 'hostKeyId' | 'key'>) {
  // Direct / Link routes only share storage with matching verified key material.
  return JSON.stringify([h.environmentId, h.hostKeyId ? ['identity', h.hostKeyId] : ['route', h.key]])
}
const key = (...v: (string | number)[]) => JSON.stringify(v)
const title = (s: unknown, fallback: string) =>
  str(s)
    ?.replace(/[\u0000-\u001f\u007f\u202a-\u202e\u2066-\u2069]/g, ' ')
    .trim()
    .slice(0, 240) || fallback
const string = (value: unknown) => {
  check(typeof value === 'string')
  return value
}
const rev = (value: unknown) => {
  const s = string(value)
  check(s.length > 0 && s.length <= 256)
  return s
}
const pageNext = (value: unknown) => (value === null ? null : integer(value))
const fixed = (value: string) =>
  async function* () {
    yield value
  }
export function utf8Bytes(value: string) {
  let n = 0
  for (const char of value) {
    const c = char.codePointAt(0)!
    n += c <= 127 ? 1 : c <= 2047 ? 2 : c <= 65535 ? 3 : 4
  }
  return n
}
export function unbase64Size(raw: string) {
  check(raw.length <= 262144 && raw.length % 4 === 0 && /^[A-Za-z0-9+/]*={0,2}$/.test(raw))
  return (raw.length / 4) * 3 - (raw.endsWith('==') ? 2 : raw.endsWith('=') ? 1 : 0)
}
type Item =
  | { kind: 'document' | 'source'; kbId: string; docId: string; hash: string }
  | { kind: 'media'; id: string; index: number }
export async function* binaryPages(read: ReadLibrary, item: Item, revision: string, size: number) {
  let offset = 0
  for (;;) {
    const data = object(await read('mobile_library_read', { item, revision, offset }))
    check(data.offset === offset && data.total === size && data.revision === revision, 'STALE')
    const raw = string(data.base64)
    const bytes = unbase64Size(raw),
      next = pageNext(data.next)
    check((bytes > 0 || size === 0) && offset + bytes <= size)
    check(next === null ? offset + bytes === size : offset + bytes === next && next < size)
    yield raw
    if (next === null) return
    offset = next
  }
}
export async function* documentPages(read: ReadLibrary, item: Item) {
  let offset = 0,
    revision: string | undefined,
    total: number | undefined
  let last = { body: '', end: 0 }
  for (;;) {
    const data = object(await read('mobile_library_read', { item, offset, revision }))
    if (offset === 0) {
      revision = rev(data.revision)
      total = integer(data.total)
    }
    check(
      data.offset === offset &&
        data.revision === revision &&
        data.total === total &&
        total &&
        total <= 1_000_000,
      'STALE',
    )
    const parts = rows(data.chunks),
      next = pageNext(data.next)
    check(parts.length > 0 && parts.length <= 64 && offset + parts.length <= total)
    check(
      next === null ? offset + parts.length === total : offset + parts.length === next && next < total,
      'STALE',
    )
    let page = ''
    for (const part of parts) {
      const body = string(part.text),
        start = integer(part.start),
        end = integer(part.end)
      check(start <= end && part.index === offset && body.length <= 192 * 1024 && page.length <= 200 * 1024)
      // Desktop offsets count Unicode scalar values. Only remove an overlap when
      // the actual characters match. Repeated headings/quotes can be intentional.
      const overlap = Math.max(0, last.end - start)
      const lead = overlap > 0 && overlap <= body.length ? [...body].slice(0, overlap).join('') : ''
      const shared = !!lead && last.body.endsWith(lead)
      page += (offset > 0 && !shared && start !== last.end ? '\n\n' : '') + body.slice(shared ? lead.length : 0)
      last = { body, end }
      offset++
    }
    yield page
    if (next === null) return
  }
}
function safeProject(input: ProjectFile): ProjectFile {
  const { workdir, path, conversationId } = input
  check(
    !!workdir &&
      !!path &&
      workdir.length <= 4096 &&
      path.length <= 4096 &&
      !/^(?:[\\/]|[a-zA-Z]:)/.test(path) &&
      !path.includes('\0') &&
      !path.split(/[\\/]/).includes('..'),
  )
  return { workdir, path, ...(conversationId ? { conversationId } : {}) }
}
export const projectFileKey = ({ workdir, path }: ProjectFile) => key('file', workdir, path)
export async function projectEntry(file: LibrarySession['file'], project: ProjectFile): Promise<RemoteRow> {
  const request = safeProject(project)
  const page = async (offset: number) => filePage(await file({ ...request, offset }), true, offset)
  const first = await page(0)
  check(!first.binary, 'BINARY')
  const name = title(request.path.split(/[\\/]/).pop(), '文档')
  return {
    meta: {
      kind: 'file',
      key: projectFileKey(request),
      project: request,
      name,
      group: title(request.workdir.split(/[\\/]/).pop(), '项目文件'),
      revision: key(String(first.version), first.size),
      bytes: first.size,
    },
    async *content() {
      let current: Page = first
      for (;;) {
        check(!current.binary && current.version === first.version && current.size === first.size, 'STALE')
        yield current.text
        if (current.next === first.size) return
        current = await page(current.next)
      }
    },
  }
}

// The mobile PC session owns authentication, route generation and revocation.
// This layer can ask only for IDs the desktop has already registered.
export async function discoverLibrary(
  host: Host,
  session: LibrarySession,
  kinds: LibraryKind[],
  projects: ProjectFile[],
  digest: Digest,
  alive: () => void = () => {},
  progress?: (kind: LibraryKind) => void,
): Promise<Listing> {
  const entries: RemoteRow[] = [],
    issues: Reading[] = []
  const added = new Set<string>()
  function add(row: RemoteRow) {
    check(!added.has(row.meta.key))
    added.add(row.meta.key)
    entries.push(row)
  }
  const read: ReadLibrary = async (cmd, args) => {
    alive()
    const value = await session.read(cmd, args)
    alive()
    return value
  }
  const has = (kind: LibraryKind) => kinds.includes(kind)
  async function attempt(kind: LibraryKind, run: () => Promise<void>, name?: string) {
    alive()
    progress?.(kind)
    try {
      await run()
    } catch {
      alive()
      issues.push({ kind, issue: 'unavailable', name })
    }
  }
  async function textRow(
    kind: LibraryKind,
    rid: string,
    name: string,
    group: string,
    value: unknown,
    botId?: string,
  ) {
    const body = string(value)
    if (!body.trim() && kind === 'memory') return
    add({
      meta: {
        kind,
        key: key(kind, rid),
        name,
        group,
        botId,
        revision: await digest(JSON.stringify([name, group, body])),
        bytes: utf8Bytes(body),
      },
      content: fixed(body),
    })
  }
  if (has('memory'))
    await attempt('memory', async () => {
      const state = object(await read('chat_memory_get'))
      check(state.success === true)
      await textRow('memory', 'l1', '个人偏好', '全局记忆 · L1', object(state.l1).content)
      await textRow('memory', 'l2', '长期记忆', '全局记忆 · L2', object(state.l2).content)
    })
  for (const bot of host.bots) {
    const botId = id(bot.id),
      name = title(bot.name, 'Bot')
    if (has('bot'))
      await attempt(
        'bot',
        async () => {
          const body = object(await read('bots_read_home_doc', { botId, fileName: 'SOUL.md' }))
          await textRow('bot', botId, name, 'Bot', body.content, botId)
        },
        name,
      )
    if (has('memory'))
      await attempt(
        'memory',
        async () => {
          const body = object(await read('bots_read_home_doc', { botId, fileName: 'MEMORY.md' }))
          await textRow('memory', key('bot', botId), name + ' 的记忆', 'Bot 记忆', body.content, botId)
        },
        name,
      )
  }
  if (has('note'))
    await attempt('note', async () => {
      for (const item of rows(await read('notes_list'))) {
        const noteId = id(item.id),
          name = title(item.title, '未命名笔记'),
          group = title(item.folder, '笔记'),
          when = string(item.updatedAt)
        const revision = await digest(JSON.stringify([when, name, group, item.preview]))
        add({
          meta: { kind: 'note', key: key('note', noteId), name, group, revision, noteId },
          async *content() {
            const note = object(await read('notes_read', { id: noteId }))
            check(
              note.id === noteId &&
                note.updatedAt === when &&
                title(note.title, '未命名笔记') === name &&
                title(note.folder, '笔记') === group,
              'STALE',
            )
            yield string(note.content)
          },
        })
      }
    })

  let catalog: Record<string, unknown> = {}
  const needsFiles = has('knowledge') || has('source') || has('media')
  if (needsFiles || has('preferences')) {
    try {
      catalog = object(await read('mobile_catalog', { includePreferences: has('preferences') }))
    } catch {
      alive()
    }
  }
  const supports = Number(catalog.libraryVersion) >= 1
  if (has('preferences'))
    await attempt('preferences', async () => {
      if (supports && catalog.preferences) {
        const prefs = object(catalog.preferences)
        const appearance = { theme: title(prefs.theme, ''), color: title(prefs.color, '') }
        await textRow('preferences', 'appearance', '外观', '界面设置', JSON.stringify(appearance, null, 2))
        for (const provider of rows(prefs.providers)) {
          const name = title(provider.name, '模型供应商'),
            models = provider.models
          check(Array.isArray(models))
          await textRow(
            'preferences',
            'provider/' + id(provider.id),
            name,
            '模型配置',
            JSON.stringify(
              {
                name,
                models: models
                  .filter((x) => typeof x === 'string')
                  .map((m) => title(m, ''))
                  .filter(Boolean),
              },
              null,
              2,
            ),
          )
        }
      } else {
        const models = rows(catalog.models).map((x) => ({ id: id(x.id), provider: title(x.providerId, '') }))
        if (models.length)
          await textRow('preferences', 'catalog', '可用模型', '模型配置', JSON.stringify(models, null, 2))
        issues.push({ kind: 'preferences', issue: 'upgrade' })
      }
    })
  async function binary(meta: Omit<CardMeta, 'bytes' | 'revision'>, item: Item) {
    const info = object(await read('mobile_library_read', { item, info: true }))
    const size = integer(info.total),
      revision = rev(info.revision)
    add({
      meta: {
        ...meta,
        bytes: size,
        revision: await digest(JSON.stringify([item, revision, meta.name, meta.group])),
      },
      content: () => binaryPages(read, item, revision, size),
    })
  }
  if (needsFiles && !supports) {
    for (const kind of ['knowledge', 'source'] as const) if (has(kind)) issues.push({ kind, issue: 'upgrade' })
  } else if (needsFiles) {
    if (has('knowledge') || has('source'))
      await attempt(has('knowledge') ? 'knowledge' : 'source', async () => {
        for (const lib of rows(await read('kb_list_libraries'))) {
          const kbId = id(lib.id),
            group = title(lib.name, '知识库')
          await attempt(
            has('knowledge') ? 'knowledge' : 'source',
            async () => {
              for (const doc of rows(await read('kb_list_documents', { kbId }))) {
                const docId = id(doc.id),
                  name = title(doc.name, '文档')
                if (doc.status !== 'ready' || !doc.hash) {
                  issues.push({ kind: has('knowledge') ? 'knowledge' : 'source', issue: 'incomplete', name })
                  continue
                }
                const hash = rev(doc.hash)
                if (has('knowledge')) {
                  const item: Item = { kind: 'document', kbId, docId, hash }
                  const revision = await digest(JSON.stringify([hash, name, group, doc.chunkCount]))
                  add({
                    meta: {
                      key: key('knowledge', kbId, docId),
                      kind: 'knowledge',
                      name,
                      group,
                      revision,
                      bytes: integer(doc.sizeBytes),
                    },
                    content: () => documentPages(read, item),
                  })
                }
                if (has('source'))
                  await attempt(
                    'source',
                    () =>
                      binary(
                        { kind: 'source', key: key('source', kbId, docId), name, group, hash },
                        { kind: 'source', kbId, docId, hash },
                      ),
                    name,
                  )
              }
            },
            group,
          )
        }
      })
  }
  if (has('media'))
    await attempt('media', async () => {
      for (const job of rows(await read('media_station_list'))) {
        const jobId = id(job.id)
        for (const [index, out] of rows(job.outputs).entries()) {
          const name = title(out.name, '媒体文件')
          if (!supports) {
            // Legacy media outputs have an immutable job ID and an index. The old
            // raw endpoint is bounded by the transport (32 MiB). Never retain the
            // whole library in RAM or fetch the file while previewing changes.
            const mime = title(out.mimeType, 'application/octet-stream')
            const revision = await digest(
              JSON.stringify(['legacy', jobId, index, job.createdAt, name, mime, out.preview]),
            )
            add({
              meta: { kind: 'media', name, group: '媒体', mime, key: key('media', jobId, index), revision },
              async *content() {
                const raw = string(object(await read('media_station_read', { id: jobId, index })).__rawBase64)
                check(raw.length > 0 && raw.length % 4 === 0)
                for (let i = 0; i < raw.length; i += 262144) {
                  const part = raw.slice(i, i + 262144)
                  check(i + part.length === raw.length || !part.includes('='))
                  yield part
                }
              },
            })
            continue
          }
          await attempt(
            'media',
            () =>
              binary(
                {
                  kind: 'media',
                  name,
                  group: '媒体',
                  mime: title(out.mimeType, 'application/octet-stream'),
                  key: key('media', jobId, index),
                },
                { kind: 'media', id: jobId, index },
              ),
            name,
          )
        }
      }
    })
  if (has('file'))
    for (const item of projects)
      await attempt(
        'file',
        async () => {
          add(await projectEntry(session.file, item))
        },
        title(item.path, '文件'),
      )
  return { entries, issues }
}

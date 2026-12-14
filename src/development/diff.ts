import { check, errorCode, integer, object } from '../core/decode'
export type ChangeLine = { left?: number; right?: number; mark: '+' | '-' | ' ' | '@'; text: string }
export type PatchFile = {
  path: string
  adds: number
  deletes: number
  lines: ChangeLine[]
  binary: boolean
}
// Git's default core.quotePath encodes non-ASCII names with octal UTF-8.
function gitPath(input: string) {
  const raw = input.split('\t')[0]
  let value = raw
  if (raw.startsWith('"') && raw.endsWith('"')) {
    value = raw.slice(1, -1).replace(/(?:\\[0-7]{3})+|\\./g, (escaped) => {
      if (/^\\[0-7]/.test(escaped)) {
        const bytes = escaped.replace(
          /\\([0-7]{3})/g,
          (_, octal: string) => '%' + parseInt(octal, 8).toString(16).padStart(2, '0'),
        )
        try {
          return decodeURIComponent(bytes)
        } catch {
          return escaped
        }
      }
      return (
        ({ '\\\\': '\\', '\\"': '"', '\\t': '\t', '\\n': '\n', '\\r': '\r' } as Record<string, string>)[
          escaped
        ] ?? escaped
      )
    })
  }
  return value.replace(/^[ab]\//, '')
}
export function parsePatch(patch: string): PatchFile[] {
  const files: PatchFile[] = []
  let file: PatchFile | undefined,
    old = 0,
    current = 0,
    hunk = false
  for (const text of patch.split('\n')) {
    if (text.startsWith('diff --git ') || (!file && text.startsWith('--- '))) {
      const target = text.startsWith('--- ') ? text.slice(4) : text.replace(/^diff --git .*? (?="?b\/)/, '')
      file = { path: gitPath(target), adds: 0, deletes: 0, lines: [], binary: false }
      files.push(file)
      hunk = false
    }
    if (!file) continue
    if (!hunk && (text.startsWith('+++ ') || text.startsWith('--- ')) && text.slice(4) !== '/dev/null')
      file.path = gitPath(text.slice(4))
    if (!hunk && text.startsWith('rename to ')) file.path = text.slice(10)
    if (text.startsWith('Binary files ') || text === 'GIT binary patch') file.binary = true
    const header = /^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@/.exec(text)
    if (header) {
      old = Number(header[1])
      current = Number(header[2])
      hunk = true
      file.lines.push({ mark: '@', text })
    } else if (hunk) {
      const mark = text[0]
      if (mark !== ' ' && mark !== '+' && mark !== '-') continue
      if (mark === '+') file.adds++
      if (mark === '-') file.deletes++
      file.lines.push({
        left: mark === '+' ? undefined : old++,
        right: mark === '-' ? undefined : current++,
        mark,
        text: text.slice(1),
      })
    }
  }
  return files
}
export function contextLines(lines: ChangeLine[], source: string[], around = 8) {
  const result: ChangeLine[] = []
  let seen = 0
  for (let index = 0; index < lines.length; index++) {
    const line = lines[index]
    if (line.mark === '@') {
      const n = Number(/\+(\d+)/.exec(line.text)?.[1] || 0)
      // A zero-length new range points just before the deletion.
      const first = n + (/\+\d+,0 @@/.test(line.text) ? 1 : 0)
      result.push(line)
      for (let i = Math.max(1, first - around, seen + 1); i < first && i <= source.length; i++)
        result.push({ right: i, mark: ' ', text: source[i - 1] })
      seen = Math.max(seen, first - 1)
    } else {
      result.push(line)
      if (line.right !== undefined) seen = line.right
      if (index === lines.length - 1 || lines[index + 1].mark === '@') {
        const end = Math.min(
          source.length,
          seen + around,
          Number(/\+(\d+)/.exec(lines[index + 1]?.text || '')?.[1] ?? Infinity) - 1,
        )
        while (seen < end) result.push({ mark: ' ', text: source[seen], right: ++seen })
      }
    }
  }
  return result
}
export function previewAddress(raw: string) {
  const trimmed = raw.trim()
  const addr = /^\d{1,5}$/.test(trimmed) ? 'http://localhost:' + trimmed : trimmed
  const match = /^https?:\/\/(?:localhost|127\.0\.0\.1|\[::1\])(?::(\d{1,5}))?(?:\/[^?#\s\\]*)?$/.exec(addr)
  if (!match || (match[1] && (+match[1] > 65535 || +match[1] === 0))) throw Error('INVALID')
  return addr
}

export type Page = { text: string; binary: boolean; next: number; size: number; version: unknown }
export function filePage(raw: unknown, paged: boolean, offset = 0): Page {
  const data = object(raw)
  const size = integer(data.size)
  const binary = data.binary === true
  const next = paged ? integer(data.next) : size
  check(next <= size && (binary || typeof data.content === 'string'))
  if (paged) {
    check(typeof data.binary === 'boolean')
    check(!size || binary || (typeof data.modified === 'string' && data.modified.length), 'STALE')
    check(binary ? next === offset : next > offset || next === size, 'STALE')
  }
  return { text: binary ? '' : String(data.content), binary, next, size, version: data.modified }
}

// A replacement can shrink below our byte offset (Host rejects that seek)
// or change encoding. Never concatenate pages from different file versions.
export async function continueFile(pages: Page[], read: (offset: number) => Promise<Page>) {
  const first = pages[0]
  const last = pages.at(-1)
  check(first && last && !last.binary && last.next < first.size, 'STALE')
  let next: Page
  try {
    next = await read(last.next)
  } catch (error) {
    if (errorCode(error) !== 'REJECTED') throw error
    return [await read(0)]
  }
  if (first.size !== next.size || first.version !== next.version) return [await read(0)]
  return appendPage(pages, next)
}
export function appendPage(pages: Page[], next: Page) {
  const first = pages[0]
  const last = pages.at(-1)
  if (
    !first ||
    !last ||
    first.version == null ||
    next.version !== first.version ||
    next.size !== first.size ||
    last.binary ||
    last.next >= first.size ||
    (next.binary ? next.next !== last.next : next.next <= last.next) ||
    next.next > first.size
  )
    throw Error('STALE')
  return [...pages, next]
}
function codeFence(text: string) {
  return '`'.repeat(1 + (text.match(/`+/g) || []).reduce((longest, s) => Math.max(longest, s.length), 2))
}
export function codeSelection(lines: ChangeLine[], path: string, start: number, end: number) {
  if (start < 0 || end < start || end >= lines.length) throw Error('STALE')
  const text = lines
    .slice(start, end + 1)
    .map((x) => x.text)
    .join('\n')
  const n = lines[start].right ?? lines[start].left
  const fence = codeFence(text)
  return { text, quote: path + (n ? ':' + n : '') + '\n' + fence + '\n' + text + '\n' + fence }
}
export function canUseDock(
  panel: 'terminal' | 'preview',
  cap: Record<string, unknown>,
  stage: number,
  permitted: boolean,
) {
  return permitted && stage >= 3 && cap[panel === 'terminal' ? 'terminal' : 'projectPreview'] === true
}

export async function workspaceAccess(
  rpc: (
    host: string,
    cmd: 'dock_resolve_cwd' | 'dock_capabilities',
    args: Record<string, unknown>,
  ) => Promise<unknown>,
  host: string,
  conversationId: string,
) {
  const workdir = await rpc(host, 'dock_resolve_cwd', { conversationId })
  check(typeof workdir === 'string' && workdir)
  const cap = object(await rpc(host, 'dock_capabilities', { workdir, conversationId }))
  return { cap, workdir }
}

// Quote the original patch, never the extra lines fetched for local review.
// A hunk header and its +/- markers matter when the user asks about a deletion.
export function reviewQuote(path: string, lines: ChangeLine[], chosen: ReadonlySet<number>) {
  let selected = -1
  const patch: string[] = []
  for (const line of lines) {
    if (line.mark === '@') selected++
    if (chosen.has(selected)) patch.push(line.mark === '@' ? line.text : line.mark + line.text)
  }
  if (!patch.length || [...chosen].some((n) => !Number.isInteger(n) || n < 0 || n > selected))
    throw Error('STALE')
  const text = patch.join('\n')
  const fence = codeFence(text)
  return path + '\n' + fence + 'diff\n' + text + '\n' + fence
}

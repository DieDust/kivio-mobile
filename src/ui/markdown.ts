// A native, text-only subset. No network loads, HTML evaluation or commands.
// Offsets are UTF-16 string offsets, so an in-progress grapheme can be reparsed.
export type Block = {
  start: number
  kind: 'code' | 'text' | 'heading' | 'quote' | 'table' | 'hr'
  body: string
  language?: string
  level?: number
}

function read(source: string, offset = 0) {
  const blocks: Block[] = []
  let start = -1,
    at = offset
  let fence: { marker: string; start: number; body: number; language: string } | undefined
  function flush(end: number) {
    if (start < 0) return
    const body = source.slice(start, end).trimEnd()
    const header = body.match(/^\s{0,3}(#{1,6})\s+/)
    const table = body.includes('|') && /^[^\n]*\n\s*\|?[ \t]*:?-{3,}:?[ \t]*\|[ \t]*:?-{3,}/.test(body)
    if (header)
      blocks.push({
        start,
        kind: 'heading',
        level: header[1]!.length,
        body: body.slice(header[0].length),
      })
    else if (body.startsWith('> ')) blocks.push({ start, kind: 'quote', body: body.replace(/^> ?/gm, '') })
    else if (body) blocks.push({ start, kind: table ? 'table' : 'text', body })
    start = -1
  }
  function code(end: number) {
    if (!fence) return
    blocks.push({
      start: fence.start,
      kind: 'code',
      language: fence.language,
      body: source.slice(fence.body, end).replace(/\r?\n$/, ''),
    })
    fence = undefined
  }
  while (at < source.length) {
    const nl = source.indexOf('\n', at)
    const end = nl === -1 ? source.length : nl
    const line = source.slice(at, end)
    if (fence) {
      const closing = line.trim()
      if (closing.startsWith(fence.marker) && /^(?:\x60+|~+)$/.test(closing)) code(at)
    } else {
      const open = line.match(/^[ \t]{0,3}(\x60{3,}|~{3,})[ \t]*([\w+#.\-]{0,32})/)
      if (open) {
        flush(at)
        fence = { marker: open[1], start: at, body: end + 1, language: open[2] }
      } else if (!line.trim()) flush(at)
      else if (/^[ \t]{0,3}(?:---+|\*\*\*+|___+)[ \t]*$/.test(line)) {
        flush(at)
        blocks.push({ start: at, kind: 'hr', body: '' })
      } else if (/^[ \t]{0,3}#{1,6}[ \t]+/.test(line)) {
        flush(at)
        start = at
        flush(end)
      } else if (start < 0) start = at
    }
    at = end + 1
  }
  if (fence) code(source.length)
  else flush(source.length)
  return blocks
}

// Reparse just the unsealed tail while streaming. Any replacement or
// out-of-order update reverts to a clean parse from the canonical host text.
export function createReader() {
  let previous = ''
  let blocks: Block[] = []
  return (source: string) => {
    if (source === previous) return blocks
    const last = blocks.at(-1)
    if (last && source.startsWith(previous)) {
      blocks = blocks.slice(0, -1).concat(read(source, last.start))
    } else blocks = read(source)
    previous = source
    return blocks
  }
}

export function tableRows(body: string) {
  const rows = body.split('\n').map((line) =>
    line
      .trim()
      .replace(/^\||\|$/g, '')
      .split('|')
      .map((cell) => cell.trim()),
  )
  if (
    rows[0].length > 12 ||
    rows.length > 60 ||
    body.includes('\\|') ||
    !rows.every((row) => row.length === rows[0].length)
  )
    return
  if (!rows[1]?.every((v) => /^:?-{3,}:?$/.test(v))) return
  rows.splice(1, 1)
  return rows
}

export function webLink(span: string) {
  const match = span.match(/^\[([^\]\n]+)\]\((https:\/\/[^\s()]+)\)$/i)
  if (!match) return
  try {
    const url = new URL(match[2])
    if (url.protocol !== 'https:' || !url.hostname || url.username || url.password) return
    return { label: match[1], url: url.href }
  } catch {
    return
  }
}

export type FileLink = {
  label: string
  path: string
  displayName: string
  isDir: boolean
  line?: number
  endLine?: number
  rawTarget: string
}

function safeDecode(raw: string): string {
  try {
    return decodeURIComponent(raw)
  } catch {
    return raw
  }
}

/**
 * Parse Markdown local/host file links such as:
 * - [INDEX.md](file:///Users/me/vault/INDEX.md)
 * - [kit.tsx](file:///path/to/kit.tsx#L10-L25)
 * - [app.ts](/Users/me/proj/app.ts:42:5)
 * - [guide.md](sandbox:/path/to/guide.md)
 * - [win.ts](file:///C:/Work/win.ts)
 */
export function fileLink(span: string): FileLink | undefined {
  const match = span.match(/^\[([^\]\n]{1,240})\]\(((?:[^()\n]|\([^()\n]{1,80}\)){1,2048})\)$/)
  if (!match) return
  const rawLabel = match[1]!.trim()
  let rawTarget = match[2]!.trim()
  if (rawTarget.startsWith('<') && rawTarget.endsWith('>') && rawTarget.length > 2) {
    rawTarget = rawTarget.slice(1, -1).trim()
  }
  if (!rawLabel || !rawTarget) return
  if (/^(?:https?|mailto|tel|javascript|data):/i.test(rawTarget)) return

  let target = rawTarget
  let line: number | undefined
  let endLine: number | undefined

  const hashMatch = target.match(/#L(\d+)(?:-L?(\d+))?$/i)
  if (hashMatch) {
    line = Number(hashMatch[1])
    if (hashMatch[2]) endLine = Number(hashMatch[2])
    target = target.slice(0, hashMatch.index)
  } else {
    const colonMatch = target.match(/:(\d+)(?::\d+)?$/)
    if (colonMatch && !/^[A-Za-z]:\d+$/.test(target)) {
      line = Number(colonMatch[1])
      target = target.slice(0, colonMatch.index)
    }
  }

  let normalized: string | undefined
  if (/^file:\/\//i.test(target)) {
    const rest = target.replace(/^file:\/\/(?:localhost)?/i, '')
    normalized = safeDecode(rest)
    // Windows file:///C:/... -> C:/...
    if (/^\/[A-Za-z]:[\\/]/.test(normalized)) normalized = normalized.slice(1)
  } else if (/^sandbox:/i.test(target)) {
    normalized = safeDecode(target.replace(/^sandbox:\/{0,2}/i, '/'))
  } else if (/^\/[^\s/]/.test(target) || /^~[\\/]/.test(target) || /^[A-Za-z]:[\\/]/.test(target)) {
    normalized = safeDecode(target)
  }

  if (!normalized) return
  const isDir = /[\\/]$/.test(normalized)
  const cleanLabel = rawLabel.replace(/^\*\*|\*\*$/g, '').replace(/^`|`$/g, '').trim() || rawLabel
  const segments = normalized.replace(/[\\/]+$/, '').split(/[\\/]/).filter(Boolean)
  const baseName = segments.at(-1) || normalized
  const displayName = cleanLabel || baseName

  return {
    label: cleanLabel,
    path: normalized,
    displayName,
    isDir,
    line: Number.isFinite(line) && (line ?? 0) > 0 ? line : undefined,
    endLine: Number.isFinite(endLine) && (endLine ?? 0) > 0 ? endLine : undefined,
    rawTarget,
  }
}

export type ImageLink = {
  alt: string
  src: string
  kind: 'web' | 'data' | 'host'
  path?: string
}

export function imageLink(span: string): ImageLink | undefined {
  const match = span.match(/^!\[([^\]\n]{0,240})\]\(((?:[^()\n]|\([^()\n]{1,80}\)){1,4096})\)$/)
  if (!match) return
  const alt = match[1]!.trim()
  let rawSrc = match[2]!.trim()
  if (rawSrc.startsWith('<') && rawSrc.endsWith('>') && rawSrc.length > 2) {
    rawSrc = rawSrc.slice(1, -1).trim()
  }
  if (!rawSrc) return
  if (/^https:\/\//i.test(rawSrc)) {
    try {
      const url = new URL(rawSrc)
      if (url.protocol !== 'https:' || !url.hostname || url.username || url.password) return
      return { alt, src: url.href, kind: 'web' }
    } catch {
      return
    }
  }
  if (/^data:image\/(?:png|jpeg|jpg|webp|gif);base64,/i.test(rawSrc)) {
    return { alt, src: rawSrc, kind: 'data' }
  }
  const asFile = fileLink(`[${alt || 'image'}](${rawSrc})`)
  if (asFile && !asFile.isDir) {
    return { alt: alt || asFile.displayName, src: rawSrc, kind: 'host', path: asFile.path }
  }
  if (/^(?:\.\/)?[^\n:]+?\.(?:png|jpe?g|webp|gif)$/i.test(rawSrc) && !rawSrc.includes('..')) {
    return {
      alt: alt || rawSrc.split(/[\\/]/).pop() || 'image',
      src: rawSrc,
      kind: 'host',
      path: safeDecode(rawSrc.replace(/^\.\//, '')),
    }
  }
  return undefined
}

/** Resolve an absolute host file path relative to a workspace workdir, or undefined if outside. */
export function relativePathInRoot(filePath: string, workdir: string): string | undefined {
  const norm = (value: string) => value.replace(/\\/g, '/').replace(/\/+$/, '')
  const root = norm(workdir)
  const target = norm(filePath)
  if (!root || !target) return undefined

  const isWin = /^[A-Za-z]:\//.test(root)
  const cmpRoot = isWin ? root.toLowerCase() : root
  const cmpTarget = isWin ? target.toLowerCase() : target

  if (cmpTarget === cmpRoot) return ''
  if (!cmpTarget.startsWith(cmpRoot + '/')) return undefined

  const rel = target.slice(root.length + 1)
  if (!rel || rel.split('/').some((seg) => seg === '..' || seg === '.')) return undefined
  return rel
}

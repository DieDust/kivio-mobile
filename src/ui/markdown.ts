// A native, text-only subset. No network loads, HTML evaluation or commands.
// Offsets are UTF-16 string offsets, so an in-progress grapheme can be reparsed.
export type Block = {
  start: number
  kind: 'code' | 'text' | 'heading' | 'quote' | 'table'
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
      else if (/^[ \t]{0,3}#{1,6}[ \t]+/.test(line)) {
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

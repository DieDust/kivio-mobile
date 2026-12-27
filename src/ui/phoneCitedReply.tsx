import type { Turn } from '../../modules/kivio-agent'
import { phoneCitations, type PhoneCitation } from './phoneCitations'
import { createReader } from './markdown'

export type ReplyReferences = {
  marker: string
  byId: ReadonlyMap<number, PhoneCitation>
  original?: { a: string; b?: string }
}

// Keep the final, unfinished citation together across both native chunks and
// animation frames. Never generate a source here. Only the citation parser
// below may turn a complete link backed by this turn into a footnote.
function pendingReference(paced: string, target: string) {
  const tail = paced.slice(-410)
  const start = Math.max(tail.lastIndexOf('['), tail.lastIndexOf('<'))
  if (start < 0) return
  const offset = paced.length - tail.length + start
  if (offset && /[\\!`]/.test(paced[offset - 1])) return
  const text = target.slice(offset, offset + 411)
  if (text.startsWith('[') && /^\[\^?\d{0,3}\]?$/.test(text)) {
    // A bare array index needs no delay. A later non-link character also
    // disambiguates a literal number, even if the animation is behind.
    if (!offset || !/[\w\])]/.test(paced[offset - 1])) return offset
    return
  }
  const prefix = /^(?:\[\^?\d{1,3}\]\(|<)/.exec(text)?.[0]
  if (!prefix) return
  const end = text.indexOf(prefix === '<' ? '>' : ')', prefix.length)
  if (end >= 0 && offset + end < paced.length) return
  const url = text.slice(prefix.length, end < 0 ? undefined : end).toLowerCase()
  if ((url.startsWith('https://') || 'https://'.startsWith(url)) && !/[\s<>|"`]/.test(url)) return offset
}

// A committed answer, a rewrite or a cancelled request always wins.
export function pacedReplyText(paced: string, target: string, streaming = false) {
  if (!paced || !target.startsWith(paced)) return paced
  if (streaming) {
    const offset = pendingReference(paced, target)
    if (offset != null) return paced.slice(0, offset)
  }
  if (paced.length >= target.length) return paced
  const from = Math.max(0, paced.length - 404)
  const around = target.slice(from, paced.length + 8)
  const cursor = paced.length - from
  let start = -1
  for (const match of around.matchAll(/https:\/\//gi)) {
    if (match.index < cursor) start = match.index
  }
  if (start < 0) return paced
  if (/[\s<>)"\x60|，。、！？；：（）【】「」“”‘’]/.test(around.slice(start, cursor))) return paced
  if (/[\s<"\x60|，。、！？；：（）【】「」“”‘’]/.test(around[cursor])) return paced
  return paced.slice(0, from + start)
}

// Markdown splits paragraphs, list items and emphasis into independent strings.
// Carry only positions approved by the citation parser through that split.
// This representation is for rendering only. Copy and speech use the original.
export function citedReply(body: string, suffix: string | undefined, turn: Turn) {
  if (!turn.citations?.length && !turn.activity?.length) return
  // A bibliography at the very end may absorb adjacent blank lines.
  // Keep the boundary itself independent of whitespace and footnote markers.
  const divider = '\u2064\u2063\u2064'
  const raw = suffix ? body + '\n' + divider + '\n' + suffix : body
  const parsed = phoneCitations(raw, turn)
  if (!parsed.sources.length) return
  const byId = new Map(parsed.sources.map(source => [source.id, source] as const))
  // Always use one absent character. Growing a repeated separator can both
  // overlap an adjacent copy in the text and multiply the cost of every link.
  const marker = ['\u2063', '\u2062', '\u2061', '\u2060', '\u200b'].find(ch => !raw.includes(ch))
  if (!marker || (suffix && (body.includes(divider) || suffix.includes(divider)))) {
    return { body, suffix, references: undefined, sources: parsed.sources }
  }
  let result = ''
  let cursor = 0
  for (const { start, end, id } of parsed.positions) {
    if (start < cursor || !byId.has(id) || parsed.body.slice(start, end) !== `[${id}]`) continue
    result += parsed.body.slice(cursor, start) + marker + `[${id}]` + marker
    cursor = end
  }
  result += parsed.body.slice(cursor)
  const parts = suffix ? result.split(divider) : [result]
  if (suffix && parts.length !== 2) return
  return {
    body: suffix ? parts[0].replace(/\n$/, '') : parts[0],
    suffix: parts[1]?.replace(/^\n/, ''),
    references: { marker, byId, original: { a: body, b: suffix } },
    sources: parsed.sources,
  }
}

export function referenceText<T>(
  text: string,
  references: ReplyReferences | undefined,
  render: (source: PhoneCitation, index: number) => T,
) {
  if (!references || !text.includes(references.marker)) return text
  return text.split(references.marker).map((part, index) => {
    if (!(index % 2)) return part
    const source = references.byId.get(Number(part.slice(1, -1)))
    return source && part === `[${source.id}]` ? render(source, index) : part
  })
}

// Use superscript glyphs instead of an inline View. Native text keeps its
// baseline, selection, wrapping and font scaling, including in table cells.
export function citationDigits(id: number) {
  return String(id).replace(/[0-9]/g, digit => '⁰¹²³⁴⁵⁶⁷⁸⁹'[Number(digit)])
}

// Measurement and chart data must never contain our private rendering marker.
// A space in the data prevents two numbers separated by a citation becoming one.
export function citationCell(text: string, refs: ReplyReferences | undefined, view: 'measure' | 'data') {
  const parts = referenceText(text, refs, source => view === 'measure' ? citationDigits(source.id) : ' ')
  return typeof parts === 'string' ? parts : parts.join('').trim()
}

// Reparse the unmodified section only on Copy. This retains the precise
// Markdown labels/URLs even when several cells reuse the same number.
export function copyCitedTable(text: string, refs?: ReplyReferences, tableId?: string) {
  if (!refs || !text.includes(refs.marker)) return text
  const original = tableId?.startsWith('b') ? refs.original?.b : refs.original?.a
  if (original && tableId && /^[ab]\d+$/.test(tableId)) {
    const table = createReader()(original).filter(block => block.kind === 'table')[Number(tableId.slice(1))]
    if (table) return table.body
  }
  const parts = referenceText(text, refs, source => '[' + source.id + '](' + source.url + ')')
  return typeof parts === 'string' ? parts : parts.join('')
}

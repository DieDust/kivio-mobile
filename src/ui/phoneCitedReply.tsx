import type { Turn } from '../../modules/kivio-agent'
import { phoneCitations, type PhoneCitation } from './phoneCitations'

export type ReplyReferences = {
  marker: string
  byId: ReadonlyMap<number, PhoneCitation>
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
    references: { marker, byId },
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

// Keep local authority identifiers out of URLs. A link can only open a read-only
// directory view on the recipient's currently authorized computers.
const views = ['recent', 'projects', 'sets'] as const
export const statuses = ['all', 'unread', 'pending', 'running', 'pinned'] as const
export type WorkspaceFilter = {
  index: 0 | 1 | 2
  status: (typeof statuses)[number]
  query: string
}

const prefix = 'kiviomobile://workspace?'
const validQuery = (s: string) => s.length <= 128 && !/[\u0000-\u001f\u007f-\u009f\u2028\u2029]/.test(s)

export function workspaceUrl({ index, status, query }: WorkspaceFilter): string {
  const q = query.trim()
  if (!validQuery(q)) throw Error('INVALID')
  return prefix + 'view=' + views[index] + '&status=' + status + (q ? '&q=' + encodeURIComponent(q) : '')
}

export function parseWorkspaceUrl(url: string): WorkspaceFilter | undefined {
  if (!url.startsWith(prefix) || url.length > 1280 || /[#\s]/.test(url)) return
  const params = new Map<string, string>()
  for (const pair of url.slice(prefix.length).split('&')) {
    const parts = /^(view|status|q)=([^=]*)$/.exec(pair)
    if (!parts || params.has(parts[1])) return
    try {
      params.set(parts[1], decodeURIComponent(parts[2].replace(/\+/g, ' ')))
    } catch {
      return
    }
  }
  const index = views.findIndex((v) => v === params.get('view'))
  const status = statuses.find((s) => s === (params.get('status') ?? 'all'))
  const query = params.get('q') ?? ''
  if ((index !== 0 && index !== 1 && index !== 2) || !status || !validQuery(query)) return
  return { index, status, query: query.trim() }
}

export function folded(value: string) {
  // Some native JS runtimes omit Unicode normalization; searches still work there.
  return (value.normalize?.('NFKC') ?? value).toLowerCase()
}

export function searchTerms(value: string) {
  return [...new Set(folded(value).trim().split(/\s+/).filter(Boolean))]
}

export function matchesTerms(terms: string[], ...fields: (string | undefined)[]) {
  if (!terms.length) return true
  if (terms.length === 1) return fields.some((field) => field && folded(field).includes(terms[0]))
  const text = folded(fields.join('\n'))
  return terms.every((term) => text.includes(term))
}

// Accept common clock input on both full keyboards and numeric phone keypads.
// Do not guess a missing minute digit or silently roll an invalid time forward.
export function dailyTime(input: string) {
  const m = /^(\d{1,2})(?:\s*:\s*|\s+)?(\d{2})$/.exec(folded(input).trim())
  if (!m || +m[1] >= 24 || +m[2] >= 60) return
  return { hour: +m[1], minute: +m[2] }
}

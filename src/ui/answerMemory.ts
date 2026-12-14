import { isPlain } from '../core/journal'
import type { Answers, Host, Pending } from '../core/types'

type Scope = Pick<Host, 'key' | 'environmentId' | 'status' | 'writable' | 'pending'>
type Draft = { answers: Answers; other: Set<string> }

// A pending object belongs to a single authorization. Reusing its identifiers
// after a reconnect or removal cannot revive a previous answer. The map holds
// no requests alive, and points directly to the form's immutable state.
const drafts = new WeakMap<Pending, { scope: string; until: number; value: Draft }>()

function scope(h: Scope, p: Pending) {
  if (
    h.writable &&
    h.status === 'online' &&
    p.kind === 'input' &&
    !p.sensitivity &&
    (!p.ownerKey || h.key === p.ownerKey) &&
    h.pending.includes(p) &&
    p.questions?.length &&
    !p.questions.some((q) => q.isSecret)
  )
    return JSON.stringify([h.key, h.environmentId])
}

export function readAnswer(h: Scope, p: Pending, now = Date.now()) {
  const saved = drafts.get(p)
  if (saved && saved.until > now && scope(h, p) === saved.scope) return saved.value
}

export function keepAnswer(h: Scope, p: Pending, value?: Draft, now = Date.now()) {
  const key = scope(h, p)
  if (!key || !value || Object.values(value.answers).some((a) => a.customText && !isPlain(a.customText))) {
    drafts.delete(p)
    return
  }
  drafts.set(p, { scope: key, until: now + 10 * 60_000, value })
}

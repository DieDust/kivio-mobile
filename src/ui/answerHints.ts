import { sameApproval } from '../core/chat'
import type { Host, Pending } from '../core/types'

type Question = NonNullable<Pending['questions']>[number]

export function choiceBounds(q: Question) {
  if (!q.allowMultiple || q.valueSchema?.type !== 'array') return {}
  const count = (n: unknown) => (typeof n === 'number' && Number.isSafeInteger(n) && n >= 0 ? n : undefined)
  return { min: count(q.valueSchema.minItems), max: count(q.valueSchema.maxItems) }
}

// Re-check what was on screen before the native confirmation appeared.
// The host still validates the live request before any operation is sent.
export function currentApproval(host: Host | undefined, shown: Pending) {
  return (
    !!host &&
    host.writable &&
    host.status === 'online' &&
    (shown.kind === 'approval'
      ? !!shown.title
      : shown.kind === 'consent' && host.capabilities.conditionalChatConsent === true) &&
    (!shown.ownerKey || host.key === shown.ownerKey) &&
    host.pending.some((p) => (!p.ownerKey || p.ownerKey === host.key) && sameApproval(p, shown))
  )
}

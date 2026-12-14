import { routesOf } from '../core/devices'
import type { Agent, Host, Mobile } from '../core/types'
import { needsAuth } from './feed'

// Re-resolve a prior choice after reconnecting. An explicit provider/model
// selection must never silently turn into the first model in a new catalog.
export function conversationModel(agent?: Agent, choice?: Agent['models'][number]) {
  return choice
    ? agent?.models.find((m) => m.id === choice.id && m.providerId === choice.providerId)
    : agent?.models[0]
}

export async function moveFirstMessage(
  client: Pick<Mobile, 'snapshot' | 'draft'>,
  owner: Pick<Host, 'key' | 'environmentId'>,
  origin: string,
  target: string,
  text: string,
) {
  const current = () => {
    const host = routesOf(client.snapshot()).find((h) => h.key === owner.key && h.environmentId === owner.environmentId)
    if (!host || needsAuth(host)) throw Error('REVOKED')
    return host
  }
  const initial = current()
  const existing = initial.drafts[target]
  if (
    origin === target ||
    initial.drafts[origin] !== text ||
    (existing && existing !== text) ||
    initial.uploads[target]?.length
  )
    return false

  // The journal publishes an edit synchronously and coalesces pending saves.
  // Re-check both ends after each write before clearing or sending anything.
  await client.draft(owner.key, target, text)
  const saved = current()
  if (saved.drafts[origin] !== text || saved.drafts[target] !== text || saved.uploads[target]?.length)
    return false
  await client.draft(owner.key, origin, '')
  const ready = current()
  return ready.drafts[target] === text && !ready.uploads[target]?.length
}

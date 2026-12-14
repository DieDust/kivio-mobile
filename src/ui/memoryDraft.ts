import type { Host, Memory } from '../core/types'

export type MemoryDraft = { base: Memory; text: string }

export function keepMemoryOpen(host: Pick<Host, 'status' | 'full'>) {
  // A session clears full during transient network loss and backgrounding.
  return (
    host.status === 'offline' || host.status === 'connecting' || (host.status === 'online' && host.full)
  )
}

export function compareMemory(latest: Memory, draft?: MemoryDraft) {
  if (!draft || draft.text === latest.content) return { state: 'clean' } as const
  if (draft.base.content !== latest.content) return { state: 'conflict' } as const
  // Content is still identical to the reviewed baseline. The host checks this
  // signature atomically, including when another edit races a save.
  return { state: 'edited', write: { content: draft.text, signature: latest.signature } } as const
}

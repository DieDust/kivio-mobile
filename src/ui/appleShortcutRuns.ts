import type { ApplePrefs } from './applePreferences'
import { shortcutAvailable, shortcutList, settleShortcut, type ShortcutOffer, type ShortcutReceipt, type shortcutCallback } from './appleShortcut'

// Reserve the action durably before handing off. Repeated taps and edits cannot run it.
export function reserveShortcut(state: ApplePrefs, thread: string, scope: string, turn: number,
  offer: ShortcutOffer, token: string, now: number): ApplePrefs {
  const record = state.threads.find(a => a.id === thread)
  const entry = record?.turns.find(t => t.id === turn)
  if (!record || !entry || entry.imported || entry.attachment || entry.scope !== scope ||
    entry.reply.actions.length !== 1 || entry.reply.actions[0] !== offer ||
    entry.applied.includes(offer) || entry.shortcut?.state === 'waiting' ||
    !shortcutAvailable(offer, shortcutList(state.shortcuts), entry.question)) return state
  const receipt: ShortcutReceipt = { id: token, at: now, state: 'waiting' }
  return { ...state, threads: state.threads.map(s => s === record
    ? { ...s, turns: s.turns.map(v => v === entry ? {...v, shortcut:receipt} : v) }
    : s) }
}

export function acceptShortcut(state: ApplePrefs, callback: ReturnType<typeof shortcutCallback>, now: number): ApplePrefs {
  if (!callback) return state
  // Apply the receipt only to the original turn, even after a change of chat.
  const owners = state.threads.flatMap(s => s.turns.filter(v => v.shortcut?.id === callback.id))
  if (owners.length !== 1) return state
  const entry = owners[0]
  const updated = settleShortcut(entry.shortcut, callback, now)
  const offer = entry.reply.actions[0]
  if (!updated || updated === entry.shortcut || entry.imported || entry.reply.actions.length !== 1 ||
    offer.kind !== 'shortcut' || !shortcutAvailable(offer,shortcutList(state.shortcuts),entry.question)) return state
  const applied = updated.state === 'returned' ? [offer] : entry.applied
  return { ...state, threads: state.threads.map(s => !s.turns.includes(entry) ? s :
    { ...s, turns: s.turns.map(v => v === entry ? { ...v, applied, shortcut: updated } : v) }) }
}

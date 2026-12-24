import type { Document, PhoneView } from '../../modules/kivio-agent'

type Scope = Pick<PhoneView, 'id' | 'bot' | 'profile' | 'draftGroup'>
type Update<T> = T | ((before: T) => T)
type Draft = { scope: Scope; input: string; attachment?: Document; voiceFrom?: number }
export type PhoneDrafts = readonly Draft[]

// A replacement React root can recover text, never a submit callback, a list
// of chats to move, or a destructive confirmation. Rebuild the form against
// the live library and discard a stale rename if its target has changed.
export type LibraryTarget =
  | { kind: 'project' | 'set'; id?: string }
  | { kind: 'chat'; id: string }
export type LibraryFields = { name: string; rules: string; focus: 'name' | 'rules' }
type LibrarySource = Scope & Pick<PhoneView, 'history' | 'groups'>
function original(source: LibrarySource, target: LibraryTarget) {
  if (target.kind === 'chat') return source.history.find((t) => t.id === target.id)?.title
  if (!target.id) return ''
  const g = source.groups.find((g) => g.id === target.id && g.kind === target.kind)
  if (g) return JSON.stringify([g.name, g.instructions])
}

export function createLibraryDrafts() {
  type Record = { scope: Scope; target: LibraryTarget; baseline: string; fields: LibraryFields }
  let current: Record | undefined
  const clear = () => { current = undefined }
  return {
    clear,
    start(source: LibrarySource, target: LibraryTarget, fields: LibraryFields) {
      const { id, bot, profile, draftGroup } = source
      const baseline = original(source, target)
      if (baseline === undefined) return
      const record = { scope: { id, bot, profile, draftGroup }, target, baseline, fields }
      current = record
      return {
        update(change: Partial<LibraryFields>) {
          if (current === record) record.fields = { ...record.fields, ...change }
        },
        discard() {
          if (current === record) clear()
        },
      }
    },
    restore(source: LibrarySource, recreated: boolean) {
      if (!current || !recreated || !sameComposer(current.scope, source) ||
        current.scope.profile !== source.profile || current.scope.bot !== source.bot ||
        original(source, current.target) !== current.baseline) return
      return { target: current.target, fields: current.fields }
    },
  }
}
export type LibraryResume = ReturnType<ReturnType<typeof createLibraryDrafts>['restore']>
export type LibraryEdit = ReturnType<ReturnType<typeof createLibraryDrafts>['start']>

/** In-memory only. Keep files with their composer, never carry them to another
 * chat, bot, project or provider. No screen capture, pending action or token. */
export function sameComposer(a: Scope, b: Scope) {
  if (a.id || b.id) return a.id === b.id
  return a.draftGroup === b.draftGroup && a.bot === b.bot && a.profile === b.profile
}

export function readDraft(drafts: PhoneDrafts, scope?: Scope) {
  return scope ? drafts.find((d) => sameComposer(d.scope, scope)) : undefined
}

export function writeDraft(
  drafts: PhoneDrafts,
  { id, bot, profile, draftGroup }: Scope,
  change: { input: Update<string>; voiceFrom?: number } | { attachment: Update<Document | undefined> },
): PhoneDrafts {
  const scope = { id, bot, profile, draftGroup }
  const old = readDraft(drafts, scope)
  let input = old?.input ?? ''
  let attachment = old?.attachment
  if ('input' in change) input = typeof change.input === 'function' ? change.input(input) : change.input
  else
    attachment = typeof change.attachment === 'function' ? change.attachment(attachment) : change.attachment
  const voiceFrom = 'input' in change
    ? change.voiceFrom ?? (typeof change.input === 'function' && input === old?.input ? old.voiceFrom : undefined)
    : old?.voiceFrom
  if (old && input === old.input && attachment === old.attachment && voiceFrom === old.voiceFrom) return drafts
  const rest = old ? drafts.filter((d) => d !== old) : drafts
  if (!input && !attachment) return rest
  const next: Draft = { scope, input, attachment }
  if (voiceFrom !== undefined && Number.isInteger(voiceFrom) && voiceFrom >= 0 && voiceFrom < input.length)
    next.voiceFrom = voiceFrom
  return [next, ...rest.slice(0, 23)]
}

// A final transcript is evidence about spelling, never an approval. Store only
// its offset in the current draft. Ordinary edits drop it, including edit/undo.
export function voiceOffset(drafts: PhoneDrafts, scope: Scope, message: string) {
  const draft = readDraft(drafts, scope)
  if (!draft || draft.attachment || draft.input !== message || draft.scope.profile !== scope.profile ||
      draft.scope.bot !== scope.bot || draft.scope.draftGroup !== scope.draftGroup) return
  return draft.voiceFrom
}

export function appendTranscript(
  drafts: PhoneDrafts, scope: Scope, original: string, expected: string, spoken: string, final: boolean,
): PhoneDrafts {
  const words = spoken.trim()
  if (!words || (readDraft(drafts, scope)?.input ?? '') !== expected) return drafts
  const input = (original + ' ' + words).trim()
  if (input.length > 8000) return drafts
  return writeDraft(drafts, scope, { input, voiceFrom: final ? input.length - words.length : undefined })
}

export function pruneDrafts(
  drafts: PhoneDrafts,
  view: Pick<PhoneView, 'history' | 'groups' | 'bots' | 'profile' | 'profiles' | 'id'>,
): PhoneDrafts {
  const next = drafts.filter(({ scope }) => {
    if (scope.id) return view.id === scope.id || view.history.some((t) => t.id === scope.id)
    if (scope.bot && !Object.prototype.hasOwnProperty.call(view.bots, scope.bot)) return false
    if (scope.draftGroup && !view.groups.some((g) => g.id === scope.draftGroup)) return false
    return view.profile === scope.profile || view.profiles.some((p) => p.id === scope.profile)
  })
  return drafts.length === next.length ? drafts : next
}

// Android may briefly have two React roots during a display change. The
// replacement reads the same volatile drafts. A disappearing root cannot
// write an old snapshot back over an edit made in the replacement.
export type PhoneLanding =
  | 'chat'
  | 'computers'
  | 'connections'
  | 'bots'
  | 'tasks'
  | 'settings'
  | 'permissions'
  | 'assistantSettings'
  | 'providers'
  | 'themes'
  | 'dock'

export function createPhoneSession() {
  let drafts: PhoneDrafts = []
  const library = createLibraryDrafts()
  let landing: PhoneLanding = 'chat'
  const listeners = new Set<() => void>()
  const snapshot = () => drafts
  const update = (change: Update<PhoneDrafts>) => {
    const next = typeof change === 'function' ? change(drafts) : change
    if (next === drafts) return
    drafts = next
    listeners.forEach((listen) => listen())
  }
  const visit = (page: string) => {
    switch (page) {
      case 'chat':
      case 'bots':
      case 'tasks':
      case 'computers':
      case 'connections':
      case 'settings':
      case 'permissions':
      case 'assistantSettings':
      case 'providers':
      case 'themes':
      case 'dock':
        landing = page
        break
      default:
        // Never replay an action, editor, share, terminal or approval.
        landing = 'chat'
    }
  }
  const close = () => {
    landing = 'chat'
    library.clear()
    update([])
  }
  return {
    library,
    snapshot,
    update,
    visit,
    close,
    landing: () => landing,
    subscribe(listener: () => void) {
      listeners.add(listener)
      return () => {
        listeners.delete(listener)
      }
    },
  }
}

export const phoneSession = createPhoneSession()

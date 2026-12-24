import type { PhoneBot, BotOrigin } from '../../modules/kivio-agent'
import type { Collection, Snapshot } from './librarySync'
import { appendMemory } from './librarySync'
export type BotCatalog = Record<string, PhoneBot>
export type BotSource = {
  book: Collection
  role: Snapshot
  memory?: Snapshot
  review: boolean
  local?: PhoneBot
}
export type BotWrite = Partial<PhoneBot> & { previous?: PhoneBot }
export type ManageBot = (operation: string, input: BotWrite) => Promise<boolean>

export function linkedBot(all: BotCatalog, device: string, bot?: string) {
  return bot ? Object.values(all).find((b) => b.origin?.device === device && b.origin.bot === bot) : undefined
}
export function desktopBots(shelves: Collection[], all: BotCatalog): BotSource[] {
  return shelves.flatMap((book) => {
    const memory = new Map(
      book.records
        .filter((row) => !row.archived && row.current.kind === 'memory' && row.current.botId)
        .map((row) => [row.current.botId, row.current]),
    )
    return book.records.flatMap(({ current: role, pending, archived }) => {
      if (archived || role.kind !== 'bot' || !role.botId) return []
      return [
        {
          book,
          role,
          memory: memory.get(role.botId),
          review: !!pending,
          local: linkedBot(all, book.device, role.botId),
        },
      ]
    })
  })
}
export function needsFollow(source: BotSource) {
  return (
    !!source.local?.origin?.follow &&
    source.local.origin.version !== source.role.blob &&
    !source.review &&
    source.role.size <= 48000
  )
}
export function nameForPhone(name: string) {
  return (
    name
      .trim()
      .slice(0, 32)
      .replace(/[\uD800-\uDBFF]$/, '') || 'Bot'
  )
}
// Only the reviewed role and its display name can follow a computer.
// Credentials, tool scopes, paused state, reminders and memory remain device-local.
export function bindRole(
  device: string,
  role: Snapshot,
  text: string,
  current: PhoneBot | undefined,
  follow: boolean,
): BotWrite {
  if (role.kind !== 'bot' || !role.botId || !role.blob || text.length > 12000 || !device) throw Error('SIZE')
  if (current && (current.origin?.device !== device || current.origin.bot !== role.botId)) throw Error('STALE')
  const origin: BotOrigin = { device, bot: role.botId, version: role.blob, follow }
  return {
    id: current?.id ?? '',
    name: nameForPhone(role.name),
    role: text,
    memory: current?.memory ?? '',
    items: current?.items ?? '',
    paused: current?.paused ?? false,
    ...(current?.mascot && {mascot:current.mascot}),
    ...(current?.portrait && {portrait:current.portrait}),
    origin,
    previous: current,
  }
}
export function appendBotMemory(device: string, item: Snapshot, incoming: string, current: PhoneBot): BotWrite {
  const origin = current.origin
  if (item.kind !== 'memory' || !origin || origin.device !== device || origin.bot !== item.botId)
    throw Error('STALE')
  const memory = appendMemory(current.memory, incoming)
  if (memory.length > 12000) throw Error('SIZE')
  return { ...current, memory, previous: current }
}
export function editedBot(bot: PhoneBot, original?: PhoneBot): BotWrite {
  // A local role edit is an explicit fork. The matching desktop memory is still
  // available to append, but a future sync must never discard this role.
  const diverged = original && (bot.role !== original.role || bot.name.trim() !== original.name)
  const origin = original?.origin
  return {
    ...bot,
    previous: original,
    origin:
      origin && diverged
        ? { ...origin, follow: false, version: '' }
        : origin && { ...origin, follow: bot.origin?.follow === true },
  }
}
export function equalBot(a: PhoneBot | undefined, b: PhoneBot | undefined) {
  return (
    a === b ||
    (!!a &&
      !!b &&
      a.id === b.id &&
      a.name === b.name &&
      a.role === b.role &&
      a.memory === b.memory &&
      a.paused === b.paused &&
      a.mascot === b.mascot &&
      a.portrait === b.portrait &&
      a.items === b.items &&
      a.origin?.device === b.origin?.device &&
      a.origin?.bot === b.origin?.bot &&
      a.origin?.version === b.origin?.version &&
      a.origin?.follow === b.origin?.follow)
  )
}
export function canWriteBot(all: BotCatalog, input: BotWrite) {
  const old = input.id ? all[input.id] : undefined
  if ((input.id && !old) || (input.previous && !equalBot(input.previous, old))) return false
  if (!old && Object.keys(all).length >= 64) return false
  const link = input.origin
  if (old?.origin && !link) return false
  if (link) {
    if (!link.device || !link.bot || typeof link.version !== 'string' || typeof link.follow !== 'boolean')
      return false
    const linked = linkedBot(all, link.device, link.bot)
    if (old ? linked?.id !== old.id || !input.previous : !!linked) return false
  }
  return (
    !!input.name?.trim() &&
    input.name.trim().length <= 32 &&
    (input.role?.length ?? 0) <= 12000 &&
    (input.memory?.length ?? 0) <= 12000 &&
    (input.items?.length ?? 0) <= 2000
  )
}

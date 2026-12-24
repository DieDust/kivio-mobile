import type { Host, Pending, State } from '../core/types'
import { routesOf } from '../core/devices'
import type { Page, Target } from './flow'
import type { LaunchTarget } from './index'
import type { MobileView } from '../development/windowTerminal'
import { scopedPhoneCompose, type ComposeMemory } from './newConversation'
import { openSavedWork } from './savedWork'

// Internal taps from the Android/iOS computer list and the linked sidebar.
// Read the live routes, since the directory projection can omit draft edits.
// External links and notifications keep their own approval and deferral path.
export function resolvePhoneDestination(
  target: LaunchTarget,
  state: State,
  memory: ComposeMemory = {},
): Page | undefined {
  if ('phonePair' in target) {
    if (Object.keys(target).length !== 1) return
    if (target.phonePair === 'link') return { name: 'link', fromPhone: true }
    if (target.phonePair === true || target.phonePair === 'scan')
      return { name: 'pair', fromPhone: true, scanNow: target.phonePair === 'scan' }
    return
  }
  if ('phoneTab' in target) return { name: 'desktopTasks' }
  if (!('hostId' in target)) return
  const host = routesOf(state).find((h) => h.key === target.hostId)
  if (!host) return
  if (target.phoneSaved) return openSavedWork(host, target)
  // Keep device details reachable for a computer that needs reauthorization.
  if (Object.keys(target).length === 1) return { name: 'device', hostId: host.key }
  const page = resolveTarget(host, target)
  return page?.name === 'new' && target.phoneNew ? scopedPhoneCompose(host, memory, page) : page
}

// Keep only a validated locator in memory across folding or a font-scale
// change. A tool falls back to its conversation. Never replay its action.
export function mobileWindowPage(host: Host | undefined, page?: Page): MobileView | undefined {
  if (!host?.hostKeyId || !host.environmentId || !page || !('hostId' in page) || host.key !== page.hostId)
    return
  if (
    page.name === 'chat' &&
    ((page.phoneEnvironment && page.phoneEnvironment !== host.environmentId) ||
      (page.phonePeer && page.phonePeer !== host.hostKeyId))
  )
    return
  const base = { hostId: host.key, phoneEnvironment: host.environmentId, phonePeer: host.hostKeyId }
  const route: MobileView | undefined =
    page.name === 'chat' && !page.fromEvent && !page.interactionId && !page.notificationId
      ? { ...base, conversationId: page.conversationId }
      : page.name === 'tools'
        ? { ...base, conversationId: page.id }
        : page.name === 'new' && page.draftTicket === undefined
          ? page.projectId
            ? { ...base, phoneProjectId: page.projectId }
            : page.setId
              ? { ...base, phoneSetId: page.setId }
              : { ...base, phoneNew: true }
          : undefined
  return route && resolveTarget(host, route) ? route : undefined
}

type ConversationPage = Extract<Page, { name: 'chat' }>

/** A notification carrying an inbox id is resolved against that exact host.
 * Never trust a second conversation id, or bind a missing question to today's question. */
export function resolveTarget(host: Host, target: Target): Page | undefined {
  if (host.key !== target.hostId || ['login', 'revoked', 'approval', 'mismatch'].includes(host.status)) return
  if (target.phoneEnvironment !== undefined || target.phonePeer !== undefined) {
    if (host.status !== 'online' || host.directoryReady===false ||
      host.environmentId !== target.phoneEnvironment || host.hostKeyId !== target.phonePeer) return
    if (target.conversationId && !host.threads.some(t=>t.id===target.conversationId && !t.archived)) return
  }
  if (target.phoneDock) {
    const id = target.conversationId
    if (host.status !== 'online' || host.directoryReady === false || !id ||
      host.environmentId !== target.phoneEnvironment || host.hostKeyId !== target.phonePeer ||
      !host.threads.some(t => !t.archived && t.id === id) ||
      target.phoneDock === 'terminal' && (!host.full || !host.writable)) return
    return { name: 'tools', hostId: host.key, id, initial: target.phoneDock }
  }
  if (target.phoneNew) {
    if (host.status !== 'online' || !host.writable || host.directoryReady===false ||
      host.environmentId !== target.phoneEnvironment || host.hostKeyId !== target.phonePeer) return
    return { name:'new',hostId:host.key }
  }
  if (target.phoneBotId)
    return host.status === 'online' && host.bots.some((b) => b.id === target.phoneBotId)
      ? { name: 'bot', hostId: host.key, id: target.phoneBotId }
      : undefined
  if (target.phoneSetId)
    return !target.phoneProjectId && host.status === 'online' && host.writable && host.sets.some((s) => s.id === target.phoneSetId)
      ? { name: 'new', hostId: host.key, setId: target.phoneSetId }
      : undefined
  if (target.phoneProjectId)
    return host.status === 'online' && host.writable && host.projects.some((p) => p.id === target.phoneProjectId)
      ? { name: 'new', hostId: host.key, projectId: target.phoneProjectId }
      : undefined
  if (target.notificationId) {
    const event = host.notices.find((n) => n.id === target.notificationId)
    if (!event || host.status !== 'online' || !host.inboxReady)
      return { name: 'reminder', hostId: host.key, notificationId: target.notificationId }
    return {
      name: 'chat',
      hostId: host.key,
      notificationId: event.id,
      conversationId: event.conversationId,
      messageId: event.messageId,
      interactionId: event.interactionId,
      runId: event.runId,
      fromEvent: event.kind === 'approval' || event.kind === 'question',
    }
  }
  if (target.taskId)
    return {
      name: 'task',
      hostId: host.key,
      id: target.taskId,
      kind: target.automation ? 'automation' : 'schedule',
      runId: target.runId,
    }
  if (target.conversationId)
    return {
      ...target,
      name: 'chat',
      conversationId: target.conversationId,
      fromEvent: !!target.interactionId,
    }
  return { name: 'device', hostId: host.key }
}
export function relevantQuestions(pending: Pending[], page: ConversationPage) {
  return pending.filter(
    (p) =>
      p.conversationId === page.conversationId &&
      ((!page.fromEvent && !page.interactionId) ||
        (!!page.interactionId &&
          p.interactionId === page.interactionId &&
          (!page.runId || page.runId === p.runId))),
  )
}
/** Quoting from a directly opened terminal has no parent conversation.
 * Reuse an existing parent only when both the host and thread match. */
export function returnToDraft(previous: Page | undefined, hostId: string, conversationId: string): ConversationPage | undefined {
  if (previous?.name === 'chat' && previous.hostId === hostId && previous.conversationId === conversationId)
    return
  return { name: 'chat', hostId, conversationId }
}

export function routeAction(previous: Page | undefined, next: Page) {
  if (!previous || previous.name !== next.name) return 'push'
  if (next.name === 'chat' && previous.name === 'chat') {
    if (next.hostId !== previous.hostId || next.conversationId !== previous.conversationId) return 'push'
    return ['interactionId', 'messageId', 'runId', 'notificationId', 'fromEvent'].every(
      (k) => previous[k as keyof ConversationPage] === next[k as keyof ConversationPage],
    )
      ? 'ignore'
      : 'replace'
  }
  if (
    next.name === 'task' &&
    previous.name === 'task' &&
    next.hostId === previous.hostId &&
    next.id === previous.id &&
    next.kind === previous.kind &&
    next.runId === previous.runId
  )
    return 'ignore'
  if (
    next.name === 'reminder' &&
    previous.name === 'reminder' &&
    next.hostId === previous.hostId &&
    next.notificationId === previous.notificationId
  )
    return 'ignore'
  return JSON.stringify(previous) === JSON.stringify(next) ? 'ignore' : 'push'
}

export function canAnswer(
  question: NonNullable<Pending['questions']>[number],
  answer?: import('../core/types').Answers[string],
) {
  const schema = question.valueSchema
  const count = answer?.selectedOptionIds?.length || 0
  const custom = answer?.customText
  const text =
    custom !== undefined &&
    (question.isSecret
      ? custom.length > 0
      : schema?.type === 'string' || question.defaultValue !== undefined || !!custom.trim())
  if (!count && !text) return question.required === false || (schema?.type === 'array' && !schema.minItems)
  if (schema?.type !== 'array') return true
  return (
    !(typeof schema.minItems === 'number' && count < schema.minItems) &&
    !(typeof schema.maxItems === 'number' && count > schema.maxItems)
  )
}

// Bot items accept partial decisions and free text alongside multiple-choice
// answers. Keep this independent of the agent's separate schema-driven form.
export type Choices = Record<string, { options?: string[]; other?: string }>
export function itemAnswers(asks: import('../core/types').BotItemAsk[], answers: Choices) {
  return Object.fromEntries(
    asks.flatMap((q): [string, string | string[]][] => {
      const current = answers[q.id],
        custom = current?.other?.trim()
      const options = (current?.options || []).filter((o) => q.options.includes(o))
      if (custom) options.push(custom)
      if (!options.length) return []
      return [[q.id, q.multi && q.options.length ? [...new Set(options)] : options.at(-1)!]]
    }),
  )
}

export function layoutFor(width: number, fontScale: number, pad = false, paired = true) {
  const rail = width >= 600 ? (fontScale > 1.3 ? 96 : 78) : 0
  // Keep the rail on large displays, but leave the whole area for first-time setup.
  const available = paired ? width - rail - 420 : 0
  const sidebarMax = width >= 1180 ? (fontScale > 1.3 ? 360 : 348) : fontScale > 1.3 ? 360 : 320
  const sidebar = available >= 300 && (pad || width >= 800) ? Math.min(available, sidebarMax) : 0
  return { rail, sidebar, wide: sidebar > 0 }
}

export function showingChat(page: Page | undefined, hostId: string, conversationId?: string) {
  return (
    !!conversationId &&
    (page?.name === 'chat' || page?.name === 'tools') &&
    page.hostId === hostId &&
    (page.name === 'chat' ? page.conversationId : page.id) === conversationId
  )
}

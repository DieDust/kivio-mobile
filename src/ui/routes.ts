import type { Host, Pending } from '../core/types'
import type { Page, Target } from './flow'

type ConversationPage = Extract<Page, { name: 'chat' }>

/** A notification carrying an inbox id is resolved against that exact host.
 * Never trust a second conversation id, or bind a missing question to today's question. */
export function resolveTarget(host: Host, target: Target): Page | undefined {
  if (host.key !== target.hostId || ['login', 'revoked', 'approval', 'mismatch'].includes(host.status)) return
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
  const sidebarMax =
    width >= 1180 ? (fontScale > 1.3 ? 360 : 348) : fontScale > 1.3 ? 360 : 320
  const sidebar =
    available >= 300 && (pad || width >= 800) ? Math.min(available, sidebarMax) : 0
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

import type { Host, Message, Pending } from '../core/types'

// The timeline is inverted. The older neighbour is at index + 1.
export function messageGap(role: Message['role'], older?: Message['role']) {
  if (!older || older === role) return 8
  return role === 'user' ? 20 : 12
}

export function toolSteps(tools: NonNullable<Message['tools']>) {
  const failed = tools.filter((tool) => !!tool.error || /^(failed|error|denied)$/i.test(tool.status))
  // A failed step stays visible even at the end of a long run. Do not infer
  // purpose or success from arguments, output, or the surrounding answer.
  const visible = failed.length ? failed : tools
  const names = visible.slice(0, 2).map(({ name }) => {
    const chars = Array.from(name.replace(/\s+/g, ' ').trim())
    return chars.length > 28 ? chars.slice(0, 27).join('') + '…' : chars.join('')
  })
  return { names, failures: failed.length, more: visible.length > names.length }
}

export function toolLabel(
  count: number,
  steps: ReturnType<typeof toolSteps>,
  t: (zh: string, en: string) => string,
) {
  const names = steps.names.map((name) => (name === 'ask_user' ? t('询问用户', 'Ask user') : name))
  return [
    count > 1 && t(count + ' 个工具步骤', count + ' tool steps'),
    count > 1 && steps.failures && t(steps.failures + ' 个失败', steps.failures + ' failed'),
    names.join(t('、', ', ')) + (steps.more ? '…' : ''),
    count === 1 && steps.failures && t('失败', 'Failed'),
  ]
    .filter(Boolean)
    .join(' · ')
}

export function requestKey(h: Pick<Host, 'key' | 'environmentId'>, p: Pending) {
  return JSON.stringify([h.key, h.environmentId, p.conversationId, p.runId, p.interactionId, p.kind])
}

export function formKey(key: string, p: Pending) {
  // Retain a folded form across host refreshes, never across changed prompts.
  return JSON.stringify([
    key,
    p.questions?.map((q) => [
      q.id,
      q.prompt,
      q.isSecret,
      q.required,
      q.allowCustom,
      q.allowMultiple,
      q.valueSchema,
      q.options.map((o) => [o.id, o.label, o.description]),
    ]),
  ])
}

export function requestSelection(keys: string[], active?: string, folded?: string) {
  const expanded = !!active && keys.includes(active)
  const selected = expanded ? active : folded && keys.includes(folded) ? folded : keys[0]
  const index = selected ? keys.indexOf(selected) : -1
  const next = keys.length > 1 ? keys[(index + 1) % keys.length] : undefined
  return { expanded, selected, next }
}

// Keep history above an ordinary request. On a short or keyboard-sized pane
// make room for a field, the collapse control and a fixed row of actions.
export function requestHeight(viewport: number, fontScale: number, keyboard: boolean, touch: number) {
  const space = Math.max(0, viewport - 12)
  if (keyboard) return space
  // Header, three choices, submit, two prompt lines and the gaps between them.
  const shortForm = 5 * touch + 2 * 24 * fontScale + 32
  return Math.min(space, Math.max(shortForm, Math.floor((space * 2) / 3)))
}

export function revealField(
  offset: number,
  top: number,
  height: number,
  fieldTop: number,
  fieldHeight: number,
) {
  if (height <= 0 || fieldHeight <= 0) return offset
  const inset = Math.min(6, Math.max(0, (height - fieldHeight) / 2))
  const bottom = top + height - inset
  const delta = fieldTop < top + inset ? fieldTop - top - inset : Math.max(0, fieldTop + fieldHeight - bottom)
  return Math.max(0, offset + delta)
}

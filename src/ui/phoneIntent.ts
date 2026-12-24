import type { Translate } from './kit'

export const approvalLabels = (t: Translate) => ({
  always: t('每次确认', 'Always ask'),
  sensitive: t('敏感操作确认', 'Confirm sensitive actions'),
  full: t('完全访问', 'Full access'),
})

export function requiresReview(level: string, remote: boolean, hasDocument: boolean) {
  return level === 'always' || (remote && hasDocument)
}

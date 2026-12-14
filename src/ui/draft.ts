import { routesOf } from '../core/devices'
import { useCallback, useSyncExternalStore } from 'react'
import { mobile, type Host } from '../core'
import { useKit } from './kit'

export function draftText(host: Host, id: string) {
  return (
    routesOf(mobile.snapshot()).find((h) => h.key === host.key && h.environmentId === host.environmentId)
      ?.drafts[id] || ''
  )
}

// The journal exposes its optimistic value synchronously and orders every write.
// Binding the field to that value also protects a change of recipient mid-edit.
export function useDraft(host: Host, id: string) {
  const { notice, t } = useKit()
  const text = useSyncExternalStore(mobile.subscribe, () => draftText(host, id))
  const edit = useCallback(
    (value: string) =>
      mobile.draft(host.key, id, value).catch(() => {
        const current = routesOf(mobile.snapshot()).find((h) => h.key === host.key)
        if (current && (current.drafts[id] || '') === value)
          notice(t('未能保存草稿，请不要关闭此页面。', 'Draft not saved. Keep this page open.'))
      }),
    [host.key, id, notice, t],
  )
  return { text, edit }
}

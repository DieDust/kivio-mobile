import { routesOf } from '../core/devices'
import { useCallback, useEffect, useLayoutEffect, useRef, useState, useSyncExternalStore } from 'react'
import { mobile, type Host } from '../core'
import { useKit } from './kit'

function draftTextByScope(hostKey: string, environmentId: string, id: string) {
  return (
    routesOf(mobile.snapshot()).find((h) => h.key === hostKey && h.environmentId === environmentId)
      ?.drafts[id] || ''
  )
}

export function draftText(host: Host, id: string) {
  return draftTextByScope(host.key, host.environmentId, id)
}

type DraftLoader = {
  replace: (next: string, focus?: boolean) => void
  canFill?: () => boolean
  appendQuote: (passage: string) => void
  flush?: () => Promise<string>
}

const activeDraftLoaders = new Map<string, DraftLoader>()

export function composerScopeKey(hostKey: string, environmentId: string, conversationId: string) {
  return `${hostKey}\u0000${environmentId}\u0000${conversationId}`
}

export function registerDraftLoader(scope: string, loader: DraftLoader) {
  activeDraftLoaders.set(scope, loader)
  return () => {
    if (activeDraftLoaders.get(scope) === loader) activeDraftLoaders.delete(scope)
  }
}

export async function flushLiveDraft(host: Host, conversationId: string): Promise<void> {
  const scope = composerScopeKey(host.key, host.environmentId, conversationId)
  const loader = activeDraftLoaders.get(scope)
  if (loader?.flush) {
    await loader.flush().catch(() => {})
  }
}

export function replaceLiveDraft(
  host: Host,
  conversationId: string,
  next: string,
  focus = true,
) {
  const scope = composerScopeKey(host.key, host.environmentId, conversationId)
  const loader = activeDraftLoaders.get(scope)
  if (loader) {
    loader.replace(next, focus)
    return
  }
  void mobile.draft(host.key, conversationId, next).catch(() => {})
}

// A suggestion is optional. Never fall back to a stored draft if the live
// editor disappeared or the IME has a pending edit inside the debounce window.
export function fillLiveStarter(host: Host, id: string, value: string) {
  const loader = activeDraftLoaders.get(composerScopeKey(host.key, host.environmentId, id))
  if (loader?.canFill?.()) loader.replace(value, true)
}

export function quoteIntoLiveDraft(host: Host, conversationId: string, passage: string) {
  const clean = passage.trim()
  if (!clean) return
  const scope = composerScopeKey(host.key, host.environmentId, conversationId)
  const loader = activeDraftLoaders.get(scope)
  if (loader) {
    loader.appendQuote(clean)
    return
  }
  const block = clean
    .split(/\r?\n/)
    .map((line) => `> ${line}`)
    .join('\n')
  const current = draftText(host, conversationId)
  const next = current.trim() ? `${current.replace(/\s+$/, '')}\n\n${block}\n\n` : `${block}\n\n`
  void mobile.draft(host.key, conversationId, next).catch(() => {})
}

const DRAFT_PERSIST_DEBOUNCE_MS = 160

// Local synchronous buffer keeps TextInput and CJK/Pinyin IME composition decoupled
// from global store broadcasts and disk writes during 25fps streaming updates, while
// guaranteeing durable flush on pause, blur, recipient switch, unmount, and send.
export function useDraft(host: Host, id: string) {
  const { notice, t } = useKit()
  const hostKey = host.key
  const environmentId = host.environmentId
  const hostKeyId = host.hostKeyId
  const hostStatus = host.status
  const getExternalDraft = useCallback(
    () => draftTextByScope(hostKey, environmentId, id),
    [hostKey, environmentId, id],
  )
  const externalText = useSyncExternalStore(mobile.subscribe, getExternalDraft)
  const scope = composerScopeKey(hostKey, environmentId, id)

  const [text, setText] = useState(() => externalText)
  const latestRef = useRef(text)
  const dirtyRef = useRef(false)
  const scopeStateRef = useRef({ scope, hostKey, environmentId, hostKeyId, hostStatus, id })
  const timerRef = useRef<ReturnType<typeof setTimeout> | null>(null)
  const writeChainRef = useRef<Promise<void>>(Promise.resolve())

  const persistNow = useCallback(
    (targetKey: string, targetId: string, value: string) => {
      const job = writeChainRef.current
        .catch(() => {})
        .then(() => mobile.draft(targetKey, targetId, value))
        .then(() => {
          if (
            scopeStateRef.current.hostKey === targetKey &&
            scopeStateRef.current.id === targetId &&
            latestRef.current === value
          ) {
            dirtyRef.current = false
          }
        })
        .catch(() => {
          const current = routesOf(mobile.snapshot()).find((h) => h.key === targetKey)
          if (current && (current.drafts[targetId] || '') !== value && latestRef.current === value) {
            notice(t('未能保存草稿，请不要关闭此页面。', 'Draft not saved. Keep this page open.'))
          }
        })
      writeChainRef.current = job
      return job
    },
    [notice, t],
  )

  // Flush prior recipient immediately if host/conversation changes mid-edit.
  if (scopeStateRef.current.scope !== scope) {
    const prev = scopeStateRef.current
    if (timerRef.current) {
      clearTimeout(timerRef.current)
      timerRef.current = null
    }
    if (dirtyRef.current) {
      void persistNow(prev.hostKey, prev.id, latestRef.current)
    }
    const isSameDeviceFailover =
      prev.id === id &&
      prev.environmentId === environmentId &&
      Boolean(prev.hostKeyId) &&
      prev.hostKeyId === hostKeyId &&
      prev.hostStatus !== 'mismatch' &&
      hostStatus !== 'mismatch'
    const carryText = isSameDeviceFailover && latestRef.current && !externalText ? latestRef.current : externalText
    scopeStateRef.current = { scope, hostKey, environmentId, hostKeyId, hostStatus, id }
    dirtyRef.current = false
    latestRef.current = carryText
    if (text !== carryText) setText(carryText)
    if (carryText && carryText !== externalText) {
      void persistNow(hostKey, id, carryText)
    }
  } else if (
    scopeStateRef.current.hostKeyId !== hostKeyId ||
    scopeStateRef.current.hostStatus !== hostStatus
  ) {
    scopeStateRef.current = { scope, hostKey, environmentId, hostKeyId, hostStatus, id }
  }

  // Adopt authoritative external draft updates (send cleared draft, cancelled delivery
  // restored text, or initial journal load) whenever the user isn't mid-keystroke.
  useLayoutEffect(() => {
    if (!dirtyRef.current && externalText !== latestRef.current) {
      latestRef.current = externalText
      setText(externalText)
    }
  }, [externalText])

  // Flush any pending keystrokes on unmount so navigating back never drops characters.
  useEffect(() => {
    return () => {
      if (timerRef.current) {
        clearTimeout(timerRef.current)
        timerRef.current = null
      }
      if (dirtyRef.current) {
        const cur = scopeStateRef.current
        void mobile.draft(cur.hostKey, cur.id, latestRef.current).catch(() => {})
        dirtyRef.current = false
      }
    }
  }, [])

  const edit = useCallback(
    (value: string, immediate = false) => {
      latestRef.current = value
      dirtyRef.current = true
      setText(value)
      if (timerRef.current) {
        clearTimeout(timerRef.current)
        timerRef.current = null
      }
      const { hostKey, id: targetId } = scopeStateRef.current
      if (immediate || value === '') {
        return persistNow(hostKey, targetId, value)
      }
      timerRef.current = setTimeout(() => {
        timerRef.current = null
        void persistNow(hostKey, targetId, latestRef.current)
      }, DRAFT_PERSIST_DEBOUNCE_MS)
      return Promise.resolve()
    },
    [persistNow],
  )

  const flush = useCallback(
    async (override?: string) => {
      if (timerRef.current) {
        clearTimeout(timerRef.current)
        timerRef.current = null
      }
      const next = override !== undefined ? override : latestRef.current
      if (override !== undefined && next !== latestRef.current) {
        latestRef.current = next
        setText(next)
      }
      const { hostKey: targetKey, environmentId: targetEnvId, id: targetId } = scopeStateRef.current
      if (dirtyRef.current || override !== undefined || draftTextByScope(targetKey, targetEnvId, targetId) !== next) {
        dirtyRef.current = false
        await persistNow(targetKey, targetId, next)
      } else {
        await writeChainRef.current.catch(() => {})
      }
      return next
    },
    [persistNow],
  )

  const canFill = useCallback(() => {
    const current = scopeStateRef.current
    return current.scope === scope && current.hostKeyId === hostKeyId && current.hostStatus === 'online' &&
      !latestRef.current && !getExternalDraft()
  }, [scope, hostKeyId, getExternalDraft])
  return { text, edit, flush, canFill }
}

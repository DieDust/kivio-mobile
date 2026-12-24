import { createContext, useCallback, useContext, useEffect, useRef, useState, type ReactNode } from 'react'
import { mobile } from '../core'
import { connectionResult, newConnection, type PairTarget } from './connectionState'
import { useDirectory } from './flow'
import { useKit } from './kit'

const Refresh = createContext<(paired?: PairTarget, resetIgnored?: boolean) => Promise<void>>(() =>
  mobile.refresh(),
)
const Searching = createContext(false)
export const useConnectionRefresh = () => useContext(Refresh)
export const useDiscovering = () => useContext(Searching)

export function FirstConnectionProvider({ children }: { children: ReactNode }) {
  const { notice, t, feedback } = useKit()
  const state = useDirectory()
  const generation = useRef(0)
  const [searching, search] = useState(false)
  const [attempt, track] = useState<ReturnType<typeof newConnection>>()
  const refresh = useCallback(async (paired?: PairTarget, resetIgnored?: boolean) => {
    const before = mobile.snapshot()
    const request = ++generation.current
    track(undefined)
    search(true)
    try {
      // A LAN pairing has already succeeded locally. A slow or offline Link
      // account must not hold the scanner open or make a spent code look invalid.
      await mobile.refresh(paired ? 'local' : resetIgnored ? { resetIgnored: true } : undefined)
      if (request === generation.current) track(newConnection(before, mobile.snapshot(), paired))
    } finally {
      if (request === generation.current) search(false)
    }
  }, [])
  useEffect(() => {
    if (!attempt) return
    const result = connectionResult(attempt, state)
    if (result?.connected === null) return
    track(undefined)
    if (!result) return
    const host = (state.routes ?? state.hosts).find((h) => h.key === result.connected.key)
    if (!host) return
    feedback('confirm')
    notice(
      t('已连接到', 'Connected to') +
        ' ' +
        host.label +
        (host.writable ? '' : t(' · 仅可查看', ' · Read only')),
    )
  }, [attempt, state, notice, t, feedback])
  return (
    <Refresh.Provider value={refresh}>
      <Searching.Provider value={searching}>{children}</Searching.Provider>
    </Refresh.Provider>
  )
}

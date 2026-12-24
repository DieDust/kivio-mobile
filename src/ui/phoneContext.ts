import { createContext, useContext } from 'react'

import type { PhonePage } from './phoneSelection'
export const PhoneContext = createContext<((text?: string, target?: PhonePage) => void) | null>(null)
// The standalone iOS Home tab lives underneath the remote detail screen.
export const LocalTabs = createContext<{current: ((target:PhonePage) => void) | null} | null>(null)
export const usePhoneSwitch = () => useContext(PhoneContext)

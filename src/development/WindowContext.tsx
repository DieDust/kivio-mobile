import { createContext } from 'react'
import { terminalWindows } from './windowTerminal'

export const openWindow = terminalWindows()
export const WindowContext = createContext(openWindow())

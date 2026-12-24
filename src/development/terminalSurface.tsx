import React, { forwardRef, useImperativeHandle, useRef } from 'react'
import type { NativeSyntheticEvent, ViewProps } from 'react-native'
import { requireNativeViewManager } from 'expo-modules-core'
import { phone } from '../../modules/kivio-agent'

export type TerminalEvent = {
  ready?: boolean
  failed?: boolean
  tail?: boolean
  cursor?: number
  rows?: number
  cols?: number
  epoch?: number
  zoom?: number
  fromFont?: number
  input?: string
  copy?: string
  screen?: boolean
  paste?: boolean
  review?: string
}
export type TerminalProps = {
  gridFont: number
  guardWrapped: boolean
  onError(): void
  onReload(): void
  onEvent(event: TerminalEvent): void
}
type Command = 'reset' | 'latest' | 'copy' | 'screen' | 'paste'
export type TerminalHandle = {
  arm(epoch: number): void
  output(base64: string, reset: boolean, cursor: number): void
  command(name: Command, value?: string, ticket?: number): void
}
type NativeHandle = {
  arm(epoch: number): Promise<void>
  output(base64: string, reset: boolean, cursor: number): Promise<void>
  command(name: Command, value: string, ticket: number): Promise<void>
}
type NativeProps = ViewProps &
  React.RefAttributes<NativeHandle> & {
    gridFont: number
    guardWrapped: boolean
    onTerminal: (event: NativeSyntheticEvent<TerminalEvent>) => void
  }

// Android Local always uses the native renderer. Never switch to a browser
// or resend a command if the renderer fails. Other builds have no Rust grid.
const Grid = phone ? requireNativeViewManager<NativeProps>('KivioAgent', 'ComputerTerminal') : null
const NativeTerminal = forwardRef<TerminalHandle, TerminalProps>(function NativeTerminal(
  { gridFont, guardWrapped, onError, onEvent },
  ref,
) {
  const grid = useRef<NativeHandle>(null)
  useImperativeHandle(ref, () => {
    function send(op: (instance: NativeHandle) => Promise<void>) {
      const target = grid.current
      if (!target) return
      const fail = () => {
        if (grid.current === target) onError()
      }
      try {
        void op(target).catch(fail)
      } catch {
        fail()
      }
    }
    return {
      arm: (epoch) => send((view) => view.arm(epoch)),
      command: (name, value = '', ticket = 0) => send((view) => view.command(name, value, ticket)),
      output: (data, reset, cursor) => send((view) => view.output(data, reset, cursor)),
    }
  }, [onError])
  if (!Grid) return null
  return (
    <Grid
      ref={grid}
      style={{ flex: 1, backgroundColor: '#151618' }}
      gridFont={gridFont}
      guardWrapped={guardWrapped}
      onTerminal={(e) => onEvent(e.nativeEvent)}
    />
  )
})

export const TerminalSurface: typeof NativeTerminal = Grid
  ? NativeTerminal
  : require('./terminalCompat').TerminalCompat

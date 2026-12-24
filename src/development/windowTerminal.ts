export type TerminalTarget = {
  phoneDock: 'terminal'
  hostId: string
  phoneEnvironment: string
  phonePeer: string
  conversationId: string
}

// Only a reference to the visible chat survives a window recreation.
// No editor content, authorization, live tool, or terminal state is stored here.
export type MobileView = {
  hostId: string
  phoneEnvironment: string
  phonePeer: string
} & ({ conversationId: string } | { phoneProjectId: string } | { phoneSetId: string } | { phoneNew: true })

type View = { target: TerminalTarget; workdir: string; sessionId: string; font: number }

// SingleTask on Android. Never persist command input, output, a session handle,
// or the workspace. A process restart deliberately loses the entire handoff.
export function terminalWindows() {
  let active: { id: string; desktop: boolean; view?: View; mobile?: MobileView } | undefined
  return (id?: string) => {
    const recreated = !!id && active?.id === id
    let pending = recreated ? active?.view : undefined
    // During a quick open/close a second recreation can arrive before the
    // first one finished checking the workspace. Relay the unconsumed handle.
    const desktop = recreated && !!active?.desktop
    const mobile = desktop ? active?.mobile : undefined
    const frame = id ? { id, desktop, view: pending, mobile } : undefined
    let mounted = false
    return {
      recreated,
      initial: pending?.target,
      desktop,
      mobile,
      observePage(page?: MobileView) {
        if (frame) frame.mobile = page
      },
      workspace(onDesktop: boolean) {
        if (!frame) return
        frame.desktop = onDesktop
        if (!onDesktop) {
          frame.view = undefined
          frame.mobile = undefined
          pending = undefined
        }
      },
      attach() {
        active = frame
        mounted = true
        return () => {
          mounted = false
          // Children detach after their parent. Keep the handoff through this
          // teardown only, never after a normal Back action or a tab change.
          setTimeout(() => {
            if (!mounted && active === frame) active = undefined
          }, 5000)
        }
      },
      restoring: () => !!pending,
      cancel() {
        if (frame && frame.view === pending) frame.view = undefined
        pending = undefined
      },
      prior(target: TerminalTarget | undefined, workdir: string) {
        const last = pending?.target
        if (
          !target ||
          !last ||
          pending?.workdir !== workdir ||
          !workdir ||
          !target.phonePeer ||
          last.hostId !== target.hostId ||
          last.phoneEnvironment !== target.phoneEnvironment ||
          last.phonePeer !== target.phonePeer ||
          last.conversationId !== target.conversationId
        )
          return
        return pending
      },
      display(view: View) {
        pending = undefined
        if (!frame) return
        frame.view = view.sessionId && view.target.phonePeer ? view : undefined
        return () => {
          if (mounted && frame.view === view) frame.view = undefined
        }
      },
    }
  }
}

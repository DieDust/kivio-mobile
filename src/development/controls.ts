export type Control = { data: string } | { cols: number; rows: number }

// A live input buffer belongs to exactly one foreground terminal session.
// Coalesce bursts while RPC is in flight, preserving resize and key order.
// Once detached, an in-flight write may finish but nothing else can be sent.
export function liveControls(
  write: (action: Control) => Promise<unknown>,
  fail: () => void,
  uncertain?: () => void,
) {
  const queue: Control[] = []
  let sending = false,
    keyInFlight = false,
    closed = false
  const stop = () => {
    if (closed) return
    closed = true
    const unconfirmed = keyInFlight || queue.some((event) => 'data' in event)
    queue.length = 0
    if (unconfirmed) uncertain?.()
  }
  const reject = () => {
    if (closed) return
    stop()
    fail()
  }
  async function drain() {
    sending = true
    try {
      while (!closed && queue.length) {
        const action = queue.shift()!
        keyInFlight = 'data' in action
        await write(action)
        keyInFlight = false
      }
    } catch {
      reject()
    } finally {
      sending = false
    }
  }
  return {
    stop,
    add(action: Control) {
      if (closed) return
      const previous = queue.at(-1)
      if (previous && 'cols' in previous && 'cols' in action) queue[queue.length - 1] = action
      else if (
        previous &&
        'data' in previous &&
        'data' in action &&
        previous.data.length + action.data.length <= 1024
      )
        queue[queue.length - 1] = { data: previous.data + action.data }
      else if (queue.length >= 64) return reject()
      else queue.push(action)
      if (!sending) void drain()
    },
  }
}

export type Modifier = 'off' | 'once' | 'locked'
export type Modifiers = { ctrl: Modifier; alt: Modifier }
export const noModifiers: Modifiers = { ctrl: 'off', alt: 'off' }

export function modify(state: Modifiers, name: keyof Modifiers, hold = false): Modifiers {
  return { ...state, [name]: hold ? 'locked' : state[name] === 'off' ? 'once' : 'off' }
}

/** Soft modifiers apply to the next single key, never a paste or an IME composition. */
export function terminalKey(data: string, state: Modifiers) {
  const ctrl = state.ctrl !== 'off',
    alt = state.alt !== 'off'
  const rest: Modifiers = {
    ctrl: state.ctrl === 'once' ? 'off' : state.ctrl,
    alt: state.alt === 'once' ? 'off' : state.alt,
  }
  if (!ctrl && !alt) return { data, state }
  const arrow = /^\x1b\[([ABCDFH])$/.exec(data)
  if (arrow) return { data: '\x1b[1;' + (1 + (ctrl ? 4 : 0) + (alt ? 2 : 0)) + arrow[1], state: rest }
  if (data.length !== 1 || !/[ -~]/.test(data)) return { data, state: rest }
  if (ctrl) {
    if (/^[a-zA-Z@\[\\\]\^_]$/.test(data)) data = String.fromCharCode(data.toUpperCase().charCodeAt(0) & 31)
    else if (data === ' ') data = '\x00'
    else if (data === '?') data = '\x7f'
  }
  return { data: alt ? '\x1b' + data : data, state: rest }
}

export function terminalPaste(value: string) {
  // Include Unicode separators and control characters, not just a trailing newline.
  if (!value) return { kind: 'empty' as const }
  if (value.length > 16384 || /[\u0000-\u0008\u000b\u000c\u000e-\u001f\u007f-\u009f]/.test(value))
    return { kind: 'blocked' as const }
  const text = value.replace(/\r\n?|\u2028|\u2029/g, '\n')
  if (text.includes('\n') || text.includes('\t') || text.length > 512) {
    return {
      kind: 'review' as const,
      text,
      lines: text.split('\n').length,
      withoutReturn: text.replace(/\n+$/, ''),
    }
  }
  return { kind: 'single' as const, text }
}

/** A line-mode shell prints LF. Preserve ANSI PTY output and split CRLF at read boundaries. */
export function lineModeOutput(chunk: string, lastWasCR = false) {
  return chunk.replace(/\n/g, (lf, i) => ((i === 0 ? lastWasCR : chunk[i - 1] === '\r') ? lf : '\r\n'))
}

/** Idle terminals progressively back off. A new keystroke or output resets immediately. */
export function terminalPoll(empty: number) {
  if (empty <= 1) return 95
  if (empty <= 5) return 175
  if (empty <= 12) return 360
  return 800
}

/** A read offset belongs to one PTY process. Never carry it over to a replacement
 * or reconstruct an input queue from a terminal screen. */
export function terminalAttachment(previous: string, cursor: number, receipt: unknown) {
  const session = (receipt as { sessionId?: unknown } | null)?.sessionId
  if (typeof session !== 'string' || !session.trim() || session.length > 1024) throw Error('INVALID_SESSION')
  const same = session === previous
  return { session, cursor: same ? cursor : 0, same, replaced: !!previous && !same }
}

/** Only compact the toolbars when an IME actually overlaps the page.
 * Reserve enough height for several lines of terminal output at large type.
 * The terminal and its input stay mounted during every size transition. */
export function terminalLayout(space: number | undefined, fontScale = 1) {
  const extra = Math.min(64, Math.max(0, fontScale - 1) * 96)
  return {
    focus: space != null && space < 328 + extra,
    hideTools: space != null && space < 223 + extra,
    sideKeys: space != null && space < 136 + extra,
  }
}

/** Apply accessible text sizing to both glyphs and the corresponding PTY cells. */
export function terminalFont(base: number, scale: number) {
  const ratio = Number.isFinite(scale) && scale > 0 ? scale : 1
  return Math.min(24, Math.max(10, Math.round(base * ratio)))
}

/** A pinch reports physical grid size, while settings store a base font.
 * Keep the nearest accessible size and ignore stale samples after a rotation. */
export function terminalZoom(base: number, scale: number, from: number | undefined, to: number) {
  if (from !== terminalFont(base, scale) || !Number.isInteger(to) || to < 10 || to > 24) return base
  const ratio = Number.isFinite(scale) && scale > 0 ? scale : 1
  const next = Math.max(10, Math.min(24, Math.round(to / ratio)))
  return terminalFont(next, scale) === from ? base : next
}

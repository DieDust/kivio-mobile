import assert from 'node:assert/strict'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'
import { html } from '../generated/terminal.json'

// Exercise the webview code shipped to devices. The real emulator path is also
// tested with a Windows PTY, where a second resize can move the input cursor.
function terminalView() {
  const state = { normal: true, wrapped: true, rightEdge: '', width: 1, next: { cols: 110, rows: 8 } }
  let afterOutput = () => {}
  const sent: string[] = []
  class Terminal {
    cols = 52
    rows = 30
    buffer = {
      active: {
        get type() {
          return state.normal ? 'normal' : 'alternate'
        },
        baseY: 50,
        cursorY: 5,
        getLine: (row: number) => ({
          isWrapped: row === 55 && state.wrapped,
          getCell: (col: number) =>
            row === 54 && col === this.cols - 1
              ? {
                  getChars: () => state.rightEdge,
                  getWidth: () => state.width,
                }
              : undefined,
        }),
      },
    }
    resize(cols: number, rows: number) {
      this.cols = cols
      this.rows = rows
    }
    loadAddon() {}
    open() {}
    onData() {}
    onResize() {}
    onScroll() {}
    onSelectionChange() {}
    scrollToBottom() {}
    write(_data: Uint8Array, done: () => void) {
      done()
    }
  }
  const window = {
    guardWrapped: true,
    terminal: undefined as unknown as Terminal,
    ReactNativeWebView: { postMessage: (message: string) => sent.push(message) },
    onresize: () => {},
    output: (_value: string, _reset: boolean, _cursor: number) => {},
  }
  const script = html.slice(html.lastIndexOf('<script>') + 8, html.lastIndexOf('</script>'))
  runInNewContext(script, {
    Terminal,
    window,
    innerWidth: 860,
    innerHeight: 144,
    atob,
    FitAddon: {
      FitAddon: class {
        proposeDimensions() {
          return state.next
        }
        fit() {
          window.terminal.resize(state.next.cols, state.next.rows)
        }
      },
    },
    document: { getElementById: () => ({ addEventListener() {} }) },
    requestAnimationFrame: (fn: () => void) => {
      fn()
      return 1
    },
    cancelAnimationFrame() {},
    setTimeout: (fn: () => void) => {
      afterOutput = fn
      return 1
    },
    clearTimeout() {},
  })
  window.terminal.resize(52, 30)
  return { state, window, flush: () => afterOutput(), sent }
}

test('rotating a wrapped Windows input changes rows first, then widens only at a stable cursor', () => {
  const { window, state, flush, sent } = terminalView()
  const terminal = window.terminal
  window.onresize()
  assert.equal(terminal.cols, 52)
  assert.equal(terminal.rows, 8)
  state.wrapped = false
  window.output('', false, 1)
  state.wrapped = true
  window.output('', false, 2)
  flush()
  assert.equal(terminal.cols, 52)
  state.wrapped = false
  window.output('', false, 3)
  flush()
  assert.equal(terminal.cols, 110)
  assert.equal(
    sent.some((message) => 'input' in JSON.parse(message)),
    false,
  )
})

test('ConPTY hard wraps include CJK trailing cells, but do not block shrinking, alternate screens or Unix PTYs', () => {
  for (const rightEdge of ['W', '']) {
    const { window, state } = terminalView()
    const terminal = window.terminal
    state.wrapped = false
    state.rightEdge = rightEdge
    state.width = rightEdge ? 1 : 0
    window.onresize()
    assert.equal(terminal.cols, 52)
    state.next = { cols: 41, rows: 22 }
    window.onresize()
    assert.equal(terminal.cols, 41)
    state.next.cols = 93
    state.normal = false
    window.onresize()
    assert.equal(terminal.cols, 93)
    state.normal = true
    state.wrapped = true
    state.next.cols = 120
    window.guardWrapped = false
    window.onresize()
    assert.equal(terminal.cols, 120)
  }
})

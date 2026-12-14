export type Control = { data: string } | { cols: number; rows: number }

// A live input buffer belongs to exactly one foreground terminal session.
// Coalesce bursts while RPC is in flight, preserving resize and key order.
// Once detached, an in-flight write may finish but nothing else can be sent.
export function liveControls(write: (action: Control) => Promise<unknown>, fail: () => void) {
  const queue: Control[] = []
  let sending = false,
    closed = false
  const stop = () => {
    closed = true
    queue.length = 0
  }
  const reject = () => {
    if (closed) return
    stop()
    fail()
  }
  async function drain() {
    sending = true
    try {
      while (!closed && queue.length) await write(queue.shift()!)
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

import type { ChangeLine } from '../development/diff'

// A small, bounded line comparison. Large documents stay independently pageable.
// These rows describe two immutable snapshots and never drive a merge or a write.
export function compareText(current: string, incoming: string): ChangeLine[] | undefined {
  if (current.length + incoming.length > 48000) return
  const a = current ? current.split(/\r?\n/) : []
  const b = incoming ? incoming.split(/\r?\n/) : []
  if (a.length + b.length > 240) return
  const scores = Array.from({ length: a.length + 1 }, () => new Uint16Array(b.length + 1))
  for (let i = a.length - 1; i >= 0; i--) {
    for (let j = b.length - 1; j >= 0; j--) {
      scores[i][j] = a[i] === b[j] ? scores[i + 1][j + 1] + 1 : Math.max(scores[i + 1][j], scores[i][j + 1])
    }
  }
  let i = 0,
    j = 0
  const out: ChangeLine[] = []
  while (i < a.length || j < b.length) {
    if (i < a.length && j < b.length && a[i] === b[j]) {
      out.push({ text: a[i], mark: ' ', left: ++i, right: ++j })
    } else if (i < a.length && (j === b.length || scores[i + 1][j] >= scores[i][j + 1])) {
      out.push({ text: a[i], mark: '-', left: ++i })
    } else out.push({ text: b[j], mark: '+', right: ++j })
  }
  return out
}

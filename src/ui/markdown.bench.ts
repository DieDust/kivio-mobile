// Parsing only. Control is the same parser without the reusable sealed prefix.
// This is independent of Android frame, rendering, network and IME timings.
import { performance } from 'node:perf_hooks'
import assert from 'node:assert/strict'
import { createReader } from './markdown'

const example = [
  '### Progress 进度记录',
  'A long paragraph with **bold** text, instructions, paths and Unicode 文字。',
  '',
  '| Project | Work | Status |',
  '| --- | ---: | :---: |',
  '| Example | 42 | Done |',
  '',
  '~~~tsx',
  'export function Moment(){ return <Text>消息</Text> }',
  '~~~',
  '',
].join('\n')
function summary(samples: number[]) {
  samples.sort((a, b) => a - b)
  const at = (q: number) => Number(samples[Math.ceil(samples.length * q) - 1].toFixed(4))
  return { p50: at(0.5), p95: at(0.95) }
}

for (const target of [10_000, 50_000, 200_000]) {
  const source = example.repeat(Math.ceil((target + 2200) / example.length))
  const before: number[] = [],
    after: number[] = []
  const read = createReader()
  for (let i = 0; i < 120; i++) {
    const text = source.slice(0, target + i * 16)
    const t = performance.now()
    const control = createReader()(text)
    const mid = performance.now()
    const current = read(text)
    const end = performance.now()
    if (i >= 20) {
      before.push(mid - t)
      after.push(end - mid)
    }
    assert.deepEqual(current, control)
  }
  console.log(
    JSON.stringify({
      node: process.version,
      chars: target,
      samples: 100,
      delta: 16,
      beforeMs: summary(before),
      afterMs: summary(after),
    }),
  )
}

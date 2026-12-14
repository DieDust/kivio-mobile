// Run with npx tsx src/ui/feed.bench.ts. Measures JS projection work only,
// excluding native input, network traffic and list rendering.
import { performance } from 'node:perf_hooks'
import assert from 'node:assert/strict'
import { feed, makeDirectorySnapshot } from './feed'
import type { Host, State } from '../core/types'

function quantiles(samples: number[]) {
  samples.sort((a, b) => a - b)
  const at = (q: number) => Number(samples[Math.ceil(samples.length * q) - 1]!.toFixed(4))
  return { p50: at(0.5), p95: at(0.95) }
}
function syntheticHost(key: string, rows: number): Host {
  return {
    key,
    label: 'Kivio',
    environmentId: key,
    os: 'macOS',
    machine: 'laptop',
    kind: 'direct',
    base: 'https://localhost',
    status: 'online',
    full: true,
    writable: true,
    canStop: true,
    capabilities: {},
    unread: 0,
    notificationsEnabled: false,
    projects: [],
    bots: [],
    sets: [],
    tasks: [],
    pending: [],
    notices: [],
    uploads: {},
    drafts: {},
    deliveries: [],
    chats: {},
    threads: Array.from({ length: rows }, (_, i) => ({
      id: String(i),
      title: '项目 ' + i,
      status: i % 50 ? 'idle' : 'running',
      updatedAt: rows - i,
      createdAt: i,
    })),
  }
}
for (const count of [100, 1000, 10000]) {
  const a = syntheticHost('A', count),
    b = syntheticHost('B', count)
  const view = makeDirectorySnapshot()
  const initial: State = { ready: true, account: null, hosts: [a, b] }
  const stamp = view(initial)
  const before: number[] = [],
    after: number[] = []
  for (let i = 0; i < 45; i++) {
    const state = { ...initial, hosts: [{ ...a, drafts: { test: 'x'.repeat(i) } }, b] }
    const start = performance.now()
    const list = feed(state.hosts)
    const middle = performance.now()
    const next = view(state)
    if (stamp !== next) feed(next.hosts)
    const end = performance.now()
    assert.equal(list.running.length, count / 25)
    assert.equal(next, stamp)
    if (i >= 15) {
      before.push(middle - start)
      after.push(end - middle)
    }
  }
  console.log(
    JSON.stringify({
      node: process.version,
      hosts: 2,
      rowsPerHost: count,
      updates: 30,
      beforeMs: quantiles(before),
      afterMs: quantiles(after),
    }),
  )
}

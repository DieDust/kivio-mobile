/** Synthetic history on two isolated real Host processes. No real accounts or models. */
import { execFileSync } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import { performance } from 'node:perf_hooks'
import { setTimeout as sleep } from 'node:timers/promises'
import { strict as assert } from 'node:assert'
import { applyDirectory, orderThreads, type Shell } from '../src/core/directory'

async function main() {
  process.env.KIVIO_CORE_LAB = '1'
  const { setup } = await import('./hosts.mjs')
  const trials = Number(process.argv[3] || 30)
  const sizes = (process.argv[4] || '100,1000,10000').split(',').map(Number)
  const summary = (xs: number[]) => {
    const sorted = xs.slice().sort((a, b) => a - b)
    const pct = (p: number) => Number(sorted[Math.ceil(p * sorted.length) - 1].toFixed(2))
    return { p50: pct(0.5), p95: pct(0.95), peak: pct(1) }
  }
  console.log(
    JSON.stringify({ runtime: process.version, arch: process.arch, platform: process.platform, trials }),
  )
  for (const count of sizes) {
    const hosts = await Promise.all(['A', 'B'].map((label) => setup(label + count, 0, { benchCount: count })))
    const cursor = async (host: (typeof hosts)[number], base?: Shell, full = false) => {
      const path = base
        ? '/api/v1/shell?resumeFrom=' + base.sequence
        : full
          ? '/api/v1/shell?omitOlderSettled=false'
          : '/api/v1/shell'
      let bytes = 0
      const data = await host.call(path, undefined, (size: number) => {
        bytes = size
      })
      const state = applyDirectory(base, data)
      const visible = orderThreads(state.threads, {})
      assert.ok(visible.length > 0)
      return {
        state,
        mode: data.mode,
        bytes,
        rows: (data.rows ?? data.events ?? data.snapshot.threads).length,
      }
    }
    const bench = async (kind: string, base?: Shell[], changes = 0) => {
      const elapsed: number[] = [],
        rss: number[] = [],
        client: number[] = [],
        bytes: number[] = [],
        rows: number[] = []
      const modes = new Set<string>()
      let last: Shell[] = []
      for (let r = 0; r < trials; r++) {
        const start = performance.now()
        const result = await Promise.all(hosts.map((host, n) => cursor(host, base?.[n])))
        elapsed.push(performance.now() - start)
        client.push(process.memoryUsage().rss / 1048576)
        rss.push(
          ...execFileSync('ps', ['-o', 'rss=', '-p', hosts.map((h) => h.pid()).join(',')], {
            encoding: 'utf8',
          })
            .trim()
            .split(/\s+/)
            .map(Number)
            .map((v) => v / 1024),
        )
        for (const row of result) {
          bytes.push(row.bytes)
          rows.push(row.rows)
          modes.add(row.mode)
          if (changes) {
            for (let n = 0; n < changes; n++)
              assert.equal(
                row.state.threads.find((t) => t.id === 'conv_bench_' + String(count - 3 - n).padStart(5, '0'))
                  ?.title,
                'Update ' + changes + '/' + n,
              )
          }
        }
        last = result.map((row) => row.state)
      }
      console.log(
        JSON.stringify({
          count,
          kind,
          changes,
          modes: [...modes],
          bothMs: summary(elapsed),
          perHostBytes: summary(bytes),
          perHostResponseRows: summary(rows),
          hostRSSMiB: summary(rss),
          clientRSSMiB: summary(client),
        }),
      )
      return last
    }
    const full = await Promise.all(hosts.map((host) => cursor(host, undefined, true)))
    for (const item of full) assert.equal(item.state.threads.length, count)
    let base = await bench('cold')
    for (const changes of [1, 50]) {
      for (let n = 0; n < changes; n++) {
        const conversationId = 'conv_bench_' + String(count - 3 - n).padStart(5, '0')
        await Promise.all(
          hosts.map((h) =>
            h.rpc(
              'chat_update_conversation',
              { conversationId, title: 'Update ' + changes + '/' + n },
              randomUUID(),
            ),
          ),
        )
      }
      await sleep(150)
      base = await bench('resume', base, changes)
    }
    await Promise.all(hosts.map((h) => h.stop()))
  }
  process.exit(0)
}
main().catch((e) => {
  console.error(
    'FAIL',
    e.name,
    String(e.message).split('\n')[0].slice(0, 120),
    e.stack
      ?.split('\n')
      .filter((line: string) => line.includes('src/core/') || line.includes('core-bench.ts'))
      .join('\n'),
  )
  process.exit(1)
})

import { transport } from '../../modules/kivio-transport'
import {
  composeScopeKey,
  readComposeMemory,
  rememberComposeRun,
  rememberComposeTarget,
  type ComposeMemory,
  type ComposeRunDefaults,
  type ComposeTarget,
} from './newConversation'

const memoryKey = 'ui-compose-memory'

let current: ComposeMemory = {}
let hydrated = false
let queue = Promise.resolve()
const listeners = new Set<() => void>()

function notify() {
  listeners.forEach((fn) => fn())
}

export function hydrateComposeMemory() {
  if (hydrated) return
  hydrated = true
  queue = queue
    .then(() => transport.read(memoryKey))
    .catch(() => null)
    .then((raw) => {
      const parsed = readComposeMemory(raw)
      if (!current.target && parsed.target) current = { ...current, target: parsed.target }
      if (!current.lastRun && parsed.lastRun) current = { ...current, lastRun: parsed.lastRun }
      if (parsed.byScope) {
        current = { ...current, byScope: { ...parsed.byScope, ...(current.byScope || {}) } }
      }
      notify()
    })
}

export function getComposeMemory() {
  return current
}

export function subscribeComposeMemory(fn: () => void) {
  listeners.add(fn)
  return () => {
    listeners.delete(fn)
  }
}

function persist(next: ComposeMemory) {
  current = next
  notify()
  const serialized = JSON.stringify(next)
  queue = queue.then(() => transport.write(memoryKey, serialized)).catch(() => {})
}

export function saveComposeTarget(target: ComposeTarget) {
  const next = rememberComposeTarget(current, target)
  if (next !== current) persist(next)
}

export function saveComposeRun(
  environmentId: string,
  projectId: string | undefined,
  setId: string | undefined,
  run: ComposeRunDefaults,
) {
  const scope = composeScopeKey(environmentId, projectId, setId)
  const next = rememberComposeRun(current, scope, run)
  if (next !== current) persist(next)
}

export function readSavedRun(environmentId: string, projectId?: string, setId?: string) {
  const scope = composeScopeKey(environmentId, projectId, setId)
  return current.byScope?.[scope] || current.lastRun
}

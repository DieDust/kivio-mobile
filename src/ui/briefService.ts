import { AppState, Platform } from 'react-native'
import { digestStringAsync, CryptoDigestAlgorithm } from 'expo-crypto'
import { phone } from '../../modules/kivio-agent'
import { transport } from '../../modules/kivio-transport'
import { appleDevice } from '../system'
import { appleEfforts } from './applePreferences'
import { matchesAppleStarter, readStarters, StarterSession } from './starterPrompts'
import {
  ServiceCooldown,
  BriefCache,
  freshBrief,
  lightEffort,
  grantScope,
  type ProjectSeed,
} from './projectBrief'

const cooldown = new ServiceCooldown()
const starters = new StarterSession(() => Date.now(), Platform.OS === 'android' ? 600000 : 0)
const storage = 'project-briefs-v1'
const cache = new BriefCache({
  read: async () => JSON.parse((await transport.read(storage)) || '[]'),
  write: (rows) => transport.write(storage, JSON.stringify(rows)),
})
const fingerprint = (input: string) => digestStringAsync(CryptoDigestAlgorithm.SHA256, input)

async function destination() {
  if (Platform.OS === 'ios') {
    const p = await appleDevice.profile()
    if (p.support !== 'rust' || p.enabled !== 'yes' || !p.model || !p.base || p.lightOff === 'yes') return
    const model = p.light || p.model
    const base = p.lightBase || p.base
    const levels = appleEfforts({ ...p, base, model, levels: p.light ? p.lightLevels : p.levels })
    const effort = lightEffort(levels.values)
    return {
      model,
      effort,
      scope: JSON.stringify([base, model, p.lightId || p.chatId]),
      run: (input: string) =>
        appleDevice.projectBrief(input, { ...p, effort, nested: levels.nested ? 'yes' : 'no' }),
    }
  }
  const native = phone
  if (!native?.briefProfile || !native.projectBrief) return
  const profile: unknown = JSON.parse(await native.briefProfile())
  if (!profile || typeof profile !== 'object' || !('scope' in profile) || !('model' in profile)) return
  const { model, scope } = profile
  if (typeof model !== 'string' || !model || typeof scope !== 'string' || !scope) return
  const effort = 'effort' in profile && typeof profile.effort === 'string' ? profile.effort : ''
  return { model, effort, scope, run: (input: string) => native.projectBrief(scope, input) }
}

export async function bindBrief(seed: ProjectSeed, revision?: string, phoneRequest?: string) {
  // A phone project must never fall through to the Link workspace bridge,
  // including when JS is running against an older Android installation.
  if (revision !== undefined && (Platform.OS !== 'android' || !phoneRequest || !phone?.phoneProjectBrief)) return
  const dest = await destination()
  if (!dest) return
  // The native layer rechecks the saved destination before dispatch. Never
  // persist source IDs, server URLs, prompts, user drafts or the provider key.
  const scope = await fingerprint(grantScope(seed.scope, dest.scope))
  // Rebuild old two-question cards without broadening existing project grants.
  const key = await fingerprint(JSON.stringify(revision ? [4, scope, seed.input, revision] : [3, scope, seed.input]))
  return {
    scope,
    model: dest.model,
    effort: dest.effort,
    issue: () => cooldown.issue(dest.scope),
    peek: () => cache.get(scope, key),
    forget: () => cache.forget(scope),
    produce: (stillVisible: () => boolean, manual: boolean) =>
      cache.get(
        scope,
        key,
        async () => {
          if (!stillVisible() || AppState.currentState !== 'active') return
          if (!manual && cooldown.issue(dest.scope)) return
          const raw = revision === undefined
            ? await dest.run(seed.input)
            : await phone!.phoneProjectBrief!(dest.scope, phoneRequest!, manual)
          if (!stillVisible() || AppState.currentState !== 'active') return
          const response = raw ? JSON.parse(raw) : undefined
          cooldown.observe(dest.scope, response)
          return freshBrief(response, seed.input)
        },
        manual,
        () => stillVisible() && AppState.currentState === 'active',
      ),
  }
}
export type Binding = NonNullable<Awaited<ReturnType<typeof bindBrief>>>
let unwatch: (() => void) | undefined
function clearStarters() {
  starters.clear()
  unwatch?.()
  unwatch = undefined
}

// An owner can leave the empty canvas before locking the phone. Watch the
// cache itself until it expires, even if no suggestions are being rendered.
function watchStarters() {
  if (unwatch) return
  const blur = AppState.addEventListener('blur', clearStarters)
  const change = AppState.addEventListener('change', (state) => {
    if (state !== 'active') clearStarters()
  })
  const timer = setTimeout(clearStarters, 600000)
  unwatch = () => {
    blur.remove()
    change.remove()
    clearTimeout(timer)
  }
}

export async function loadStarters(key: string, input: string, visible: () => boolean) {
  if (Platform.OS === 'ios') {
    const active = () => visible() && AppState.currentState === 'active'
    if (!active()) return
    const p = await appleDevice.profile()
    if (!active() || !matchesAppleStarter(p, key, input)) return
    watchStarters()
    return starters.request(key, async () => {
      if (!active()) return
      const levels = appleEfforts({
        ...p, base: p.lightBase || p.base, model: p.light || p.model, levels: p.light ? p.lightLevels : p.levels,
      })
      const raw = await appleDevice.starterPrompts(input, {
        ...p, effort: lightEffort(levels.values), nested: levels.nested ? 'yes' : 'no',
      })
      if (!raw || !active()) return
      return readStarters(JSON.parse(raw), JSON.parse(input).lang === 'zh')
    })
  }
  const native = phone
  if (Platform.OS !== 'android' || !native?.starterPrompts || !visible()) return
  const dest = await destination()
  if (!dest || !visible() || AppState.currentState !== 'active') return
  watchStarters()
  return starters.request(JSON.stringify([dest.scope, key]), async () => {
    if (!visible() || AppState.currentState !== 'active') return
    const raw = await native.starterPrompts!(dest.scope, input)
    if (!raw || !visible() || AppState.currentState !== 'active') return
    return readStarters(JSON.parse(raw), JSON.parse(input).lang === 'zh')
  })
}

export const clearBriefs = () => {
  cooldown.clear()
  clearStarters()
  return cache.clear()
}

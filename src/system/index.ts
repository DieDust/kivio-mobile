import { requireNativeModule } from 'expo-modules-core'
import { AppState, DeviceEventEmitter, PermissionsAndroid, Platform } from 'react-native'
import { digestStringAsync, CryptoDigestAlgorithm } from 'expo-crypto'
import { getLocales } from 'expo-localization'
import { transport, resolvePush } from '../../modules/kivio-transport'
import type { State } from '../core/types'
import type { Target } from '../ui/flow'
import { stage } from '../stage'

type Status = 'available' | 'denied' | 'granted' | 'unsupported'
const native = requireNativeModule<{
  haptic?(confirm: boolean): Promise<void>
  addListener?(name: 'commandPalette', listener: () => void): { remove(): void }
  navigationAppearance(dark: boolean): Promise<void>
  dictation(): Promise<string>
  cancelDictation(): Promise<void>
  enable(on: boolean): Promise<void>
  notificationState(): Promise<Status>
  publish(label: string, time: string, route: string, active: boolean): Promise<void>
}>('KivioSystem')
export function haptic(kind: 'select' | 'confirm') {
  if (AppState.currentState === 'active') void native.haptic?.(kind === 'confirm').catch(() => {})
}
export function observeCommands(show: () => void) {
  const sub =
    Platform.OS === 'ios'
      ? native.addListener?.('commandPalette', show)
      : DeviceEventEmitter.addListener('KivioCommandPalette', show)
  return () => sub?.remove()
}
export function observeCompletion(accept: () => void) {
  const sub = DeviceEventEmitter.addListener('KivioAcceptCompletion', accept)
  return () => sub.remove()
}
export function setNavigationAppearance(dark: boolean) {
  if (Platform.OS === 'android' || Platform.OS === 'ios') {
    void native.navigationAppearance?.(dark).catch(() => {})
  }
}
export async function dictation() {
  if (
    Platform.OS === 'android' &&
    (await PermissionsAndroid.request(PermissionsAndroid.PERMISSIONS.RECORD_AUDIO)) !== 'granted'
  )
    throw Error('PERMISSION')
  if (AppState.currentState !== 'active') throw Error('INACTIVE')
  return native.dictation()
}
export const cancelDictation = () => native.cancelDictation()
export const notificationState = () =>
  stage >= 3 ? native.notificationState() : Promise.resolve<Status>('unsupported')
export async function requestNotifications() {
  if (stage < 3) return 'unsupported'
  if (Platform.OS === 'android' && Platform.Version >= 33)
    await PermissionsAndroid.request(PermissionsAndroid.PERMISSIONS.POST_NOTIFICATIONS)
  await native.enable(true)
  return notificationState()
}
export const disableNotifications = () => native.enable(false)

export const routeId = (target: Target) =>
  digestStringAsync(CryptoDigestAlgorithm.SHA256, JSON.stringify(target))
const routeKey = 'system-route'
export async function resolveActivity(url: string) {
  if (url.startsWith('kiviomobile://notice/')) return (await resolvePush(url)) ?? undefined
  const hash = /^kiviomobile:\/\/activity\/([a-f0-9]{64})$/.exec(url)?.[1]
  if (!hash) return
  const raw = await transport.read(routeKey)
  if (!raw) return
  const target = JSON.parse(raw) as Target
  if ((await routeId(target)) === hash) return target
}
let chinese: boolean | undefined
const languageListeners = new Set<() => void>()
export function setActivityLanguage(zh: boolean) {
  if (zh === chinese) return
  chinese = zh
  for (const listener of languageListeners) listener()
}
export function observeActivityLanguage(listener: () => void) {
  languageListeners.add(listener)
  return () => languageListeners.delete(listener)
}
export function activityPublisher() {
  let current = '',
    chain = Promise.resolve()
  let previous: State['hosts'] | undefined
  return (state: State, force = false) => {
    if (stage < 3 || !state.ready) return
    if (
      !force &&
      previous?.length === state.hosts.length &&
      state.hosts.every((h, i) => {
        const last = previous?.[i]
        return (
          last?.key === h.key &&
          h.status === last.status &&
          h.pending === last.pending &&
          h.tasks === last.tasks &&
          h.threads === last.threads &&
          h.lastSync === last.lastSync &&
          h.inboxReady === last.inboxReady
        )
      })
    )
      return
    previous = state.hosts
    const hosts = state.hosts.filter((h) => !['login', 'revoked', 'approval', 'mismatch'].includes(h.status))
    const pending = hosts.flatMap((h) =>
      h.pending.map((p) => ({
        hostId: h.key,
        conversationId: p.conversationId,
        interactionId: p.interactionId,
        runId: p.runId,
      })),
    )
    const tasks = hosts.flatMap((h) =>
      h.tasks
        .filter((x) => x.status === 'running' || x.status === 'queued')
        .map((x) => ({ hostId: h.key, taskId: x.id, runId: x.runId, automation: x.kind === 'automation' })),
    )
    const working = hosts.flatMap((h) =>
      h.threads
        .filter(
          (x) => !x.archived && x.status === 'running' && !h.pending.some((p) => p.conversationId === x.id),
        )
        .map((x) => ({ hostId: h.key, conversationId: x.id })),
    )
    const target: Target | undefined = pending[0] ?? tasks[0] ?? working[0]
    if (!target && hosts.some((h) => h.status === 'connecting' || (h.status === 'online' && !h.inboxReady)))
      return
    const count = working.length
    const zh = chinese ?? getLocales()[0]?.languageCode === 'zh'
    const when = hosts.find((h) => h.key === target?.hostId) ?? hosts[0]
    const offline = when && when.status !== 'online'
    const time = when?.lastSync
      ? new Date(when.lastSync).toLocaleString(undefined, {
          month: 'numeric',
          day: 'numeric',
          hour: '2-digit',
          minute: '2-digit',
        })
      : ''
    const label = pending.length
      ? (zh ? '待回答 ' : 'Needs you · ') + pending.length
      : tasks.length
        ? (zh ? '工作中 ' : 'Working · ') + tasks.length
        : count
          ? (zh ? '工作中 ' : 'Working · ') + count
          : zh
            ? '打开 Kivio'
            : 'Open Kivio'
    const background = AppState.currentState !== 'active'
    const stamp =
      (time && background ? (zh ? '同步于 ' : 'Synced ') : offline ? (zh ? '离线 · ' : 'Offline · ') : '') +
      time
    const key = JSON.stringify([target, label, stamp])
    if (key === current && !force) return
    current = key
    chain = chain
      .then(async () => {
        if (key !== current) return
        if (target) await transport.write(routeKey, JSON.stringify(target))
        else await transport.removeFile(routeKey)
        await native.publish(label, stamp, target ? await routeId(target) : '', !!target)
      })
      .catch(() => {
        current = ''
        previous = undefined
      })
  }
}

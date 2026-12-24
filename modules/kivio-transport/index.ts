import type { ComponentType } from 'react'
import type { ViewProps } from 'react-native'
import { TransportError } from './error'
import { nearbyComputers, shareBrowse, type LanPeer } from './nearby'
export { TransportError } from './error'
import { requireNativeModule, requireNativeViewManager } from 'expo-modules-core'

export const defaultLink = 'https://link.kivio-desktop.xyz'

export interface Descriptor {
  environmentId: string
  /** Native pin of the Host's stable public key, after an authenticated lookup. */
  hostKeyId?: string
  /** Thumbprint of this route's DPoP key. Never used as a device identifier. */
  subjectId?: string
  label: string
  serverVersion: string
  protocolVersion: number
  platform: { os: string; arch: string; machine?: string | null }
  capabilities: Record<string, unknown>
  scopes?: string[]
  /** Negotiated on this socket's verified hello only. */
  workspaceWatch?: boolean
}

/** Rotates on re-pair, not on reconnection or token renewal. Use id as storage partition. */
export interface Host {
  id: string
  environmentId: string
  /** Native pin of the Host's stable public key, after an authenticated lookup. */
  hostKeyId?: string
  /** Thumbprint of this route's DPoP key. Never used as a device identifier. */
  subjectId?: string
  label: string
  kind: 'direct' | 'link'
  /** True when this direct HTTPS route was discovered via Kivio Link rather than manual QR pairing. */
  learned?: boolean
  /** Optional SHA-256 leaf certificate fingerprint (`sha256:<64-hex>`) for pinned LAN HTTPS routes. */
  tlsFingerprint?: string
  base: string
  /** Fresh Link directory observation only. A relay tunnel is not a phone session. */
  relayStatus?: 'online' | 'offline'
  offlineReason?: 'tunnel_released' | 'health_timeout' | 'health_failed' | 'health_invalid_proof'
  endpointFailure?: 'tunnel_down' | 'timeout' | 'tunnel_protocol_error' | 'health_check_rejected' | 'invalid_health_response' | 'invalid_health_proof'
  /** User-facing network address only. Key binding stays inside the native transport. */
  lanAddress?: string
  platform?: Descriptor['platform']
  presence?: 'online' | 'offline'
}

export interface Catalog {
  hosts: Host[]
  account: { userId?: string; email: string; relay: string } | null
  ignoredCount?: number
}

export interface DeviceAuth {
  id: string
  userCode: string
  verificationUriComplete: string
  interval: number
  expiresIn: number
}

export interface TransportEvent {
  id: string
  generation: string
  frame: Record<string, unknown> // server JSON, or { type: 'disconnected' | 'session_revoked' }
}

export interface LinkDirectoryEvent {
  type?: 'connected' | 'directory_changed' | 'disconnected'
  connected?: boolean
  reason?: string
  unsupported?: boolean
}

export interface Transport {
  relocateLan?(): Promise<void>
  verificationCode?(id: string): Promise<string>
  catalog(): Promise<Catalog>
  refreshLink(resetIgnored?: boolean): Promise<Catalog>
  setLinkEventsActive?(active: boolean): Promise<void>
  onLinkDirectoryChanged?(handler: (event: LinkDirectoryEvent) => void): () => void
  linkStatus(base: string): Promise<{ passwordAuthEnabled: boolean; providers: string[] }>
  startDeviceAuth(base: string): Promise<DeviceAuth>
  pollDeviceAuth(id: string): Promise<'pending' | 'slow_down' | 'approved'>
  cancelDeviceAuth(id: string): Promise<void>
  login(base: string, email: string, password: string): Promise<void>
  logout(): Promise<void>
  probe(base: string, route?: string | LanPeer): Promise<Descriptor>
  pair(base: string, code: string, expectedEnvironmentId: string, route?: string | LanPeer): Promise<Host>
  remove(id: string, revoke: boolean): Promise<boolean>
  /** Resolves after verified hello. Caller chooses unique generation per connection attempt. */
  connect(id: string, generation: string): Promise<Descriptor>
  disconnect(id: string, generation: string): Promise<void>
  checkConnection?(id: string, generation: string): Promise<void>
  subscribe(id: string, generation: string, resumeFrom?: number, includeAll?: boolean): Promise<void>
  workspaceWatch?(id: string, generation: string, watchId: number, workdir: string, paths: string[]): Promise<void>
  reportView?(id: string, generation: string, conversationId: string | null): Promise<void>
  syncPushNotices?(id: string, unreadNoticeIds: string[]): Promise<void>
  ack(id: string, generation: string, sequence: number): Promise<void>
  onEvent(listener: (event: TransportEvent) => void): () => void
  shell(id: string, generation: string, resumeFrom?: number, includeAll?: boolean): Promise<unknown>
  rpc(id: string, generation: string, cmd: string, args: Record<string, unknown>, commandId?: string): Promise<unknown>
  read(key: string): Promise<string | null>
  write(key: string, value: string): Promise<void>
  removeFile(key: string): Promise<void>
  fetchPreview?(base: string, path: string, tlsFingerprint?: string): Promise<string>
}

type Bridge = {
  request(action: string, input: string): Promise<string>
  setKeyboardModalScopeDepth?(depth: number): void
  getKeyboardOverlap?(): number
  addListener(name: 'pushUrl', listener: (event: { url: string }) => void): { remove(): void }
  addListener(name: 'linkDirectoryChanged', listener: (event: LinkDirectoryEvent) => void): { remove(): void }
  addListener(name: 'frame', listener: (event: {
    id: string
    generation: string
    frame: string
  }) => void): { remove(): void }
}

let bridge: Bridge | undefined
function getBridge(): Bridge {
  return bridge ??= requireNativeModule<Bridge>('KivioTransport')
}

// JSON as a string keeps exact protocol names and avoids React Native's nested
// conversion and arbitrary platform exception messages in rejected promises.
async function call<T>(action: string, input: object = {}): Promise<T> {
  const response = await getBridge().request(action, JSON.stringify(input))
  let result: { value: T; error?: string; status?: number; retryAfter?: number }
  try {
    result = JSON.parse(response)
    if (result && 'raw' in result && typeof result.raw === 'string') return JSON.parse(result.raw)
    if (!result || (!('value' in result) && !('error' in result))) throw new Error()
  } catch {
    throw new TransportError('INVALID')
  }
  if (result.error) {
    const retryAfter =
      typeof result.retryAfter === 'number' && Number.isFinite(result.retryAfter) && result.retryAfter > 0
        ? result.retryAfter
        : undefined
    throw new TransportError(result.error, result.status, retryAfter)
  }
  return result.value
}

/** TXT records are presentation hints. Only the native transport can change a
 * paired route, after authenticating the advertised endpoint. */
export const findNearby = shareBrowse(async () => nearbyComputers(await call('findNearby')))

// A pinned HTTPS URL and a QR-bound LAN peer use different native routes.
// Forward exactly one binding, without treating the LAN pin as a certificate.
function pairingRoute(route?: string | LanPeer) {
  return typeof route === 'string' ? { tlsFingerprint: route } : route ? { lan: route } : {}
}

export const transport: Transport = {
  relocateLan: async () => { await findNearby() },
  verificationCode: id => call('verificationCode', { id }),
  catalog: () => call('catalog'),
  refreshLink: (resetIgnored = false) => call('refreshLink', resetIgnored ? { resetIgnored: true } : {}),
  setLinkEventsActive: active => call('setLinkEventsActive', { active }),
  onLinkDirectoryChanged(handler) {
    const subscription = getBridge().addListener('linkDirectoryChanged', event => {
      handler(event ?? {})
    })
    return () => subscription.remove()
  },
  linkStatus: base => call('linkStatus', { base }),
  startDeviceAuth: base => call('startDeviceAuth', { base }),
  pollDeviceAuth: id => call('pollDeviceAuth', { id }),
  cancelDeviceAuth: id => call('cancelDeviceAuth', { id }),
  login: (base, email, password) => call('login', { base, email, password }),
  logout: () => call('logout'),
  probe: (base, route) => call('probe', { base, ...pairingRoute(route) }),
  pair: (base, code, expectedEnvironmentId, route) =>
    call('pair', { base, code, expectedEnvironmentId, ...pairingRoute(route) }),
  remove: (id, revoke) => call('remove', { id, revoke }),
  connect: (id, generation) => call('connect', { id, generation }),
  disconnect: (id, generation) => call('disconnect', { id, generation }),
  checkConnection: (id, generation) => call('checkConnection', { id, generation }),
  subscribe: (id, generation, resumeFrom, includeAll) => call('subscribe', { id, generation, resumeFrom, includeAll }),
  workspaceWatch: (id, generation, watchId, workdir, paths) =>
    call('workspaceWatch', { id, generation, watchId, workdir, paths }),
  reportView: (id, generation, conversationId) =>
    call('reportView', { id, generation, conversationId }),
  syncPushNotices: (id, unreadNoticeIds) =>
    call('syncPushNotices', { id, unreadNoticeIds }),
  ack: (id, generation, sequence) => call('ack', { id, generation, sequence }),
  shell: (id, generation, resumeFrom, includeAll) => call('shell', { id, generation, resumeFrom, includeAll }),
  rpc: (id, generation, cmd, args, commandId) => call('rpc', { id, generation, cmd, args, commandId }),
  read: key => call('read', { key }),
  write: (key, value) => call('write', { key, value }),
  removeFile: key => call('removeFile', { key }),
  fetchPreview: (base, path, tlsFingerprint) =>
    call('fetchPreview', tlsFingerprint ? { base, path, tlsFingerprint } : { base, path }),
  onEvent(listener) {
    const subscription = getBridge().addListener('frame', event => {
      let frame: Record<string, unknown>
      try {
        frame = JSON.parse(event.frame)
      } catch {
        frame = { type: 'disconnected' }
      }
      listener({ id: event.id, generation: event.generation, frame })
    })
    return () => subscription.remove()
  },
}

export { normalizeTlsFingerprint, parsePairingUrl } from './pairing'

export type NetworkProxyMode = 'system' | 'none' | 'custom'
export type NetworkProxyConfig = {
  mode: NetworkProxyMode
  url: string
  bypass: string
}
export type NetworkProxyTestResult = {
  latencyMs: number
}

export function getNetworkProxy(): Promise<NetworkProxyConfig> {
  return call('networkProxyGet')
}

export function setNetworkProxy(config: NetworkProxyConfig): Promise<NetworkProxyConfig> {
  return call('networkProxySet', config)
}

export function testNetworkProxy(
  config: NetworkProxyConfig,
  target?: string,
  targetKind?: 'link' | 'direct',
  tlsFingerprint?: string,
): Promise<NetworkProxyTestResult> {
  return call('networkProxyTest', {
    ...config,
    ...(target ? { target } : {}),
    ...(targetKind ? { targetKind } : {}),
    ...(tlsFingerprint ? { tlsFingerprint } : {}),
  })
}

export type PushState = {
  distributors: string[]
  permitted: boolean
  asked: boolean
  leaseUntil?: Record<string, number>
  removalUnconfirmed?: Record<string, boolean>
  hosts: Record<string, 'off' | 'pending' | 'enabled' | 'failed' | 'unavailable'>
}

export async function pushState(): Promise<PushState> {
  const state = await call<PushState>('pushState')
  return { ...state, asked: state.asked ?? ((await transport.read('push-permission-asked')) === 'true') }
}

export async function enablePush(id: string, distributor: string, zh: boolean, completed = false): Promise<void> {
  const { Platform, PermissionsAndroid } = await import('react-native')
  if (Platform.OS === 'ios') return call('enablePush', { id, distributor, zh, completed })
  if (Platform.OS !== 'android') throw new TransportError('DENIED')
  if (Platform.Version >= 33) {
    const access = await PermissionsAndroid.request(PermissionsAndroid.PERMISSIONS.POST_NOTIFICATIONS)
    await transport.write('push-permission-asked', 'true')
    if (access !== 'granted') throw new TransportError('DENIED')
  }
  return call('enablePush', { id, distributor, zh, completed })
}

export function disablePush(id: string): Promise<boolean> {
  return call('disablePush', { id })
}

export function resolvePush(url: string): Promise<{ hostId: string; notificationId: string } | null> {
  const ref = /^kiviomobile:\/\/notice\/([a-f0-9-]{36})$/.exec(url)?.[1]
  return ref ? call('resolvePush', { ref }) : Promise.resolve(null)
}

/** iOS may receive the APNs tap before JS begins listening. */
export function onPushUrl(listener: (url: string) => void): () => void {
  let active = true
  const seen = new Set<string>()
  const emit = (url: string) => {
    if (active && !seen.has(url)) {
      seen.add(url)
      listener(url)
    }
  }
  const subscription = getBridge().addListener('pushUrl', event => emit(event.url))
  void call<string[]>('pendingPush').then(urls => urls.forEach(emit)).catch(() => {})
  return () => { active = false; subscription.remove() }
}

export type KivioKeyboardSpacerNativeProps = ViewProps & {
  baseInset: number
  active: boolean
  inModal: boolean
  reduceMotion: boolean
}

let cachedKeyboardSpacerView: ComponentType<KivioKeyboardSpacerNativeProps> | null | undefined

/**
 * Returns the native iOS 120fps `KivioKeyboardSpacerView` when compiled into the
 * `KivioTransport` binary, or `null` on non-iOS platforms / older binaries.
 */
export function getNativeKeyboardSpacerView(): ComponentType<KivioKeyboardSpacerNativeProps> | null {
  if (cachedKeyboardSpacerView !== undefined) return cachedKeyboardSpacerView
  try {
    const expoGlobal = (globalThis as { expo?: { getViewConfig?: (m: string, v?: string) => unknown } }).expo
    if (!expoGlobal?.getViewConfig?.('KivioTransport', 'KivioKeyboardSpacerView')) {
      cachedKeyboardSpacerView = null
      return null
    }
    cachedKeyboardSpacerView = requireNativeViewManager<KivioKeyboardSpacerNativeProps>(
      'KivioTransport',
      'KivioKeyboardSpacerView',
    )
    return cachedKeyboardSpacerView
  } catch {
    cachedKeyboardSpacerView = null
    return null
  }
}

export function setNativeKeyboardModalScopeDepth(depth: number): void {
  try {
    getBridge().setKeyboardModalScopeDepth?.(Math.max(0, Math.round(depth)))
  } catch {}
}

export function getNativeKeyboardOverlap(): number {
  try {
    const raw = getBridge().getKeyboardOverlap?.()
    return typeof raw === 'number' && Number.isFinite(raw) && raw > 0 ? Math.round(raw) : 0
  } catch {
    return 0
  }
}

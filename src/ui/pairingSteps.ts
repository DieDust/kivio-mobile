import type { LanPeer } from '../../modules/kivio-transport/nearby'
import type { Descriptor } from '../../modules/kivio-transport'

// Only a scanned address may carry a code before verification. It cannot be
// edited in place or carried across to the manual entry path.
export type PairStep =
  | { kind: 'choose' | 'scan' }
  | { kind: 'manual'; address: string }
  | { kind: 'lan'; address: string; code: string; lan: LanPeer }
  | { kind: 'review'; address: string; code: string; tlsFingerprint?: string }
  | {
      kind: 'confirm'
      address: string
      code: string
      scanned: boolean
      target: Descriptor
      lan?: LanPeer
      tlsFingerprint?: string
    }

export function previousPairStep(step: PairStep): PairStep | undefined {
  if (step.kind === 'choose') return
  if (step.kind === 'confirm' && !step.scanned) return { kind: 'manual', address: step.address }
  return { kind: 'choose' }
}

// Inline input feedback only. The transport still validates the endpoint,
// certificate, protocol and device identity before exchanging credentials.
export function httpsAddress(value: string) {
  const trimmed = value.trim()
  if (!/^https:\/\/[^/?#@\\\s]+(?:\/[^?#\\\s]*)?$/i.test(trimmed)) return
  return trimmed.replace(/\/+$/, '')
}

export function isTailscaleHttpsAddress(value: string) {
  const normalized = httpsAddress(value)
  if (!normalized) return false
  try {
    return new URL(normalized).hostname.toLowerCase().endsWith('.ts.net')
  } catch {
    return false
  }
}

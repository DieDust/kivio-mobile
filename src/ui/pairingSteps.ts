import type { Descriptor } from '../../modules/kivio-transport'

// Only a scanned address may carry a code before verification. It cannot be
// edited in place or carried across to the manual entry path.
export type PairStep =
  | { kind: 'choose' | 'scan' }
  | { kind: 'manual'; address: string }
  | { kind: 'review'; address: string; code: string }
  | { kind: 'confirm'; address: string; code: string; scanned: boolean; target: Descriptor }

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

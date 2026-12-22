import { TransportError } from './error'

export function normalizeTlsFingerprint(input: string): string {
  const value = input.trim()
  const match = /^sha256:([0-9a-f]{64})$/i.exec(value)
  if (!match) throw new TransportError('INVALID')
  return 'sha256:' + match[1]!.toLowerCase()
}

/** Keep the whole HTTPS prefix. A one-use secret must never be part of an HTTP request URL. */
export function parsePairingUrl(input: string): { base: string; code: string; tlsFingerprint?: string } {
  const value = input.trim()
  if (!/^https:\/\//i.test(value)) throw new TransportError('HTTPS')
  const url = /^(https:\/\/[^/?#@\\%\s]+(?:\/[^?#@\\%\s]*)?)#([^\s]+)$/i.exec(value)
  if (!url || value.length > 4096 || /[\x00-\x1f\x7f]/.test(value)) throw new TransportError('INVALID')
  const base = url[1]!.replace(/\/+$/, '')
  if (base.slice(8).split('/').some((part) => !part || part === '.' || part === '..'))
    throw new TransportError('INVALID')
  const fragment = url[2]!
  if (/[#?]/.test(fragment)) throw new TransportError('INVALID')
  const segments = fragment.split('&')
  let rawCode: string | undefined
  let rawFp: string | undefined
  for (const segment of segments) {
    if (!segment) throw new TransportError('INVALID')
    const eq = segment.indexOf('=')
    if (eq <= 0) throw new TransportError('INVALID')
    const key = segment.slice(0, eq).toLowerCase()
    const rawVal = segment.slice(eq + 1)
    if (!rawVal) throw new TransportError('INVALID')
    if (key === 'pair') {
      if (rawCode !== undefined) throw new TransportError('INVALID')
      rawCode = rawVal
    } else if (key === 'fp' || key === 'pin') {
      if (rawFp !== undefined) throw new TransportError('INVALID')
      rawFp = rawVal
    } else {
      throw new TransportError('INVALID')
    }
  }
  if (rawCode === undefined) throw new TransportError('INVALID')
  let code: string
  try {
    code = decodeURIComponent(rawCode)
  } catch {
    throw new TransportError('INVALID')
  }
  if (!code || /[\s\x00-\x1f\x7f&#?]/.test(code)) throw new TransportError('INVALID')
  if (rawFp === undefined) return { base, code }
  let decodedFp: string
  try {
    decodedFp = decodeURIComponent(rawFp)
  } catch {
    throw new TransportError('INVALID')
  }
  const tlsFingerprint = normalizeTlsFingerprint(decodedFp)
  return { base, code, tlsFingerprint }
}

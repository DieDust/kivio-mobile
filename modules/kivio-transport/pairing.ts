import { TransportError } from './error'

/** Keep the whole HTTPS prefix. A one-use secret must never be part of an HTTP request URL. */
export function parsePairingUrl(input: string): { base: string; code: string } {
  const value = input.trim()
  if (!/^https:\/\//i.test(value)) throw new TransportError('HTTPS')
  const url = /^(https:\/\/[^/?#@\\%\s]+(?:\/[^?#@\\%\s]*)?)#pair=([^&#?\s]+)$/i.exec(value)
  if (!url || value.length > 4096 || /[\x00-\x1f\x7f]/.test(value)) throw new TransportError('INVALID')
  const base = url[1]!.replace(/\/+$/, '')
  if (base.slice(8).split('/').some((part) => !part || part === '.' || part === '..'))
    throw new TransportError('INVALID')
  let code: string
  try {
    code = decodeURIComponent(url[2]!)
  } catch {
    throw new TransportError('INVALID')
  }
  if (!code || /[\s\x00-\x1f\x7f&#?]/.test(code)) throw new TransportError('INVALID')
  return { base, code }
}

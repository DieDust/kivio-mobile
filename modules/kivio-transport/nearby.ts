/** DNS-SD records and legacy QR codes are hints only. They never supply
 * trust, a login credential, or a URL that can be opened externally. */
export type NearbyComputer = {
  label: string
  address: string
  environmentId: string
  platform?: string
  nativePairing: boolean
  relocated?: true
}
/** Android NSD can reject simultaneous requests for the same service.
 * Only share an in-flight browse. Never cache untrusted DNS-SD answers. */
export function shareBrowse(browse: () => Promise<NearbyComputer[]>) {
  let pending: Promise<NearbyComputer[]> | undefined
  return () => {
    if (!pending) {
      pending = browse().finally(() => {
        pending = undefined
      })
    }
    return pending
  }
}

export type LanPeer = {
  address: string
  environmentId: string
  pin: string
}

function privateEndpoint(input: string) {
  const m = /^(\d{1,3}(?:\.\d{1,3}){3}):([1-9]\d{0,4})$/.exec(input)
  if (!m || Number(m[2]) > 65535) return false
  const parts = m[1]!.split('.')
  if (parts.some((p) => Number(p) > 255 || String(Number(p)) !== p)) return false
  const [a, b] = parts.map(Number)
  return a === 10 || (a === 172 && b! >= 16 && b! <= 31) || (a === 192 && b === 168)
}

/** No key or pairing code is taken from an HTTP QR, even on the same Wi-Fi. */
export function legacyLanAddress(raw: string): string | undefined {
  const m = /^http:\/\/([0-9.:]{9,21})\/?(?:#pair=[\w-]{16})?$/i.exec(raw.trim())
  return m && privateEndpoint(m[1]!) ? m[1] : undefined
}

/** The QR binds a TLS public key, environment and one-use Kivio credential.
 * The stable logical origin keeps DPoP independent of DHCP and is resolved
 * only by the QR-bound native transport. No LAN address is sent to public DNS. */
export function parseLanPairing(raw: string) {
  if (raw.length > 300) return
  const m = /^kivio-lan:\/\/([0-9.:]{9,21})\/v1\/([\w-]{1,128})#([0-9a-f]{64})\.([\w-]{16})$/.exec(raw.trim())
  if (!m || !privateEndpoint(m[1]!) || Number(m[1]!.split(':')[1]) < 1024) return
  const lan: LanPeer = { address: m[1]!, environmentId: m[2]!, pin: m[3]! }
  return {
    lan,
    code: m[4]!,
    base: 'https://k' + lan.pin.slice(0, 40) + '.kivio.invalid:' + lan.address.split(':')[1],
  }
}

export function nearbyComputers(rows: unknown): NearbyComputer[] {
  if (!Array.isArray(rows)) return []
  const seen = new Set<string>()
  const result: NearbyComputer[] = []
  const clean = (s: unknown) =>
    typeof s === 'string'
      ? s
          .replace(/[\u0000-\u001f\u007f-\u009f\u200e\u200f\u202a-\u202e\u2066-\u2069]/g, '')
          .trim()
          .slice(0, 64)
      : ''
  for (const row of rows) {
    if (!row || typeof row.address !== 'string' || typeof row.environmentId !== 'string') continue
    if (!privateEndpoint(row.address) || !/^[\w-]{1,128}$/.test(row.environmentId) || seen.has(row.address))
      continue
    seen.add(row.address)
    result.push({
      address: row.address,
      label: clean(row.label) || row.address,
      environmentId: row.environmentId,
      platform: clean(row.platform),
      nativePairing: row.nativePairing === true,
      ...(row.nativePairing === true && row.relocated === true ? { relocated: true as const } : {}),
    })
    if (result.length === 12) break
  }
  return result
}

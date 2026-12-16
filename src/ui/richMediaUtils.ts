import type { light } from './palette'

const BASE64_CHARS = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/'

/** Decode a data:text/...;base64,... URL into UTF-8 text without relying on Node Buffer. */
export function decodeDataUrlText(dataUrl: string): string | undefined {
  const comma = dataUrl.indexOf(',')
  if (comma < 0) return undefined
  const header = dataUrl.slice(0, comma).toLowerCase()
  const payload = dataUrl.slice(comma + 1)
  if (!header.includes(';base64')) {
    try {
      return decodeURIComponent(payload)
    } catch {
      return payload
    }
  }
  const clean = payload.replace(/[^A-Za-z0-9+/=]/g, '')
  const bytes: number[] = []
  for (let i = 0; i < clean.length; i += 4) {
    const a = BASE64_CHARS.indexOf(clean[i]!)
    const b = BASE64_CHARS.indexOf(clean[i + 1]!)
    const c = clean[i + 2] === '=' ? -1 : BASE64_CHARS.indexOf(clean[i + 2]!)
    const d = clean[i + 3] === '=' ? -1 : BASE64_CHARS.indexOf(clean[i + 3]!)
    if (a < 0 || b < 0) break
    bytes.push((a << 2) | (b >> 4))
    if (c >= 0) bytes.push(((b & 15) << 4) | (c >> 2))
    if (d >= 0) bytes.push(((c & 3) << 6) | d)
  }
  const u8 = new Uint8Array(bytes)
  if (typeof TextDecoder !== 'undefined') {
    return new TextDecoder('utf-8', { fatal: false }).decode(u8)
  }
  let out = ''
  for (let i = 0; i < u8.length; i++) out += String.fromCharCode(u8[i]!)
  try {
    return decodeURIComponent(escape(out))
  } catch {
    return out
  }
}

/** Build theme CSS + Kivio sendPrompt / auto-height bridge injected into sandboxed HTML cards. */
export function buildThemedHtml(rawHtml: string, c: typeof light, dark: boolean, inline: boolean): string {
  const charts = dark
    ? ['#2dd4bf', '#fbbf24', '#c084fc', '#fb7185', '#a3e635']
    : ['#0d9488', '#d97706', '#9333ea', '#e11d48', '#65a30d']
  const vars = [
    `--background:${c.card}`,
    `--foreground:${c.text}`,
    `--card:${c.surface}`,
    `--card-foreground:${c.text}`,
    `--popover:${c.elevated}`,
    `--popover-foreground:${c.text}`,
    `--muted:${c.surface}`,
    `--muted-foreground:${c.muted}`,
    `--secondary:${c.surface}`,
    `--secondary-foreground:${c.text}`,
    `--border:${c.border}`,
    `--input:${c.strong}`,
    `--ring:${c.accent}`,
    `--primary:${c.accent}`,
    `--primary-foreground:${c.onProminent}`,
    `--accent:${c.accent}`,
    `--accent-foreground:${c.onProminent}`,
    `--destructive:${c.danger}`,
    `--destructive-foreground:#ffffff`,
    `--warning:${c.warning}`,
    `--warning-foreground:${dark ? '#fbbf24' : '#92400e'}`,
    `--success:${c.success}`,
    `--success-foreground:${dark ? '#34d399' : '#047857'}`,
    `--info:${c.sky}`,
    `--info-foreground:${dark ? '#60a5fa' : '#1d4ed8'}`,
    `--code-background:${c.surface}`,
    `--code-foreground:${c.text}`,
    `--chart-1:${c.accent}`,
    `--chart-2:${charts[0]}`,
    `--chart-3:${charts[1]}`,
    `--chart-4:${charts[2]}`,
    `--chart-5:${charts[3]}`,
    `--chart-6:${charts[4]}`,
    `--radius:0.625rem`,
    `--font-sans:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif`,
    `--font-mono:ui-monospace,Menlo,Consolas,monospace`,
  ].join(';')
  const themeStyle = `<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1"><style id="kivio-mobile-theme">:root{color-scheme:${dark ? 'dark' : 'light'};${vars}}*{box-sizing:border-box}html{margin:0;padding:${inline ? '10px' : '14px'};background:transparent}body{margin:0;background:transparent;color:var(--foreground);font:14px/1.6 var(--font-sans);overflow-wrap:anywhere}img,svg{max-width:100%;height:auto}a{color:var(--accent)}::selection{background:${c.soft}}</style>`
  const bridgeScript = `<script>(function(){function post(m){try{window.ReactNativeWebView&&window.ReactNativeWebView.postMessage(JSON.stringify(m));}catch(e){}}function sendPrompt(text){if(typeof text==='string'&&text.trim())post({type:'kivio_send_prompt',text:text.trim().slice(0,4000)});}function bindBridge(){window.sendPrompt=sendPrompt;window.kivioSendPrompt=sendPrompt;window.kivio=Object.assign(window.kivio||{},{sendPrompt:sendPrompt});}bindBridge();window.addEventListener('message',function(ev){var d=ev&&ev.data;if(!d||typeof d!=='object')return;if(d.kivioHtmlPreview==='prompt'&&typeof d.value==='string')sendPrompt(d.value);else if(d.kivioHtmlPreview==='open'&&typeof d.value==='string'&&/^https:\\/\\//i.test(d.value))post({type:'kivio_open_url',url:d.value});});var last=-1,lastVh=-1,lastD=0,frozen=false;function measure(){var root=document.documentElement;if(!document.body||frozen)return;var height=root.getBoundingClientRect().height;if(root.scrollHeight>root.clientHeight)height=Math.max(height,root.scrollHeight);var h=Math.ceil(height),vh=window.innerHeight,d=h-vh;if(d>0&&d===lastD&&vh!==lastVh&&lastVh>=0){frozen=true;root.style.overflowY='auto';post({type:'kivio_height',height:520});return;}lastVh=vh;lastD=d;if(h>20&&Math.abs(h-last)>2){last=h;post({type:'kivio_height',height:h});}}document.addEventListener('DOMContentLoaded',function(){bindBridge();if(window.ResizeObserver){try{var ro=new ResizeObserver(measure);ro.observe(document.documentElement);if(document.body)ro.observe(document.body);}catch(e){}}measure();});window.addEventListener('load',function(){bindBridge();measure();setTimeout(measure,160);});document.addEventListener('click',function(ev){var a=ev.target&&ev.target.closest?ev.target.closest('a[href]'):null;if(a&&/^https?:\\/\\//i.test(a.getAttribute('href')||'')){ev.preventDefault();post({type:'kivio_open_url',url:a.href});}},true);setTimeout(measure,60);})();</script>`

  if (/<head(?:\s[^>]*)?>/i.test(rawHtml)) {
    return rawHtml.replace(/<head(\s[^>]*)?>/i, (_, attrs = '') => `<head${attrs}>${themeStyle}${bridgeScript}`)
  }
  if (/<html(?:\s[^>]*)?>/i.test(rawHtml)) {
    return rawHtml.replace(
      /<html(\s[^>]*)?>/i,
      (_, attrs = '') => `<html${attrs}><head>${themeStyle}${bridgeScript}</head>`,
    )
  }
  return `<!doctype html><html><head>${themeStyle}${bridgeScript}</head><body>${rawHtml}</body></html>`
}

export function isImageName(name: string, mimeType?: string): boolean {
  const mime = mimeType?.trim().toLowerCase()
  return (
    mime === 'image' ||
    Boolean(mime && mime.startsWith('image/')) ||
    /\.(?:png|jpe?g|webp|gif|heic)$/i.test(name)
  )
}

export function isTextDataUrl(dataUrl: string, fileName?: string): boolean {
  const comma = dataUrl.indexOf(',')
  const header = (comma >= 0 ? dataUrl.slice(0, comma) : dataUrl).toLowerCase()
  if (
    header.startsWith('data:text/') ||
    header.startsWith('data:application/json') ||
    header.startsWith('data:application/xml') ||
    header.startsWith('data:application/javascript') ||
    header.startsWith('data:application/x-javascript') ||
    header.startsWith('data:application/typescript') ||
    header.startsWith('data:application/x-yaml') ||
    header.startsWith('data:application/yaml') ||
    header.startsWith('data:application/toml') ||
    header.startsWith('data:image/svg+xml')
  ) {
    return true
  }
  if (header.startsWith('data:application/octet-stream') && fileName) {
    return /\.(?:md|markdown|mdx|txt|json|jsonl|ya?ml|toml|csv|tsv|xml|html?|css|scss|js|jsx|ts|tsx|mjs|cjs|py|rs|go|java|kt|swift|c|h|cpp|hpp|sh|bash|zsh|sql|log|ini|conf|env)$/i.test(
      fileName,
    )
  }
  return false
}

export function formatTokenCount(n?: number): string {
  if (n == null || !Number.isFinite(n) || n < 0) return '0'
  if (n >= 1_000_000) return `${(n / 1_000_000).toFixed(n >= 10_000_000 ? 0 : 1)}M`
  if (n >= 1_000) return `${(n / 1_000).toFixed(n >= 100_000 ? 0 : 1)}K`
  return String(Math.round(n))
}

export type GoalTone = 'success' | 'danger' | 'warning' | 'accent' | 'muted'

export function goalStatusInfo(
  status: string,
  t: (zh: string, en: string) => string,
): { label: string; tone: GoalTone } {
  switch (status.trim().toLowerCase()) {
    case 'completed':
      return { label: t('已完成', 'Completed'), tone: 'success' }
    case 'verifying':
      return { label: t('验证中', 'Verifying'), tone: 'accent' }
    case 'active':
      return { label: t('进行中', 'Active'), tone: 'accent' }
    case 'waiting':
      return { label: t('等待输入', 'Waiting'), tone: 'warning' }
    case 'paused':
      return { label: t('已暂停', 'Paused'), tone: 'warning' }
    case 'blocked':
      return { label: t('已受阻', 'Blocked'), tone: 'danger' }
    case 'cancelled':
      return { label: t('已取消', 'Cancelled'), tone: 'muted' }
    default:
      return { label: status, tone: 'muted' }
  }
}

/** Byte-budgeted LRU cache for rich media (HTML cards & base64 images) with prefix purge on logout/revocation. */
export class MediaLruCache {
  private entries = new Map<string, { value: string; bytes: number }>()
  private totalBytes = 0

  constructor(
    private readonly maxEntries = 32,
    private readonly maxBytes = 16 * 1024 * 1024,
    private readonly maxItemBytes = 4 * 1024 * 1024,
  ) {}

  get size() {
    return this.entries.size
  }

  get bytes() {
    return this.totalBytes
  }

  get(key: string): string | undefined {
    const hit = this.entries.get(key)
    if (!hit) return undefined
    this.entries.delete(key)
    this.entries.set(key, hit)
    return hit.value
  }

  set(key: string, value: string): boolean {
    const bytes = value.length * 2
    if (bytes > this.maxItemBytes) return false
    const prev = this.entries.get(key)
    if (prev) {
      this.totalBytes -= prev.bytes
      this.entries.delete(key)
    }
    this.entries.set(key, { value, bytes })
    this.totalBytes += bytes
    while (this.entries.size > this.maxEntries || this.totalBytes > this.maxBytes) {
      const oldestKey = this.entries.keys().next().value
      if (oldestKey === undefined) break
      const oldest = this.entries.get(oldestKey)
      this.entries.delete(oldestKey)
      if (oldest) this.totalBytes -= oldest.bytes
    }
    return true
  }

  purge(prefix?: string) {
    if (!prefix) {
      this.entries.clear()
      this.totalBytes = 0
      return
    }
    for (const [k, v] of this.entries) {
      if (k.startsWith(prefix)) {
        this.entries.delete(k)
        this.totalBytes -= v.bytes
      }
    }
  }
}

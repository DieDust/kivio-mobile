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
    `--success:${c.success}`,
    `--info:${c.sky}`,
    `--code-background:${c.surface}`,
    `--code-foreground:${c.text}`,
    `--radius:0.75rem`,
    `--font-sans:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif`,
    `--font-mono:ui-monospace,Menlo,Consolas,monospace`,
  ].join(';')
  const themeStyle = `<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1"><style id="kivio-mobile-theme">:root{color-scheme:${dark ? 'dark' : 'light'};${vars}}*{box-sizing:border-box}html{margin:0;padding:${inline ? '10px' : '14px'};background:transparent}body{margin:0;background:transparent;color:var(--foreground);font:14px/1.6 var(--font-sans);overflow-wrap:anywhere}img,svg{max-width:100%;height:auto}a{color:var(--accent)}</style>`
  const bridgeScript = `<script>(function(){function post(m){try{window.ReactNativeWebView&&window.ReactNativeWebView.postMessage(JSON.stringify(m));}catch(e){}}window.sendPrompt=function(text){if(typeof text==='string'&&text.trim())post({type:'kivio_send_prompt',text:text.trim().slice(0,4000)});};window.kivioSendPrompt=window.sendPrompt;var lastH=0;function measure(){var d=document.documentElement,b=document.body;var h=Math.ceil(Math.max(b?b.scrollHeight:0,d?d.scrollHeight:0));if(h>20&&Math.abs(h-lastH)>2){lastH=h;post({type:'kivio_height',height:h});}}window.addEventListener('load',function(){measure();setTimeout(measure,160);});if(window.ResizeObserver){try{var ro=new ResizeObserver(measure);ro.observe(document.documentElement);if(document.body)ro.observe(document.body);}catch(e){}}document.addEventListener('click',function(ev){var a=ev.target&&ev.target.closest?ev.target.closest('a[href]'):null;if(a&&/^https?:\\/\\//i.test(a.getAttribute('href')||'')){ev.preventDefault();post({type:'kivio_open_url',url:a.href});}});setTimeout(measure,60);})();</script>`

  if (/<head[\s>]/i.test(rawHtml)) {
    return rawHtml.replace(/<head([^>]*)>/i, `<head$1>${themeStyle}${bridgeScript}`)
  }
  if (/<html[\s>]/i.test(rawHtml)) {
    return rawHtml.replace(/<html([^>]*)>/i, `<html$1><head>${themeStyle}${bridgeScript}</head>`)
  }
  return `<!doctype html><html><head>${themeStyle}${bridgeScript}</head><body>${rawHtml}</body></html>`
}

export function isImageName(name: string, mimeType?: string): boolean {
  return (
    Boolean(mimeType && mimeType.toLowerCase().startsWith('image/')) ||
    /\.(?:png|jpe?g|webp|gif|heic)$/i.test(name)
  )
}

export function formatTokenCount(n?: number): string {
  if (n == null || !Number.isFinite(n) || n < 0) return '0'
  if (n >= 1_000_000) return `${(n / 1_000_000).toFixed(n >= 10_000_000 ? 0 : 1)}M`
  if (n >= 1_000) return `${(n / 1_000).toFixed(n >= 100_000 ? 0 : 1)}K`
  return String(Math.round(n))
}

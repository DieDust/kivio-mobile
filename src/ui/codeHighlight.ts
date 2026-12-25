export type CodeTokenKind = 'plain' | 'comment' | 'string' | 'keyword' | 'literal' | 'type' | 'number'

export type CodeToken = { kind: CodeTokenKind; text: string }

const LANGUAGE_LABELS: Record<string, string> = {
  ts: 'TypeScript',
  tsx: 'TSX',
  js: 'JavaScript',
  jsx: 'JSX',
  mjs: 'JavaScript',
  cjs: 'JavaScript',
  py: 'Python',
  python: 'Python',
  rs: 'Rust',
  rust: 'Rust',
  go: 'Go',
  swift: 'Swift',
  kt: 'Kotlin',
  kotlin: 'Kotlin',
  java: 'Java',
  c: 'C',
  cc: 'C++',
  cpp: 'C++',
  cxx: 'C++',
  cs: 'C#',
  csharp: 'C#',
  sh: 'Shell',
  bash: 'Shell',
  zsh: 'Shell',
  shell: 'Shell',
  json: 'JSON',
  yaml: 'YAML',
  yml: 'YAML',
  toml: 'TOML',
  xml: 'XML',
  html: 'HTML',
  svg: 'SVG',
  css: 'CSS',
  scss: 'SCSS',
  sql: 'SQL',
  md: 'Markdown',
  markdown: 'Markdown',
  mermaid: 'Mermaid',
  diff: 'Diff',
  graphql: 'GraphQL',
  rb: 'Ruby',
  php: 'PHP',
}

export function formatCodeLanguage(raw?: string): string {
  if (!raw) return 'code'
  const trimmed = raw.trim()
  if (!trimmed) return 'code'
  const key = trimmed.toLowerCase()
  return LANGUAGE_LABELS[key] || trimmed
}

const KEYWORDS = new Set([
  'as',
  'async',
  'await',
  'break',
  'case',
  'catch',
  'class',
  'const',
  'continue',
  'def',
  'default',
  'defer',
  'do',
  'elif',
  'else',
  'enum',
  'export',
  'extends',
  'finally',
  'fn',
  'for',
  'from',
  'func',
  'function',
  'go',
  'guard',
  'if',
  'impl',
  'import',
  'in',
  'interface',
  'is',
  'let',
  'loop',
  'match',
  'mod',
  'mut',
  'new',
  'package',
  'private',
  'protected',
  'pub',
  'public',
  'raise',
  'readonly',
  'return',
  'select',
  'self',
  'static',
  'struct',
  'super',
  'switch',
  'this',
  'throw',
  'trait',
  'try',
  'type',
  'typeof',
  'use',
  'val',
  'var',
  'void',
  'where',
  'while',
  'with',
  'yield',
  'SELECT',
  'FROM',
  'WHERE',
  'INSERT',
  'INTO',
  'UPDATE',
  'DELETE',
  'JOIN',
  'LEFT',
  'INNER',
  'ORDER',
  'GROUP',
  'BY',
  'LIMIT',
  'CREATE',
  'TABLE',
])

const LITERALS = new Set(['true', 'false', 'null', 'undefined', 'nil', 'None', 'True', 'False', 'NaN'])

const HASH_COMMENT_LANGS = new Set(['py', 'python', 'sh', 'bash', 'zsh', 'shell', 'yaml', 'yml', 'toml', 'rb'])

const MAX_HIGHLIGHT_CHARS = 16000
const HIGHLIGHT_CACHE_LIMIT = 128

const TOKEN_RE_SLASH =
  /(\/\/[^\n]*|\/\*[\s\S]*?\*\/|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*'|`(?:\\.|[^`\\])*`|\b0x[0-9a-fA-F]+\b|\b\d+(?:\.\d+)?\b|\b[A-Za-z_$][A-Za-z0-9_$]*\b)/g

const TOKEN_RE_HASH =
  /(#[^\n]*|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*'|\b0x[0-9a-fA-F]+\b|\b\d+(?:\.\d+)?\b|\b[A-Za-z_$][A-Za-z0-9_$]*\b)/g

// Bounded LRU cache so FlatList cell recycling and revisiting chats never re-tokenize
// already-highlighted code blocks on the JS thread.
const highlightCache = new Map<string, CodeToken[]>()

function readHighlightCache(key: string): CodeToken[] | undefined {
  const hit = highlightCache.get(key)
  if (hit === undefined) return undefined
  highlightCache.delete(key)
  highlightCache.set(key, hit)
  return hit
}

function writeHighlightCache(key: string, tokens: CodeToken[]) {
  if (highlightCache.size >= HIGHLIGHT_CACHE_LIMIT) {
    const oldest = highlightCache.keys().next().value
    if (oldest !== undefined) highlightCache.delete(oldest)
  }
  highlightCache.set(key, tokens)
}

/** Single-pass lightweight code tokenizer (zero external deps, O(N), LRU-cached for 120fps lists). */
export function highlightCode(
  code: string,
  language?: string,
  options?: { cache?: boolean },
): CodeToken[] {
  if (!code || code.length > MAX_HIGHLIGHT_CHARS) return [{ kind: 'plain', text: code }]
  const lang = (language || '').trim().toLowerCase()
  if (lang === 'text' || lang === 'txt' || lang === 'plain') {
    return [{ kind: 'plain', text: code }]
  }
  const useCache = options?.cache !== false
  const useHash = HASH_COMMENT_LANGS.has(lang)
  const cacheKey = `${useHash ? 'h' : 's'}\u0000${code}`
  if (useCache) {
    const cached = readHighlightCache(cacheKey)
    if (cached) return cached
  }

  const re = useHash ? TOKEN_RE_HASH : TOKEN_RE_SLASH
  re.lastIndex = 0
  const tokens: CodeToken[] = []
  let last = 0
  let m: RegExpExecArray | null
  while ((m = re.exec(code)) !== null) {
    if (m.index > last) {
      const gap = code.slice(last, m.index)
      const prev = tokens[tokens.length - 1]
      if (prev && prev.kind === 'plain') prev.text += gap
      else tokens.push({ kind: 'plain', text: gap })
    }
    const word = m[0]
    const c0 = word.charCodeAt(0)
    let kind: CodeTokenKind = 'plain'
    if (c0 === 47 || c0 === 35) {
      // '/' (// or /*) or '#'
      kind = 'comment'
    } else if (c0 === 34 || c0 === 39 || c0 === 96) {
      // '"', "'", or '`'
      kind = 'string'
    } else if (c0 >= 48 && c0 <= 57) {
      // '0'-'9'
      kind = 'number'
    } else if (KEYWORDS.has(word)) {
      kind = 'keyword'
    } else if (LITERALS.has(word)) {
      kind = 'literal'
    } else if (word.length >= 2 && c0 >= 65 && c0 <= 90 && !word.includes('$')) {
      // PascalCase / SCREAMING_CASE type identifiers (TOKEN_RE already guarantees [A-Za-z0-9_$])
      kind = 'type'
    }
    const prev = tokens[tokens.length - 1]
    if (prev && prev.kind === kind) prev.text += word
    else tokens.push({ kind, text: word })
    last = m.index + word.length
  }
  if (last < code.length) {
    const rest = code.slice(last)
    const prev = tokens[tokens.length - 1]
    if (prev && prev.kind === 'plain') prev.text += rest
    else tokens.push({ kind: 'plain', text: rest })
  }
  if (useCache) {
    writeHighlightCache(cacheKey, tokens)
  }
  return tokens
}

const DARK_SYNTAX_COLORS: Readonly<Record<CodeTokenKind, string | undefined>> = Object.freeze({
  plain: undefined,
  comment: '#8b91a1',
  string: '#6fdca3',
  keyword: '#7cb2ff',
  literal: '#f5b856',
  type: '#c69bff',
  number: '#ff9f6e',
})

const LIGHT_SYNTAX_COLORS: Readonly<Record<CodeTokenKind, string | undefined>> = Object.freeze({
  plain: undefined,
  comment: '#787d8a',
  string: '#0b7a53',
  keyword: '#1d4ed8',
  literal: '#b45309',
  type: '#6d28d9',
  number: '#c2410c',
})

const DARK_SYNTAX_STYLES: Readonly<Record<CodeTokenKind, { readonly color: string } | undefined>> = Object.freeze({
  plain: undefined,
  comment: Object.freeze({ color: '#8b91a1' }),
  string: Object.freeze({ color: '#6fdca3' }),
  keyword: Object.freeze({ color: '#7cb2ff' }),
  literal: Object.freeze({ color: '#f5b856' }),
  type: Object.freeze({ color: '#c69bff' }),
  number: Object.freeze({ color: '#ff9f6e' }),
})

const LIGHT_SYNTAX_STYLES: Readonly<Record<CodeTokenKind, { readonly color: string } | undefined>> = Object.freeze({
  plain: undefined,
  comment: Object.freeze({ color: '#787d8a' }),
  string: Object.freeze({ color: '#0b7a53' }),
  keyword: Object.freeze({ color: '#1d4ed8' }),
  literal: Object.freeze({ color: '#b45309' }),
  type: Object.freeze({ color: '#6d28d9' }),
  number: Object.freeze({ color: '#c2410c' }),
})

export function syntaxColors(dark: boolean): Record<CodeTokenKind, string | undefined> {
  return dark ? DARK_SYNTAX_COLORS : LIGHT_SYNTAX_COLORS
}

export function syntaxTokenStyles(dark: boolean): Readonly<Record<CodeTokenKind, { readonly color: string } | undefined>> {
  return dark ? DARK_SYNTAX_STYLES : LIGHT_SYNTAX_STYLES
}

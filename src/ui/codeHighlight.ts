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
  const key = raw.trim().toLowerCase()
  return LANGUAGE_LABELS[key] || raw.trim()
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

const TOKEN_RE_SLASH =
  /(\/\/[^\n]*|\/\*[\s\S]*?\*\/|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*'|`(?:\\.|[^`\\])*`|\b0x[0-9a-fA-F]+\b|\b\d+(?:\.\d+)?\b|\b[A-Za-z_$][A-Za-z0-9_$]*\b)/g

const TOKEN_RE_HASH =
  /(#[^\n]*|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*'|\b0x[0-9a-fA-F]+\b|\b\d+(?:\.\d+)?\b|\b[A-Za-z_$][A-Za-z0-9_$]*\b)/g

/** Single-pass lightweight code tokenizer (zero external deps, O(N), safe for 60fps mobile lists). */
export function highlightCode(code: string, language?: string): CodeToken[] {
  if (!code || code.length > MAX_HIGHLIGHT_CHARS) return [{ kind: 'plain', text: code }]
  const lang = (language || '').trim().toLowerCase()
  if (lang === 'text' || lang === 'txt' || lang === 'plain') {
    return [{ kind: 'plain', text: code }]
  }
  const re = HASH_COMMENT_LANGS.has(lang) ? TOKEN_RE_HASH : TOKEN_RE_SLASH
  re.lastIndex = 0
  const tokens: CodeToken[] = []
  let last = 0
  let m: RegExpExecArray | null
  while ((m = re.exec(code)) !== null) {
    if (m.index > last) {
      tokens.push({ kind: 'plain', text: code.slice(last, m.index) })
    }
    const word = m[0]
    let kind: CodeTokenKind = 'plain'
    if (word.startsWith('//') || word.startsWith('/*') || word.startsWith('#')) {
      kind = 'comment'
    } else if (word.startsWith('"') || word.startsWith("'") || word.startsWith('`')) {
      kind = 'string'
    } else if (/^\d/.test(word)) {
      kind = 'number'
    } else if (KEYWORDS.has(word)) {
      kind = 'keyword'
    } else if (LITERALS.has(word)) {
      kind = 'literal'
    } else if (/^[A-Z][A-Za-z0-9_]*$/.test(word) && word.length >= 2) {
      kind = 'type'
    }
    const prev = tokens.at(-1)
    if (prev && prev.kind === kind) prev.text += word
    else tokens.push({ kind, text: word })
    last = m.index + word.length
  }
  if (last < code.length) {
    const rest = code.slice(last)
    const prev = tokens.at(-1)
    if (prev && prev.kind === 'plain') prev.text += rest
    else tokens.push({ kind: 'plain', text: rest })
  }
  return tokens
}

export function syntaxColors(dark: boolean): Record<CodeTokenKind, string | undefined> {
  return dark
    ? {
        plain: undefined,
        comment: '#8b91a1',
        string: '#6fdca3',
        keyword: '#7cb2ff',
        literal: '#f5b856',
        type: '#c69bff',
        number: '#ff9f6e',
      }
    : {
        plain: undefined,
        comment: '#787d8a',
        string: '#0b7a53',
        keyword: '#1d4ed8',
        literal: '#b45309',
        type: '#6d28d9',
        number: '#c2410c',
      }
}

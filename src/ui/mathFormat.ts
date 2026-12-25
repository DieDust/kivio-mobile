/**
 * Lightweight, zero-dependency LaTeX -> Unicode mathematical typography renderer.
 * Designed for 120fps native React Native <Text> rendering without spawning per-formula WebViews.
 */

const SUPERSCRIPT_MAP: Record<string, string> = {
  '0': '⁰',
  '1': '¹',
  '2': '²',
  '3': '³',
  '4': '⁴',
  '5': '⁵',
  '6': '⁶',
  '7': '⁷',
  '8': '⁸',
  '9': '⁹',
  '+': '⁺',
  '-': '⁻',
  '=': '⁼',
  '(': '⁽',
  ')': '⁾',
  a: 'ᵃ',
  b: 'ᵇ',
  c: 'ᶜ',
  d: 'ᵈ',
  e: 'ᵉ',
  f: 'ᶠ',
  g: 'ᵍ',
  h: 'ʰ',
  i: 'ⁱ',
  j: 'ʲ',
  k: 'ᵏ',
  l: 'ˡ',
  m: 'ᵐ',
  n: 'ⁿ',
  o: 'ᵒ',
  p: 'ᵖ',
  r: 'ʳ',
  s: 'ˢ',
  t: 'ᵗ',
  u: 'ᵘ',
  v: 'ᵛ',
  w: 'ʷ',
  x: 'ˣ',
  y: 'ʸ',
  z: 'ᶻ',
  A: 'ᴬ',
  B: 'ᴮ',
  D: 'ᴰ',
  E: 'ᴱ',
  G: 'ᴳ',
  H: 'ᴴ',
  I: 'ᴵ',
  J: 'ᴶ',
  K: 'ᴷ',
  L: 'ᴸ',
  M: 'ᴹ',
  N: 'ᴺ',
  O: 'ᴼ',
  P: 'ᴾ',
  R: 'ᴿ',
  T: 'ᵀ',
  U: 'ᵁ',
  V: 'ⱽ',
  W: 'ᵂ',
}

const SUBSCRIPT_MAP: Record<string, string> = {
  '0': '₀',
  '1': '₁',
  '2': '₂',
  '3': '₃',
  '4': '₄',
  '5': '₅',
  '6': '₆',
  '7': '₇',
  '8': '₈',
  '9': '₉',
  '+': '₊',
  '-': '₋',
  '=': '₌',
  '(': '₍',
  ')': '₎',
  a: 'ₐ',
  e: 'ₑ',
  h: 'ₕ',
  i: 'ᵢ',
  j: 'ⱼ',
  k: 'ₖ',
  l: 'ₗ',
  m: 'ₘ',
  n: 'ₙ',
  o: 'ₒ',
  p: 'ₚ',
  r: 'ᵣ',
  s: 'ₛ',
  t: 'ₜ',
  u: 'ᵤ',
  v: 'ᵥ',
  x: 'ₓ',
}

const BLACKBOARD_MAP: Record<string, string> = {
  C: 'ℂ',
  H: 'ℍ',
  N: 'ℕ',
  P: 'ℙ',
  Q: 'ℚ',
  R: 'ℝ',
  Z: 'ℤ',
}

const SYMBOL_MAP: Record<string, string> = {
  // Greek lowercase
  alpha: 'α',
  beta: 'β',
  gamma: 'γ',
  delta: 'δ',
  epsilon: 'ϵ',
  varepsilon: 'ε',
  zeta: 'ζ',
  eta: 'η',
  theta: 'θ',
  vartheta: 'ϑ',
  iota: 'ι',
  kappa: 'κ',
  lambda: 'λ',
  mu: 'μ',
  nu: 'ν',
  xi: 'ξ',
  pi: 'π',
  varpi: 'ϖ',
  rho: 'ρ',
  varrho: 'ϱ',
  sigma: 'σ',
  varsigma: 'ς',
  tau: 'τ',
  upsilon: 'υ',
  phi: 'ϕ',
  varphi: 'φ',
  chi: 'χ',
  psi: 'ψ',
  omega: 'ω',
  // Greek uppercase
  Gamma: 'Γ',
  Delta: 'Δ',
  Theta: 'Θ',
  Lambda: 'Λ',
  Xi: 'Ξ',
  Pi: 'Π',
  Sigma: 'Σ',
  Upsilon: 'Υ',
  Phi: 'Φ',
  Psi: 'Ψ',
  Omega: 'Ω',
  // Operators & relations
  times: '×',
  div: '÷',
  pm: '±',
  mp: '∓',
  cdot: '·',
  cdots: '⋯',
  ldots: '…',
  dots: '…',
  vdots: '⋮',
  ddots: '⋱',
  leq: '≤',
  le: '≤',
  geq: '≥',
  ge: '≥',
  neq: '≠',
  ne: '≠',
  approx: '≈',
  equiv: '≡',
  sim: '∼',
  simeq: '≃',
  cong: '≅',
  propto: '∝',
  ll: '≪',
  gg: '≫',
  infty: '∞',
  partial: '∂',
  nabla: '∇',
  sum: '∑',
  prod: '∏',
  coprod: '∐',
  int: '∫',
  iint: '∬',
  iiint: '∭',
  oint: '∮',
  // Arrows
  to: '→',
  rightarrow: '→',
  longrightarrow: '⟶',
  leftarrow: '←',
  longleftarrow: '⟵',
  leftrightarrow: '↔',
  longleftrightarrow: '⟷',
  Rightarrow: '⇒',
  implies: '⇒',
  Leftarrow: '⇐',
  Leftrightarrow: '⇔',
  iff: '⇔',
  mapsto: '↦',
  uparrow: '↑',
  downarrow: '↓',
  // Sets & logic
  in: '∈',
  notin: '∉',
  ni: '∋',
  subset: '⊂',
  subseteq: '⊆',
  supset: '⊃',
  supseteq: '⊇',
  cup: '∪',
  cap: '∩',
  bigcup: '⋃',
  bigcap: '⋂',
  emptyset: '∅',
  varnothing: '∅',
  forall: '∀',
  exists: '∃',
  nexists: '∄',
  neg: '¬',
  lnot: '¬',
  land: '∧',
  wedge: '∧',
  lor: '∨',
  vee: '∨',
  top: '⊤',
  bot: '⊥',
  therefore: '∴',
  because: '∵',
  // Geometry & misc
  angle: '∠',
  perp: '⊥',
  parallel: '∥',
  triangle: '△',
  circ: '∘',
  degree: '°',
  star: '⋆',
  bullet: '•',
  oplus: '⊕',
  otimes: '⊗',
  odot: '⊙',
  dagger: '†',
  ddagger: '‡',
  ell: 'ℓ',
  hbar: 'ℏ',
  Re: 'ℜ',
  Im: 'ℑ',
  aleph: 'ℵ',
  wp: '℘',
  prime: '′',
  langle: '⟨',
  rangle: '⟩',
  lfloor: '⌊',
  rfloor: '⌋',
  lceil: '⌈',
  rceil: '⌉',
  lvert: '|',
  rvert: '|',
  lVert: '‖',
  rVert: '‖',
  mid: '∣',
  setminus: '∖',
  // Functions
  sin: 'sin',
  cos: 'cos',
  tan: 'tan',
  cot: 'cot',
  sec: 'sec',
  csc: 'csc',
  arcsin: 'arcsin',
  arccos: 'arccos',
  arctan: 'arctan',
  sinh: 'sinh',
  cosh: 'cosh',
  tanh: 'tanh',
  log: 'log',
  ln: 'ln',
  exp: 'exp',
  lim: 'lim',
  limsup: 'lim sup',
  liminf: 'lim inf',
  max: 'max',
  min: 'min',
  sup: 'sup',
  inf: 'inf',
  arg: 'arg',
  det: 'det',
  dim: 'dim',
  gcd: 'gcd',
  ker: 'ker',
  Pr: 'Pr',
  mod: 'mod',
  pmod: 'mod',
}

const VULGAR_FRACTIONS: Record<string, string> = {
  '1/2': '½',
  '1/3': '⅓',
  '2/3': '⅔',
  '1/4': '¼',
  '3/4': '¾',
  '1/5': '⅕',
  '2/5': '⅖',
  '3/5': '⅗',
  '4/5': '⅘',
  '1/6': '⅙',
  '5/6': '⅚',
  '1/8': '⅛',
  '3/8': '⅜',
  '5/8': '⅝',
  '7/8': '⅞',
}

const TEXT_WRAPPERS = new Set([
  'text',
  'textrm',
  'textbf',
  'textit',
  'texttt',
  'mathrm',
  'mathbf',
  'mathit',
  'mathsf',
  'mathtt',
  'mathcal',
  'mathfrak',
  'boldsymbol',
  'bm',
  'operatorname',
  'boxed',
])

const STRIP_MACROS = new Set([
  'left',
  'right',
  'big',
  'Big',
  'bigg',
  'Bigg',
  'bigl',
  'bigr',
  'Bigl',
  'Bigr',
  'biggl',
  'biggr',
  'displaystyle',
  'textstyle',
  'scriptstyle',
  'limits',
  'nolimits',
])

function readBracedArg(src: string, pos: number): { value: string; next: number } | null {
  let i = pos
  while (i < src.length && (src[i] === ' ' || src[i] === '\t')) i++
  if (i >= src.length) return null
  if (src[i] === '{') {
    let depth = 0
    const start = i + 1
    for (let j = i; j < src.length; j++) {
      if (src[j] === '\\' && j + 1 < src.length) {
        j++
        continue
      }
      if (src[j] === '{') depth++
      else if (src[j] === '}') {
        depth--
        if (depth === 0) {
          return { value: src.slice(start, j), next: j + 1 }
        }
      }
    }
    return { value: src.slice(start), next: src.length }
  }
  if (src[i] === '\\') {
    const m = src.slice(i).match(/^\\[A-Za-z]+|^\\./)
    if (m) return { value: m[0], next: i + m[0].length }
  }
  return { value: src[i]!, next: i + 1 }
}

function readBracketArg(src: string, pos: number): { value: string; next: number } | null {
  let i = pos
  while (i < src.length && (src[i] === ' ' || src[i] === '\t')) i++
  if (src[i] !== '[') return null
  const end = src.indexOf(']', i + 1)
  if (end < 0) return null
  return { value: src.slice(i + 1, end), next: end + 1 }
}

function toScript(text: string, table: Record<string, string>): string | null {
  const clean = text.trim()
  if (!clean) return ''
  let out = ''
  for (const ch of clean) {
    if (ch === ' ') continue
    const mapped = table[ch]
    if (!mapped) return null
    out += mapped
  }
  return out
}

function isAtomicTerm(value: string): boolean {
  const trimmed = value.trim()
  return trimmed.length > 0 && trimmed.length <= 4 && !/[\s+\-*/=]/.test(trimmed)
}

function formatMathInner(src: string, display: boolean, depth = 0): string {
  if (!src || depth > 8) return src
  // Strip outer \begin{...} ... \end{...} alignment environments cleanly.
  const cleaned = src
    .replace(/\\begin\{(?:aligned|align\*?|gather\*?|equation\*?|cases|matrix|pmatrix|bmatrix)\}/g, '')
    .replace(/\\end\{(?:aligned|align\*?|gather\*?|equation\*?|cases|matrix|pmatrix|bmatrix)\}/g, '')
  let out = ''
  let i = 0
  while (i < cleaned.length) {
    const ch = cleaned[i]!
    if (ch === '\\') {
      const nextCh = cleaned[i + 1]
      if (!nextCh) break
      if (nextCh === '\\') {
        out += display ? '\n' : '; '
        i += 2
        continue
      }
      if (nextCh === ',' || nextCh === ';' || nextCh === ':' || nextCh === ' ') {
        out += ' '
        i += 2
        continue
      }
      if (nextCh === '!') {
        i += 2
        continue
      }
      if ('{}$%&_#'.includes(nextCh)) {
        out += nextCh
        i += 2
        continue
      }
      if (nextCh === '|') {
        out += '‖'
        i += 2
        continue
      }
      const cmdMatch = cleaned.slice(i + 1).match(/^[A-Za-z]+/)
      if (!cmdMatch) {
        out += nextCh
        i += 2
        continue
      }
      const cmd = cmdMatch[0]
      i += 1 + cmd.length

      if (cmd === 'quad') {
        out += '  '
        continue
      }
      if (cmd === 'qquad') {
        out += '    '
        continue
      }
      if (STRIP_MACROS.has(cmd)) {
        continue
      }
      if (cmd === 'frac' || cmd === 'dfrac' || cmd === 'tfrac') {
        const num = readBracedArg(cleaned, i)
        const den = num ? readBracedArg(cleaned, num.next) : null
        if (num && den) {
          const n = formatMathInner(num.value, false, depth + 1).trim()
          const d = formatMathInner(den.value, false, depth + 1).trim()
          const vulgar = VULGAR_FRACTIONS[`${n}/${d}`]
          if (vulgar) {
            out += vulgar
          } else {
            const left = isAtomicTerm(n) ? n : `(${n})`
            const right = isAtomicTerm(d) ? d : `(${d})`
            out += `${left}/${right}`
          }
          i = den.next
          continue
        }
      }
      if (cmd === 'sqrt') {
        const root = readBracketArg(cleaned, i)
        const arg = readBracedArg(cleaned, root ? root.next : i)
        if (arg) {
          const inner = formatMathInner(arg.value, false, depth + 1).trim()
          const prefix = root ? (toScript(formatMathInner(root.value, false, depth + 1), SUPERSCRIPT_MAP) ?? `${root.value}`) : ''
          out += `${prefix}√${isAtomicTerm(inner) ? inner : `(${inner})`}`
          i = arg.next
          continue
        }
      }
      if (cmd === 'mathbb') {
        const arg = readBracedArg(cleaned, i)
        if (arg) {
          out += Array.from(arg.value.trim(), (c) => BLACKBOARD_MAP[c] ?? c).join('')
          i = arg.next
          continue
        }
      }
      if (cmd === 'hat' || cmd === 'bar' || cmd === 'overline' || cmd === 'vec' || cmd === 'tilde') {
        const arg = readBracedArg(cleaned, i)
        if (arg) {
          const inner = formatMathInner(arg.value, false, depth + 1).trim()
          const comb =
            cmd === 'hat' ? '\u0302' : cmd === 'vec' ? '\u20D7' : cmd === 'tilde' ? '\u0303' : '\u0304'
          out += inner.length === 1 ? `${inner}${comb}` : inner
          i = arg.next
          continue
        }
      }
      if (TEXT_WRAPPERS.has(cmd)) {
        const arg = readBracedArg(cleaned, i)
        if (arg) {
          out += cmd.startsWith('text') ? arg.value : formatMathInner(arg.value, false, depth + 1)
          i = arg.next
          continue
        }
      }
      if (cmd === 'binom' || cmd === 'choose') {
        const top = readBracedArg(cleaned, i)
        const bot = top ? readBracedArg(cleaned, top.next) : null
        if (top && bot) {
          out += `C(${formatMathInner(top.value, false, depth + 1).trim()}, ${formatMathInner(bot.value, false, depth + 1).trim()})`
          i = bot.next
          continue
        }
      }
      if (SYMBOL_MAP[cmd] !== undefined) {
        out += SYMBOL_MAP[cmd]
        continue
      }
      // Unknown macro: keep readable name without backslash
      out += cmd
      continue
    }

    if (ch === '^' || ch === '_') {
      const arg = readBracedArg(cleaned, i + 1)
      if (arg) {
        const formatted = formatMathInner(arg.value, false, depth + 1).trim()
        const mapped = toScript(formatted, ch === '^' ? SUPERSCRIPT_MAP : SUBSCRIPT_MAP)
        if (mapped !== null) {
          out += mapped
        } else {
          out += `${ch}(${formatted})`
        }
        i = arg.next
        continue
      }
    }

    if (ch === '&') {
      out += ' '
      i++
      continue
    }

    if (ch === '{' || ch === '}') {
      i++
      continue
    }

    out += ch
    i++
  }

  return out
    .replace(/[ \t]{2,}/g, ' ')
    .replace(/\s*\n\s*/g, '\n')
    .replace(/ +\)/g, ')')
    .replace(/\( +/g, '(')
    .trim()
}

/**
 * Render LaTeX math into clean Unicode mathematical typography.
 * Suitable for both inline spans (`$...$` / `\(...\)`) and display math cards (`$$...$$` / `\[...\]`).
 */
export function formatLatexMath(tex: string, display = false): string {
  const trimmed = tex.trim()
  if (!trimmed) return ''
  return formatMathInner(trimmed, display)
}

/**
 * Guard against treating currency values like `$5` or `$100 to $200` as inline LaTeX math.
 * Matches strict Pandoc/KaTeX heuristics: no leading/trailing space, non-empty, not pure currency prose.
 */
export function looksLikeInlineDollarMath(inner: string): boolean {
  if (!inner || inner.length > 240) return false
  if (/^\s|\s$/.test(inner)) return false
  if (inner.includes('\n')) return false
  // Pure number / price like `$100`, `$1,200.50`, `$5k` is currency, not math.
  if (/^\d[\d,.]*(?:[kKmMbB%]|万|亿|元|美元)?$/.test(inner)) return false
  // Currency range prose like `5 and ` or `10 to ` between two dollar signs in prose.
  if (/^\d[\d,.]*\s+(?:and|or|to|per|vs\.?|–|-|—|到|至|和|与|或)\s+/i.test(inner)) return false
  // If it contains LaTeX macros, math operators, superscript/subscript, or single math variable/equation -> math!
  if (/[\\^_{}=<>±×÷≤≥≠≈∞]/.test(inner)) return true
  if (/[+\-*/]/.test(inner) && /[A-Za-z]/.test(inner)) return true
  if (/^[A-Za-z](?:['′])?$/.test(inner)) return true
  if (/^[A-Za-z]\([A-Za-z0-9,\s]+\)$/.test(inner)) return true
  return false
}

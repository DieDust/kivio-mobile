import guide from '../../modules/kivio-agent/android/src/main/resources/skill-recipes.json'
import type { PhoneSkill } from '../../modules/kivio-agent'

const has = (rows: object, k: string) => Object.prototype.hasOwnProperty.call(rows, k)
const table: Record<string, string[]> = guide.steps
const forms: Record<string, string[]> = guide.formats
const pairs: Record<string, string[]> = guide.combinations
const row = (k: string) => (k.startsWith(':') ? forms[k.slice(1)] : table[k])

// Keep in sync with SkillRecipes.kt. Order matters for navigation and verification.
export function recipeIdentity(source?: string) {
  if (!source || source.length > 200) return ''
  const steps = source.split('|')
  const last = steps.at(-1)!
  const method = last.startsWith(':') ? steps.slice(0, -1) : steps
  if (!method.length || method.length > 8 || method.some((id) => !has(table, id))) return ''
  if (last.startsWith(':') && (!method.some((id) => guide.broad.includes(id)) || !has(forms, last.slice(1)))) return ''
  return steps.every((v) => guide.independent.includes(v))
    ? guide.independent.filter((v) => steps.includes(v)).join('|')
    : source
}

export function recipeMatches(item: PhoneSkill, source: string) {
  const id = recipeIdentity(source)
  return !!id && [item.from, ...(item.also ?? [])].some((other) => recipeIdentity(other) === id)
}

export function makeRecipe(codes: string[]) {
  const from = recipeIdentity(codes.join('|'))
  if (!from || codes.some((k) => k.includes('|'))) return
  const ordered = from.split('|')
  const labels = ordered.map((code) => row(code)[0])
  const form = ordered.at(-1)!.startsWith(':')
  const pair = has(pairs, from) ? pairs[from] : undefined
  const name =
    pair?.[0] ??
    (labels.length <= 2
      ? labels.join('与')
      : form
        ? labels[0] + ' · ' + labels.at(-1)
        : labels.slice(0, 2).join('与') + '等 ' + labels.length + ' 项')
  const purpose = pair?.[1] ?? ordered.map((v) => row(v)[1]).join('，')
  const starter = pair?.[2] ?? ordered.map((v) => row(v)[3]).join('，')
  return {
    name: name.slice(0, 36),
    brief: purpose.slice(0, 92),
    from,
    starter: starter.slice(0, 239) + '。',
    instructions: ordered.map((v, i) => (ordered.length > 1 ? i + 1 + '. ' : '') + row(v)[2]).join('\n'),
  }
}

export function withFormat(codes: string[], format?: string) {
  return format && has(forms, format) && codes.some((id) => guide.broad.includes(id))
    ? [...codes, ':' + format]
    : codes
}

export const formatNames = Object.keys(forms).sort().join('/')

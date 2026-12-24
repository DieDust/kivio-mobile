import type { PhoneSkill, SkillBook } from '../../modules/kivio-agent'
import { recipeIdentity, recipeMatches, makeRecipe } from './skillRecipes'
import catalog from '../../modules/kivio-agent/android/src/main/resources/phone-skills.json'
import { SkillIssue, skillsForDisplay } from './skillLabels'

export const builtins: PhoneSkill[] = catalog.items
const translated = skillsForDisplay(builtins)
export const builtinSkills = (zh = true) => zh ? builtins : translated
export const presentation = catalog.presentation
export const emptyBook = (scope: string): SkillBook => ({
  scope,
  revision: 0,
  custom: [],
  disabled: [],
  patterns: [],
  remember: true,
  auto: true,
})
export const enabledSkills = (book: SkillBook, zh = true) =>
  [...book.custom, ...builtinSkills(zh)].filter((row) => !book.disabled.includes(row.id))

function key() {
  return Date.now().toString(36) + '-' + Math.random().toString(36).slice(2, 9)
}
export function blankSkill(): PhoneSkill {
  return { id: 'mine-' + key(), name: '', brief: '', instructions: '', starter: '' }
}
export function savedRecipe(book?: SkillBook, codes?: string[]) {
  if (!book?.custom.length || !codes?.length) return
  const origin = codes.join('|')
  return book.custom.find((item) => recipeMatches(item, origin))
}

// Matches MobileSkills.reusable. Only a locally reproducible template may be
// used without a separate model decision to open a private skill.
export function reusableRecipe(book: SkillBook, codes: string[]) {
  if (!book.remember || !book.auto || !codes.length) return
  const draft = makeRecipe(codes)
  if (!draft || new Set(draft.from.split('|')).size < 2) return
  const seen = book.patterns.filter((p) => recipeIdentity(p.key) === draft.from && p.made && p.count >= 2)
  if (seen.length !== 1 || seen[0].review) return
  const rows = book.custom.filter((item) => item.id.startsWith('learn-') && !book.disabled.includes(item.id) &&
    !item.also && recipeIdentity(item.from) === draft.from && item.name === draft.name &&
    item.instructions === draft.instructions && item.starter === draft.starter && item.brief === draft.brief)
  return rows.length === 1 ? rows[0] : undefined
}
export function skillDraft(codes: string[], book?: SkillBook): PhoneSkill | undefined {
  const saved = savedRecipe(book, codes)
  if (saved) return saved
  const recipe = makeRecipe(codes)
  return recipe ? { ...blankSkill(), ...recipe } : undefined
}
export function learned(book: SkillBook, codes: string[], chosen?: string): SkillBook {
  if (!book.remember) return book
  const draft = skillDraft(codes)
  if (!draft) return book
  const id = draft.from!
  const prev = book.patterns.find((item) => recipeIdentity(item.key) === id)
  const count = Math.min(9999, (prev?.count ?? 0) + 1)
  const existing = !!savedRecipe(book, codes)
  const review =
    !existing &&
    !prev?.made &&
    (!!prev?.review ||
      book.custom.some(
        (s) =>
          s.id === chosen ||
          s.name.trim().toLowerCase() === draft.name.toLowerCase() ||
          s.brief.trim().toLowerCase() === draft.brief.toLowerCase() ||
          s.instructions.trim() === draft.instructions ||
          (!!s.from &&
            !(s.from.includes('|:') && id.includes('|:')) &&
            s.from.split('|:')[0] === id.split('|:')[0]),
      ))
  const workflow = new Set(id.split('|')).size >= 2
  const create = workflow && book.auto && count >= 2 && book.custom.length < 24 && !prev?.made && !existing && !review
  const entry = { key: id, name: draft.name, count, made: !!prev?.made || existing || create, review }
  return {
    ...book,
    revision: book.revision + 1,
    patterns: [entry, ...book.patterns.filter((p) => recipeIdentity(p.key) !== id).slice(0, 11)],
    custom: create ? [...book.custom, { ...draft, id: 'learn-' + key(), from: id }] : book.custom,
  }
}

export function skillMarkdown(item: PhoneSkill, zh = true) {
  const title = item.name.trim().replace(/[\r\n]/g, ' ')
  const description = item.brief.trim() || title
  const name = item.id
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '')
    .slice(0, 63)
  return [
    '---',
    'name: ' + name,
    'description: ' + JSON.stringify(description),
    '---',
    '',
    '# ' + title,
    '',
    item.instructions.trim(),
    ...(item.starter ? ['', zh ? '## 示例' : '## Example', '', item.starter.trim()] : []),
  ].join('\n')
}
export function updateSkill(book: SkillBook, item: PhoneSkill): SkillBook {
  if (!item.instructions.trim() || !item.name.trim()) throw new SkillIssue('请填写名称和步骤',"Enter a name and steps.")
  const old = book.custom.find((v) => v.id === item.id)
  if (!old && book.custom.length >= 24) throw new SkillIssue('最多可保留 24 个个人技能',"You can save up to 24 personal skills.")
  if (item.from && book.custom.some((s) => recipeMatches(s, item.from!) && s.id !== item.id))
    throw new SkillIssue('这组步骤已经存为技能',"These steps are already saved.")
  const row = {
    ...item,
    name: item.name.trim(),
    brief: item.brief.trim(),
    instructions: item.instructions.trim(),
    starter: item.starter.trim(),
  }
  return {
    ...book,
    patterns: book.patterns.map((p) => (recipeMatches(row, p.key) ? { ...p, made: true, review: false } : p)),
    custom: old ? book.custom.map((s) => (s.id === row.id ? row : s)) : [row, ...book.custom],
  }
}
export function dropSkill(book: SkillBook, id: string): SkillBook {
  return {
    ...book,
    custom: book.custom.filter((x) => x.id !== id),
    disabled: book.disabled.filter((k) => k !== id),
  }
}
export function toggleSkill(book: SkillBook, id: string): SkillBook {
  return {
    ...book,
    disabled: book.disabled.includes(id) ? book.disabled.filter((k) => k !== id) : [...book.disabled, id],
  }
}

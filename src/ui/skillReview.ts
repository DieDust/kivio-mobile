import type { PhoneSkill, SkillBook } from '../../modules/kivio-agent'
import { SkillIssue } from './skillLabels'
import { builtins, updateSkill } from './phoneSkills'
import { recipeIdentity, recipeMatches } from './skillRecipes'

export type ReviewMode = 'save' | 'refine' | 'tidy'
export type ReviewInput = { mode: ReviewMode; draft?: PhoneSkill; model?: boolean }
export type ReviewHandler = (body: ReviewInput) => Promise<string | undefined>
export type SkillReview = {
  action: 'save' | 'merge' | 'reuse' | 'clean' | 'refine' | 'compare' | 'unavailable'
  via: 'local' | 'model' | 'fallback'
  target?: string
  other?: string
  proposal?: PhoneSkill
}
export type CheckedReview = SkillReview & {
  scope: string
  revision: number
  mode: ReviewMode
  candidate?: PhoneSkill
}

export function trimmedSkill(v: PhoneSkill): PhoneSkill {
  const row = {
    ...v,
    name: v.name.trim(),
    brief: v.brief.trim(),
    starter: v.starter.trim(),
    instructions: v.instructions.trim(),
  }
  if (!row.name || !row.instructions) throw new SkillIssue('请填写名称和步骤',"Enter a name and steps.")
  if (
    row.name.length > 36 ||
    row.brief.length > 92 ||
    row.instructions.length > 1200 ||
    row.starter.length > 240 ||
    [row.name, row.brief, row.instructions, row.starter].some((v) => v.includes('\u0000'))
  )
    throw new SkillIssue('请检查技能长度和内容',"Check the length and content.")
  return row
}

// Also used on iOS installations without the optional native Agent runtime.
// Manual comparisons never mutate the stored skill or claim a model reviewed it.
function localCheck(book: SkillBook, { mode, draft }: ReviewInput): SkillReview {
  if (mode === 'refine') return { action: 'unavailable', via: 'local' }
  const list = draft ? [...book.custom, ...builtins] : book.custom
  const fold = (text: string) => text.trim().toLowerCase().replace(/\s+/g, ' ')
  let similar: SkillReview | undefined
  for (const [i, a] of list.entries()) {
    for (const b of draft ? [draft] : list.slice(i + 1)) {
      if (a.id === b.id) continue
      if (
        (!draft || book.custom.some((s) => s.id === b.id)) &&
        book.disabled.includes(a.id) !== book.disabled.includes(b.id)
      )
        continue
      const shared = !!b.from && recipeMatches(a, b.from)
      if (!shared && a.from && b.from && recipeIdentity(a.from) !== recipeIdentity(b.from)) continue
      if (a.brief.trim() && b.brief.trim() ? fold(a.brief) !== fold(b.brief) : fold(a.name) !== fold(b.name))
        continue
      if (a.instructions.trim() === b.instructions.trim()) {
        if (draft) return { action: 'reuse', target: a.id, via: 'local' }
        return { action: 'merge', target: a.id, proposal: a, other: b.id, via: 'local' }
      }
      if (!builtins.includes(a))
        similar ??= { action: 'compare', target: a.id, other: draft ? undefined : b.id, via: 'local' }
    }
  }
  return similar ?? { action: draft ? 'save' : 'clean', via: 'local' }
}

export async function inspectSkills(
  book: SkillBook,
  data: ReviewInput,
  review?: ReviewHandler,
): Promise<CheckedReview> {
  const input: ReviewInput = {
    mode: data.mode,
    model: data.model,
    draft: data.draft ? trimmedSkill(data.draft) : undefined,
  }
  if ((input.mode === 'tidy') !== !input.draft) throw new SkillIssue('请重新打开技能',"Reopen the skill.")
  const reply = await review?.(input)
  const result: SkillReview = reply ? JSON.parse(reply) : localCheck(book, input)
  if (
    !result ||
    !['save', 'merge', 'reuse', 'clean', 'refine', 'compare', 'unavailable'].includes(result.action)
  )
    throw new SkillIssue('暂时无法检查技能，请稍后重试',"Can’t check skills right now. Try again later.")
  const known = (id?: string) => book.custom.find((s) => s.id === id)
  if (result.other && (input.mode !== 'tidy' || result.other === result.target || !known(result.other)))
    throw new SkillIssue('请重新检查技能',"Check the skill again.")
  if (result.action === 'reuse' && ![...book.custom, ...builtins].some((s) => s.id === result.target))
    throw new SkillIssue('技能已变化',"Skill changed.")
  if (
    (result.action === 'merge' || result.action === 'compare') &&
    (!known(result.target) || result.target === input.draft?.id || (input.mode === 'tidy' && !result.other))
  )
    throw new SkillIssue('请重新对比技能',"Compare the skills again.")
  if (
    result.action === 'refine' &&
    (input.mode !== 'refine' || !result.proposal || result.proposal.id !== input.draft?.id)
  )
    throw new SkillIssue('请重新检查技能',"Check the skill again.")
  if (result.action === 'merge' && (!result.proposal || result.proposal.id !== result.target))
    throw new SkillIssue('请重新检查合并',"Review the merge again.")
  if (result.proposal) result.proposal = trimmedSkill(result.proposal)
  return { ...result, scope: book.scope, revision: book.revision, mode: input.mode, candidate: input.draft }
}

// The only multi-row write. A preview cannot be applied to a different
// project, an edited book, a bundled skill or a user who disabled the source.
export function applyReview(book: SkillBook, view: CheckedReview): SkillBook {
  if (book.scope !== view.scope || book.revision !== view.revision) throw new SkillIssue('技能已变化，请重新检查',"Skill changed. Review it again.")
  if (view.action === 'save' && view.candidate) return updateSkill(book, view.candidate)
  const target = book.custom.find((s) => s.id === view.target)
  if (view.action !== 'merge' || !view.proposal || !target || view.proposal.id !== target.id)
    throw new SkillIssue('无法合并',"Can’t merge.")
  const from = view.mode === 'tidy' ? book.custom.find((s) => s.id === view.other) : view.candidate
  if (!from || from.id === target.id) throw new SkillIssue('请重新检查技能',"Check the skill again.")
  const remove = book.custom.some((s) => s.id === from.id)
  if (remove && book.disabled.includes(from.id) !== book.disabled.includes(target.id))
    throw new SkillIssue('启用状态不同，请分别保留',"These skills have different on/off settings. Keep them separate.")
  const routes = [
    ...new Set(
      [target.from, ...(target.also ?? []), from.from, ...(from.also ?? [])].filter(
        (x): x is string => !!x && !!recipeIdentity(x),
      ),
    ),
  ]
  const item = { ...view.proposal, id: target.id, from: routes[0], also: routes.slice(1) }
  const base = remove
    ? {
        ...book,
        custom: book.custom.filter((s) => s.id !== from.id),
        disabled: book.disabled.filter((id) => id !== from.id),
      }
    : book
  return updateSkill(base, item)
}

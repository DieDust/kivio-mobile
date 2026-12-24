import type { PhoneSkill } from '../../modules/kivio-agent'
import type { ShortcutBinding } from './appleShortcut'
import { appleReply } from './appleTask'

// A decisions-only endpoint can choose among ready-made options. It cannot
// generate arguments for an action, approve it, or override the active thread.
export function deviceChoices(skills: PhoneSkill[], shortcuts: ShortcutBinding[]) {
  const rows = [
    {value: 'plan', description: 'Normal answer, prior context, unclear, multiple steps or any action that needs arguments.'},
    {value: 'project', description: 'Explicitly request work in a paired computer project. Show a draft.'},
  ]
  const add = (value: string, label: string) => {
    const description = [...label.replace(/[\u0000-\u001f\u007f-\u009f]/g, ' ').trim()].slice(0, 128).join('')
    if (!description || rows.length >= 32) return
    // The native bridge has an 8 KiB system limit. Never split a UTF-8 scalar.
    const candidate = {value, description}
    const bytes = encodeURIComponent(JSON.stringify([...rows, candidate])).replace(/%../g, '.').length
    if (bytes <= 8100) rows.push(candidate)
  }
  shortcuts.forEach((item, i) => {
    if (!item.input) add('shortcut_' + (i+1), item.name + ' · ' + item.purpose)
  })
  skills.forEach((skill, i) => add('skill_' + i, skill.brief || skill.name))
  return rows
}

export function deviceSelection(
  raw: string, rows: ReturnType<typeof deviceChoices>, skills: PhoneSkill[],
  shortcuts: ShortcutBinding[], question: string,
) {
  const empty = { reply: undefined, skill: undefined, format: undefined }
  if (!rows.some(option => option.value === raw)) return empty
  if (raw.startsWith('skill_')) {
    return { ...empty, skill: skills[Number(raw.slice(6))] }
  }
  const id = Number(raw.slice(9))
  if (raw.startsWith('shortcut_') && shortcuts[id - 1]?.input !== false) return empty
  if (raw !== 'project' && !raw.startsWith('shortcut_')) return empty
  const step = raw === 'project' ? {kind: 'project'} : {kind: 'shortcut', id, text: ''}
  return { ...empty, reply: appleReply(JSON.stringify({text:'',actions:[step]}), 'plan', false, shortcuts, question) }
}

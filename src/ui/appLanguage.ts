/** Shared by the local and linked settings surfaces. Locale codes are saved,
 * so changing the order of the menu never changes anyone's selection. */
export const appLanguages = [
  { code: 'system', name: '' },
  { code: 'zh', name: '简体中文' },
  { code: 'en', name: 'English' },
] as const

export type AppLanguage = (typeof appLanguages)[number]['code']
export function appLanguage(value: unknown) {
  return appLanguages.find((language) => language.code === value) ?? appLanguages[0]
}

/** The app ships two UI translations. This choice does not constrain the
 * language used for dictation, a model answer, or text inside another app. */
export function chineseUi(choice: AppLanguage, systemLanguage?: string | null) {
  return choice === 'system' ? systemLanguage?.toLowerCase() === 'zh' : choice === 'zh'
}

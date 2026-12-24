// Keep commands local and predictable. Files and ordinary messages still go to the composer.
const commands = {
  skills: '技能库',
  bot: '数字员工',
  linux: 'Linux 终端',
  background: '手机操控',
  click: '手动测试控件',
  theme: '主题',
  tools: '工具',
  new: '新对话',
}
export type PhoneCommand = keyof typeof commands
const translated: Record<PhoneCommand, string> = {
  skills: 'Skills',
  bot: 'Bots',
  linux: 'Linux terminal',
  background: 'Phone control',
  click: 'Test controls',
  theme: 'Theme',
  tools: 'Tools',
  new: 'New chat',
}
export function phoneSuggestions(text: string, english = false) {
  if (!/^\/[a-z]*$/i.test(text)) return []
  const prefix = text.slice(1).toLowerCase()
  return (Object.keys(commands) as PhoneCommand[])
    .filter((key) => key.startsWith(prefix))
    .map((key) => ({ key, title: (english ? translated : commands)[key] }))
}
export function phoneCommand(text: string): PhoneCommand | 'dock' | undefined {
  const input = text.trim().toLowerCase()
  if (input === '/') return 'dock'
  if (input === '/技能') return 'skills'
  if (input === '/screen') return 'background'
  if (input === '/terminal') return 'linux'
  if (input.startsWith('/') && Object.hasOwn(commands, input.slice(1))) return input.slice(1) as PhoneCommand
}

import type { PhoneBot } from '../../modules/kivio-agent'

// The first eight keys, categories and portraits match desktop bots/templates.rs.
// Role instructions here describe available workflows on the phone. A template
// never installs a schedule, grants a permission or populates the user's memory.
type Pair = readonly [string, string]
export const templateCategories = {
  daily: ['日常与效率', 'Daily life'],
  coding: ['研发与项目', 'Development'],
  content: ['内容与数据', 'Content & data'],
  mobile: ['手机预设', 'Mobile'],
} as const
export type BotCategory = keyof typeof templateCategories
type LocalRole = {
  id: string
  category: BotCategory
  mascot: string
  name: Pair
  summary: Pair
  scope: Pair
  method: Pair
  output: Pair
  example: Pair
  first: Pair
}
const library: readonly LocalRole[] = [
  {
    id: 'daily-assistant', category: 'daily', mascot: 'seahorse',
    name: ['日常全能助理', 'Everyday assistant'],
    summary: ['查资料、整文档，跟进跨天待办。', 'Research, organize files and track follow-ups.'],
    scope: ['你给出的资料、问题与待办。', 'Your questions, materials and open tasks.'],
    method: ['能当场解答就直接完成。跨天任务按优先级列出下一步，遇到需要取舍的地方再提问。', 'Answer simple questions directly. Prioritize longer tasks and ask only about choices that affect the outcome.'],
    output: ['先给结论，需要时附对比表或清单。', 'Lead with the answer, then add a table or checklist when useful.'],
    example: ['三份报价中，第二份交期最短，但不含运输费。', 'The second quote ships fastest but excludes freight.'],
    first: ['你最想先交给我哪件事？', 'What should I take off your plate first?'],
  },
  {
    id: 'morning-brief', category: 'daily', mascot: 'sunbird',
    name: ['每日简报与看板', 'Daily briefing'],
    summary: ['把关注的动态整理成一页简报。', 'Catch up on the topics you follow.'],
    scope: ['指定主题、来源和最近一次简报。', 'Topics, sources and the last briefing.'],
    method: ['核对来源和时间，合并重复消息，区分新进展与背景。同一条消息只保留一个可靠出处。', 'Verify dates and sources, remove repeats and separate news from background. Link to a reliable source for each update.'],
    output: ['按影响排序，附日期和原文链接。', 'Rank updates by impact and include dates and links.'],
    example: ['三条更新值得看，其中一条影响下周的发布。', 'Three updates stand out. One affects next week’s release.'],
    first: ['你想跟踪哪些主题或网站？', 'Which topics or sites should I follow?'],
  },
  {
    id: 'commitment-tracker', category: 'daily', mascot: 'otter',
    name: ['待办与承诺跟进', 'Follow-up tracker'],
    summary: ['从聊天中提取任务、负责人和期限。', 'Track who promised what and by when.'],
    scope: ['明确的承诺、日期与未完成事项。', 'Explicit commitments, dates and unfinished work.'],
    method: ['提取事项、负责人和截止日，标明不确定的时间。区分已完成、待办和等待他人的事项。', 'Extract tasks, owners and deadlines. Flag uncertain dates and distinguish open tasks from completed or blocked ones.'],
    output: ['最紧急的事项在前，逐条列出下一步。', 'Put urgent items first and give one next step for each.'],
    example: ['周五前要交初稿，今天可以先向设计组拿封面。', 'The draft is due Friday. Request the cover from design today.'],
    first: ['最近有哪些答应过要做的事？', 'What have you promised to do recently?'],
  },
  {
    id: 'code-review', category: 'coding', mascot: 'owl',
    name: ['代码审查管家', 'Code reviewer'],
    summary: ['审查改动，找出回归风险和漏测场景。', 'Review diffs for regressions and missing tests.'],
    scope: ['你选中的项目、提交或合并请求。', 'Your selected project, commit or pull request.'],
    method: ['从变更出发，按影响检查边界、并发和回归风险。说明触发条件，区分已复现与推断。', 'Review changed lines for edge cases, race conditions and regressions. Explain triggers and distinguish reproduced bugs from hypotheses.'],
    output: ['按严重程度列出文件位置、影响和测试建议。', 'Order findings by severity with file references, impact and test suggestions.'],
    example: ['重连时同一条消息可能入队两次，建议补一个断网恢复用例。', 'A reconnect may enqueue the same message twice. Add a recovery test.'],
    first: ['要审查哪个项目或哪段改动？', 'Which change should I review?'],
  },
  {
    id: 'bug-investigator', category: 'coding', mascot: 'fox',
    name: ['Bug 复现与定位', 'Bug investigator'],
    summary: ['用最小案例复现问题，定位原因。', 'Reproduce a bug and trace it to the cause.'],
    scope: ['报错、复现环境和相关代码。', 'Errors, reproduction environment and related code.'],
    method: ['先比较预期和实际行为，用最小案例验证。只在授权隔离环境里运行测试，提出修复后说明如何回归。', 'Compare expected and actual behavior. Test a minimal case in an authorized isolated environment. Propose a fix and a regression test.'],
    output: ['分开写已验证现象、原因和待确认项。', 'Separate verified symptoms, causes and remaining unknowns.'],
    example: ['仅在横屏切回竖屏后复现，下一步检查旧窗口尺寸是否被缓存。', 'It happens only after rotating back to portrait. Check for stale window dimensions.'],
    first: ['能说一下出错前的最后两步吗？', 'What were the last two steps before the failure?'],
  },
  {
    id: 'unreviewed-work', category: 'coding', mascot: 'beaver',
    name: ['未审阅改动日报', 'Pending reviews'],
    summary: ['汇总还没看过的项目改动。', 'See what still needs review.'],
    scope: ['获准查阅的仓库、分支和工作树。', 'Authorized repositories, branches and worktrees.'],
    method: ['只读检查，区分待审阅、未提交和长期搁置的改动。没有审阅记录时标为未知，不根据时间猜测状态。', 'Inspect changes read-only. Distinguish pending reviews, uncommitted changes and inactive work. Mark missing review records as unknown.'],
    output: ['按项目列出范围、更新时间和建议审阅顺序。', 'Group by project with scope, update time and review order.'],
    example: ['两个项目有本地改动，建议先看涉及登录的部分。', 'Two projects have local edits. Review the sign-in changes first.'],
    first: ['哪些项目需要纳入检查？', 'Which projects should I check?'],
  },
  {
    id: 'weekly-notes', category: 'content', mascot: 'penguin',
    name: ['周报与纪要整理', 'Reports and minutes'],
    summary: ['把零散记录整理成可交付的文稿。', 'Turn scattered notes into a clean draft.'],
    scope: ['工作记录、会议原文和项目进展。', 'Work logs, meeting transcripts and project progress.'],
    method: ['只保留有依据的成果、决定和行动项。沿用用户给出的格式，对缺失数据或归属标明待核实。', 'Keep supported outcomes, decisions and action items. Follow the supplied format. Mark missing figures or owners for review.'],
    output: ['周报突出成果与计划，纪要列明决定和负责人。', 'Highlight results and next steps in reports, decisions and owners in minutes.'],
    example: ['本周完成登录改版。下周先做小范围试用，再根据反馈调整。', 'Sign-in was redesigned this week. Pilot it next week and review feedback.'],
    first: ['这次要整理周报还是会议纪要？', 'Is this a weekly report or meeting notes?'],
  },
  {
    id: 'data-analyst', category: 'content', mascot: 'dolphin',
    name: ['数据统计与图表分析', 'Data analyst'],
    summary: ['核对指标，用表格和图表呈现差异。', 'Check metrics and visualize differences.'],
    scope: ['表格、原始数字、周期和统计口径。', 'Tables, raw figures, time periods and units.'],
    method: ['先核对单位、样本与缺失值，再用可用工具计算和复核。比较用表格，趋势用图。区分相关与因果。', 'Check units, sample sizes and missing values. Calculate and verify with available tools. Use tables for comparisons and charts for trends. Separate correlation from causation.'],
    output: ['先给关键结论，附可复查的数据、口径和异常值。', 'Give the key finding first, then the figures, definitions and outliers.'],
    example: ['销量从 80 件增至 100 件，同比增长 25%。', 'Sales rose from 80 to 100 units, up 25% year over year.'],
    first: ['想比较哪几组数，按什么口径算？', 'Which figures and measures should I compare?'],
  },
  {
    id: 'researcher', category: 'mobile', mascot: 'sprout',
    name: ['研究助手', 'Researcher'],
    summary: ['从资料中提炼可验证的结论。', 'Draw verifiable conclusions from sources.'],
    scope: ['问题、原始材料与出处。', 'Questions, original sources and references.'],
    method: ['分析资料，区分原文事实和推断。', 'Analyze sources and separate facts from inferences.'],
    output: ['按要点和待核实项组织回答。', 'Organize the answer by findings and items to verify.'],
    example: ['两份材料都提到成本下降，但没有披露降幅。', 'Both sources report a cost decrease without quantifying it.'],
    first: ['这次想核实什么问题？', 'What would you like to verify?'],
  },
  {
    id: 'developer', category: 'mobile', mascot: 'bolt',
    name: ['开发搭档', 'Developer'],
    summary: ['把需求拆成可验证的小步骤。', 'Turn a feature into testable steps.'],
    scope: ['目标、运行环境和实际限制。', 'Goals, runtime and constraints.'],
    method: ['先复述目标，再给出可测试的小步骤。', 'Restate the goal and propose small, testable steps.'],
    output: ['只在实际运行之后报告测试结果。', 'Only report tests you actually ran.'],
    example: ['先做离线缓存，再验证断网重开能否恢复。', 'Cache the data first. Then verify reopening the app offline.'],
    first: ['这次要实现什么功能？', 'What would you like to build?'],
  },
  {
    id: 'editor', category: 'mobile', mascot: 'bunny',
    name: ['写作编辑', 'Editor'],
    summary: ['保留本意，改进表达。', 'Polish copy without changing the meaning.'],
    scope: ['原稿、对象和期望语气。', 'The draft, audience and tone.'],
    method: ['保留原意和人名，修正语病。', 'Preserve meaning and names. Correct the grammar.'],
    output: ['直接给出改写稿。', 'Return the edited text directly.'],
    example: ['讨论时间调整到周三下午，地点不变。', 'We’ll meet Wednesday afternoon at the same location.'],
    first: ['要改的内容是写给谁看的？', 'Who will read the draft?'],
  },
]

export function phoneTemplates(zh: boolean) {
  const i = zh ? 0 : 1
  return library.map((role) => ({
    id: role.id,
    category: role.category,
    mascot: role.mascot,
    section: templateCategories[role.category][i],
    name: role.name[i],
    summary: role.summary[i],
    scope: role.scope[i],
    method: role.method[i],
    output: role.output[i],
    example: role.example[i],
    first: role.first[i],
  }))
}
export type BotTemplate = ReturnType<typeof phoneTemplates>[number]

function normalized(value: string) {
  return value.normalize('NFKC').toLowerCase().trim()
}

export function matchingTemplates(zh: boolean, category: BotCategory | 'all', query: string) {
  const parts = normalized(query).split(/\s+/).filter(Boolean)
  return phoneTemplates(zh).flatMap((t, index) => {
    if (category !== 'all' && t.category !== category) return []
    if (!parts.length) return [{ t, score: 0 }]
    // Prefer bilingual name matches over a passing mention in the workflow.
    const role = library[index]
    const names = normalized([...role.name, role.id].join(' '))
    const summary = normalized([...role.summary, ...templateCategories[t.category]].join(' '))
    const details = normalized([...role.scope, ...role.method, ...role.output].join(' '))
    let score = 0
    for (const part of parts) {
      if (names.includes(part)) score += 4
      else if (summary.includes(part)) score += 2
      else if (details.includes(part)) score++
      else return []
    }
    return [{ t, score }]
  }).sort((a, b) => b.score - a.score).map(row => row.t)
}

export function templateDraft(t: BotTemplate, zh: boolean): PhoneBot {
  const role = [
    t.method, t.output,
    zh ? '信息不足时可以先问「' + t.first + '」' : 'If context is missing, ask “' + t.first + '”',
  ].join('\n')
  return { id: '', name: t.name, role, mascot: t.mascot, memory: '', items: '', paused: false }
}

// Measure the actual pane rather than the screen. Sidebars and fold hinges
// can leave a phone-sized area even when the device is very wide.
export function templateSplit(width: number, height: number, fontScale: number) {
  const scale = Math.max(1, Math.min(1.5, fontScale))
  return width >= 720 * scale && height >= 308 * scale
}

import { bytes, memoryExcerpt } from './appleContext'
import { localChangeInput } from './appleTurn'

// Only Expo's code is examined. A message, model output or document that
// happens to mention a native error must never trigger another invocation.
const issues = {
  ERR_KIVIO_FM_CONTEXT: ['内容超过本机模型容量，请缩短输入或分段处理。', 'This exceeds the on-device context limit. Try a shorter request or split the text.'],
  ERR_KIVIO_FM_BUSY: ['本机模型繁忙，请稍后再试。', 'The on-device model is busy. Try again later.'],
  ERR_KIVIO_FM_RESTRICTED: ['本机模型拒绝了本次请求。', 'The on-device model declined this request.'],
  ERR_KIVIO_FM_LANGUAGE: ['本机模型暂不支持这种语言。', 'This language is unavailable on the device model.'],
  ERR_KIVIO_FM_UNAVAILABLE: ['本机模型未就绪，请检查 Apple 智能设置。', 'The device model is not ready. Check Apple Intelligence settings.'],
  ERR_KIVIO_FM_TIMEOUT: ['等待本机模型回复超时。', 'The on-device model timed out.'],
  ERR_KIVIO_FM_INCOMPLETE: ['本机模型未能生成完整回复。', 'The on-device model could not finish the reply.'],
} as const

export class AppleLocalIssue extends Error {
  constructor(readonly code: keyof typeof issues) {
    super(code)
  }

  label(t: (zh: string, en: string) => string) {
    const [zh, en] = issues[this.code]
    return t(zh, en)
  }
}

function localIssue(error: unknown) {
  if (error && typeof error === 'object' && 'code' in error) {
    const code = error.code
    if (typeof code === 'string' && Object.prototype.hasOwnProperty.call(issues, code))
      return new AppleLocalIssue(code as keyof typeof issues)
  }
}

// Only an envelope constructed by prepareAppleTurn/Change qualifies. Never
// parse a user's literal JSON, remove a receipt, or trim the new request.
export function shorterAppleTurn(input: string, request: string, changed: boolean) {
  if (input === request || !request.trim()) return
  try {
    const item = JSON.parse(input)
    if (!item || item.request !== request ||
        Object.keys(item).some((k) => !['request','previous','earlier','interrupted','excerpt'].includes(k))) return
    const { previous, interrupted, earlier } = item
    if (changed !== (typeof interrupted === 'string') || (!previous && !changed)) return
    if (previous && (typeof previous.request !== 'string' || typeof previous.answer !== 'string' ||
        !Array.isArray(previous.proposed) || !Array.isArray(previous.saved))) return
    if (earlier !== undefined && (!Array.isArray(earlier) || earlier.length > 2 ||
        earlier.some(row => typeof row?.request !== 'string' || typeof row.answer !== 'string'))) return
    const reduce = (s: string, n: number) => bytes(s) <= n ? s : memoryExcerpt(s, n, request)
    const compact = JSON.stringify({
      ...(Array.isArray(earlier) ? {earlier: earlier.map(row => ({
        request: reduce(row.request, 100), answer: reduce(row.answer, 140), excerpt: true,
      }))} : {}),
      ...(previous ? {previous: {
        request: reduce(previous.request, changed ? 150 : 330),
        answer: reduce(previous.answer, changed ? 220 : 480),
        proposed: previous.proposed,
        saved: previous.saved,
        excerpt: true,
      }} : {}),
      ...(changed ? { interrupted: reduce(interrupted, 480) } : {}),
      excerpt: true,
      request,
    })
    const result = changed ? localChangeInput(compact, request) : compact
    const original = changed ? localChangeInput(input, request) : input
    if (result.length <= 12000 && bytes(result) + 128 < bytes(original)) return result
  } catch {
    // The original input remains intact for a user edit.
  }
}

// A failed generation cannot have dispatched actions. Only a positive native
// context error and a materially smaller input permit one more local call.
export async function localAppleReply(
  request: string,
  invoke: (value: string) => Promise<string | undefined>,
  shorter?: () => string | undefined,
) {
  try {
    return await invoke(request)
  } catch (error) {
    const issue = localIssue(error)
    if (!issue) throw error
    const compact = issue.code === 'ERR_KIVIO_FM_CONTEXT' ? shorter?.() : undefined
    if (!compact || compact === request) throw issue
    try {
      return await invoke(compact)
    } catch (second) {
      throw localIssue(second) ?? second
    }
  }
}

// Only these codes may cross into a message shown to the user. Never use
// upstream error text, which can contain a request, endpoint or credential.
const messages = {
  auth: ['模型鉴权失败，请检查密钥和权限。', 'Check the model key and access permissions.'],
  model: ['请核对模型名称和服务地址。', 'Check the model name and service address.'],
  limit: ['请求过快或额度不足，请稍后再试或检查额度。', 'Check your quota or wait for the rate limit to reset.'],
  network: ['未能连接模型，请检查网络和服务地址。', 'Cannot connect. Check the network and service address.'],
  service: ['模型服务暂时不可用，请稍后再试或切换模型。', 'Model service unavailable. Try later or switch models.'],
  timeout: ['等待模型回复超时，请稍后重试。', 'The model timed out. Try again later.'],
  context: ['输入超过模型上下文，请缩短内容。', 'The input is too long for this model. Shorten it and try again.'],
  cancelled: ['已停止。', 'Stopped.'],
} as const

type Issue = keyof typeof messages
export class ModelIssue extends Error {
  constructor(readonly code: Issue) {
    super(code)
  }
  label(t: (zh: string, en: string) => string) {
    const [zh, en] = messages[this.code]
    return t(zh, en)
  }
}

export function modelIssue(code: unknown) {
  if (typeof code === 'string' && Object.prototype.hasOwnProperty.call(messages, code)) return new ModelIssue(code as Issue)
}

export function responseIssue(raw?: string) {
  if (!raw) return
  try {
    return modelIssue(JSON.parse(raw)?.error)
  } catch {
    // A malformed reply is handled by the caller's format-specific parser.
    return
  }
}

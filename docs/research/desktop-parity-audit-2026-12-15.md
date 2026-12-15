# Kivio Mobile 桌面端对标审查与优化调研报告

- **日期**：2026-12-15
- **基线提交**：`kivio-mobile@af7ce88`
- **对照基准**：
  - Kivio 桌面端与 Rust 宿主（`Kivio/src-tauri/src/chat/`、`html_render/`、`html_preview.rs`、`remote_web/`、`external_agents/`、`Kivio/src/chat/`）
  - Kivio Link 云端中继（`Kivio/crates/kivio-link-server/src/routes.rs`）
  - T3 Code Mobile（`t3code/apps/mobile/src/`）

---

## 1. 结论摘要

`af7ce88` 完成了移动端富内容（HTML 交互卡片、产物与图片附件、Markdown 增强、Todo/Plan/Goal 工作态、上下文仪表与压缩分割线、Bot 活看板、回复引用与对话内切模型）的整体框架。  
但在逐行核对 **宿主真实 Rust 序列化结构、远端 RPC 安全策略、桌面端 WebView 桥接脚本、Android 平台特性与 T3 Code Mobile 细节** 后，发现 **12 项具体缺陷与差距**：

- **6 项 P0 严重缺陷**：连真机桌面端后会直接漏数据、按钮失效、图表透明或点击报错。
- **4 项 P1 中等缺陷**：产物/附件文本无法打开、状态判断与本地化缺失、断线恢复丢字段、切模型边界缺少保护。
- **2 项 P2 体验差距**：Android 全屏看图无法缩放、内联图片走外链弹窗、Plan 弹窗缺复制按钮。

---

## 2. 宿主协议与远端链路核对矩阵

| 能力模块 | 宿主真实协议 / 字段 | 远端 RPC / 中继可行性 | 审查结果 |
|---|---|---|---|
| `html_render` 内联卡片 | `tool_calls[].structured_content` (`type: "html_render"`, `attachmentId`)；文件存 `conversations/<id>/attachments/<attachmentId>.html` | `chat_read_attachment` 允许 `conversations/*`，免 `workspaceRelative` | ⚠️ 主题缺 `--chart-1..6`；测高不回缩且 `100vh` 死循环 |
| Bot 活看板（Bot Pages） | `bots_list_pages` + `bots_open_page_preview` + `remote_sign_asset_url("preview:<id>")` + `GET /api/v1/preview/signed/<token>` | Kivio Link `/t/{env_id}/{*path}` 全透传，服务端免 DPoP | 🔴 宿主内置 `html_preview_bootstrap.html` 覆写 `window.kivio.sendPrompt` 导致按钮失效 |
| 历史 Todo / Plan / Goal | `Conversation`: `agent_todo_state`、`agent_plan_state`、`goal_state`（均 `snake_case`）；WS 事件为 `camelCase` | 随 `chat_get_conversation_window` 与 `chat_protocol` 下发 | 🔴 `readWindow` 错读 `todo_state` / `plan_state`；`GoalStatus` 完成态错判 `"achieved"` |
| 上下文 Token 与分割线 | `Conversation.context_state`：`reported_context_tokens`、`estimated_input_tokens`、`context_window_tokens`、`compaction_boundaries`、`clear_boundaries`（`snake_case`）；WS 事件为 `camelCase` | 随窗口快照和 `context_usage_updated` / `compaction_updated` 下发 | 🔴 `readWindow` 仅认 `camelCase` 导致历史全丢；缺 `clear_boundaries` 渲染 |
| 用户附件与生成产物 | `Attachment`: `type` 为 `"image" \| "file" \| "video" \| "folder"`，`path` 可为 `"memory://..."` + 内联 `content`；`artifacts` 在消息和工具上 | `chat_read_attachment` 允许 `conversations/*`、`artifacts/*`、`assets/*`、`notes/*`、`bots/<slug>/inbox\|references` | 🔴 无后缀 `type:"image"` 漏识别；`memory://` 误进 `FilePreviewSheet` 报错；非 workdir 文本产物打不开 |
| 断线快照恢复 `restore()` | `ChatRunSnapshot` 含 `compaction.boundary`、`tools`、`todoState`、`planState`、`contextUsage` | `chat_sync_state` 返回 | 🟡 漏合并 `compaction.boundary`，丢原消息 `artifacts` / `attachments` |
| 对话内切换代理与模型 | `chat_set_agent_runtime` + `chat_update_conversation`；`Conversation.runtime_locked`；运行中跨代理返 `CHAT_REPLY_BUSY_ERROR` | 两者均在 `remote_web` 白名单；变更 RPC 应带 `commandId` | 🟡 `chat_update_conversation` 缺幂等 `commandId`；缺 `runtime_locked` 与运行中保护 |

---

## 3. 问题清单与精准修复方案

### P0 · 协议解析与渲染缺陷（必须优先修复）

#### P0-1：`readWindow()` 漏读历史 Todo / Plan
- **现状**：`src/core/chat.ts` 读取 `c.todo_state ?? c.todoState` 与 `c.plan_state ?? c.planState`。
- **根因**：宿主 `Conversation` Rust 结构体定义字段为 `agent_todo_state` 与 `agent_plan_state`（无 rename）。
- **修复**：`readWindow()` 优先读取 `c.agent_todo_state ?? c.todo_state ?? c.todoState` 和 `c.agent_plan_state ?? c.plan_state ?? c.planState`，同时兼容 `updated_at` / `updatedAt`。

#### P0-2：`readWindow()` 漏读 `snake_case` 上下文用量与压缩/清空分割线
- **现状**：`parseContextUsage()` 仅检查 `usedTokens` / `reportedContextTokens` / `estimatedInputTokens` / `contextWindowTokens`；`parseCompactionMarker()` 仅检查 `displayAfterMessageId` / `tokenEstimateBefore` 等 `camelCase`；未解析 `clear_boundaries`。
- **根因**：宿主历史窗口直接序列化 `ConversationContextState` 和 `CompactionBoundaryRecord`（全部 `snake_case`），仅实时 `ChatProtocolEvent` 经 `#[serde(rename_all = "camelCase")]` 转换。
- **修复**：
  - `parseContextUsage` 同时支持 `reported_context_tokens`、`estimated_input_tokens`、`context_window_tokens`、`cache_read_tokens`。
  - `parseCompactionMarker` 同时支持 `display_after_message_id`、`source_until_message_id`、`token_estimate_before`、`token_estimate_after`、`summary_content`、`created_at`。
  - `readWindow` 同时读取 `ctxState.compaction_boundaries ?? ctxState.compactionBoundaries` 与 `ctxState.clear_boundaries ?? ctxState.clearBoundaries`，在时间线上统一渲染「上下文已压缩」与「上下文已清空」分割线。

#### P0-3：Bot 活看板 `window.kivio.sendPrompt` 失效
- **现状**：`buildThemedHtml()` 在 `<head>` 顶部注入 `window.sendPrompt`，但未定义 `window.kivio.sendPrompt`，也未拦截 `kivioHtmlPreview` `postMessage`。
- **根因**：宿主 `/api/v1/preview/signed/...` 返回的 HTML 已自带 `html_preview_bootstrap.html`，随后执行 `window.kivio = Object.assign(window.kivio || {}, { sendPrompt })` 并调用 `parent.postMessage({ kivioHtmlPreview: 'prompt', value }, '*')`。在 RN WebView 顶层窗口中 `parent === window`，该消息被吞掉。
- **修复**：在 `buildThemedHtml()` 桥接脚本中：
  1. 定义 `window.sendPrompt`、`window.kivioSendPrompt`、`window.kivio.sendPrompt`；
  2. 注册 `window.addEventListener('message', ...)`，捕获 `d && d.kivioHtmlPreview === 'prompt'` 和 `d.kivioHtmlPreview === 'open'` 并转发给 `ReactNativeWebView.postMessage`；
  3. 在 `DOMContentLoaded` 再次兜底确保 `window.kivio.sendPrompt = window.sendPrompt`。

#### P0-4：`HtmlCardWebView` 自动测高不能回缩且 `100vh` 卡片死循环涨高
- **现状**：`measure()` 取 `Math.max(body.scrollHeight, documentElement.scrollHeight)`，且接收端无条件 `+8`。
- **根因**：文档矮于初始视口高度时，`documentElement.scrollHeight` 等于视口高度，卡片永远缩不回去；文档使用 `100vh` 时每次涨高 `+8px` 造成死循环。
- **修复**：完整移植桌面端 `html_preview_bootstrap.html` 测高算法：
  - 使用 `root.getBoundingClientRect().height`，仅当 `root.scrollHeight > root.clientHeight` 时取 `Math.max`；
  - 记录 `lastVh` 与 `d = h - vh`，命中 `d > 0 && d === lastD && vh !== lastVh && lastVh >= 0` 时冻结高度在 `520px` 并开启内部滚动。

#### P0-5：HTML 卡片缺少桌面端完整 CSS 变量
- **现状**：缺少 `--chart-1` ~ `--chart-6`、`--warning-foreground`、`--success-foreground`、`--info-foreground`。
- **修复**：按 `Kivio/src/chat/htmlPreviewTheme.ts` 补齐明暗双套图表色板、状态前景色、`--radius: 0.625rem` 及 `::selection` 选中高亮。

#### P0-6：用户附件 `type: "image"`、`folder` 与 `memory://` 虚拟文本附件适配不全
- **现状**：
  - `isImageName()` 漏判 `mimeType === 'image'`；
  - `memory://` 粘贴长文本附件保留了 `path: "memory://..."`，点击会错调 `FilePreviewSheet` 报无法读取；
  - `type: "folder"` 附件未标记 `isDir: true`。
- **修复**：
  - `isImageName()` 同时识别 `mimeType === 'image'` 与 `image/*`；
  - `Message.attachments` 保留可选 `content`（限 64KB，离线缓存继续剥离）；
  - `memory://` 附件点击时直接弹 Sheet 显示粘贴文本正文（支持一键复制），不走 `dock_fs_read`；
  - `folder` 附件传入 `isDir: true` 正确跳转目录浏览。

---

### P1 · 产物读取、工作态语义、快照恢复与切换保护

#### P1-7：`FilePreviewSheet` 支持通过 `chat_read_attachment` 回退读取非工作区文本产物与附件
- **现状**：仅支持项目工作区内的 `dock_fs_page` / `dock_fs_read`，导致 Agent 生成在 `artifacts/` 或 `conversations/<id>/attachments/` 下的 `.md` / `.json` / `.txt` / `.csv` / 代码文件全部显示“位于当前工作区外”。
- **修复**：当 `!link.isDir && online && (!root || relPath === undefined)` 且非 `memory://` 时，自动回退尝试 `mobile.readAttachment(host.key, { conversationId, path: link.path })`；若返回 `data:text/...`、`application/json`、`application/xml` 或常见文本后缀，用 `decodeDataUrlText()` 解码直接按源码/Markdown 渲染（403/非文本则继续友好降级提示）。

#### P1-8：`GoalStatus` 完成态与状态文案本地化
- **现状**：`goal.status === 'achieved'` 永不为真（宿主枚举是 `completed`）；原始英文枚举直接显示给中文用户。
- **修复**：对齐宿主全部 7 种枚举（`active`、`verifying`、`waiting`、`paused`、`blocked`、`completed`、`cancelled`），补齐中英双语标签与语义色（`completed` 绿、`blocked` 红、`waiting/paused` 琥珀）。

#### P1-9：断线快照 `restore()` 保持数据完整
- **现状**：`restore()` 未合并 `s.compaction?.boundary`，也未保留 `existing?.artifacts` 和 `existing?.attachments`。
- **修复**：在 `src/core/chat.ts` 的 `restore()` 中保留原消息 `artifacts` / `attachments` 并合并 `compaction.boundary`。

#### P1-10：对话内切换模型安全加固
- **现状**：`chat_update_conversation` 未传 `commandId`；`Chat` 未解析 `runtime_locked`；运行中允许直接点应用触发宿主 `CHAT_REPLY_BUSY_ERROR`。
- **修复**：
  - `mobile.ts` 调用 `chat_update_conversation` 传入 `s.uuid()` 作为幂等 `commandId`；
  - `chat.ts` 解析 `runtime_locked`（`Chat.runtimeLocked`）；
  - `conversation.tsx` 与 `RuntimePickerSheet` 在 `chat?.runId` 运行中或 `chat?.runtimeLocked` 时展示清晰状态提示并锁定不可切换项（例如 `runtimeLocked` 仅允许同代理内切模型/思考强度，或提示新建对话切换代理）。

---

### P2 · 跨平台体验与 T3 Code Mobile 对齐

#### P2-11：Android `ImageLightBox` 缩放支持 & 内联图片直开预览
- **现状**：Android `ScrollView` 不支持 `maximumZoomScale`；段落内联 `![alt](https://...)` 点击弹外部浏览器确认框而非看图。
- **修复**：
  - `ImageLightBox` 在 Android 端提供顶栏缩放按钮 + 双击切换 `1x ↔ 2.2x`（双向 `ScrollView` 平移查看），iOS 保持原生捏合缩放；
  - `RichSpan` 中 `![alt](https://...)` 与 `![alt](data:image/...)` 直接在当前页打开 `ImageLightBox`。

#### P2-12：执行方案弹窗一键复制（参考 T3 Code `ProposedPlanCard`）
- **现状**：`WorkProgressStrip` 的 Plan 弹窗只读展示 Markdown，不能快速复制整份方案。
- **修复**：在 Plan 弹窗顶部增加「复制方案」按钮，带反馈提示。

---

## 4. 明确暂不引入（保持零新增原生依赖）

- **PDF / 视频原生播放器**（T3 Code Mobile 的 `PdfPreview` / `MediaVideoPlayer`）：需要引入重型原生依赖，当前 `kivio-mobile` 保持轻量与免重编译优先，后续有需求再单独评估。
- **Plan 写回工作区文件 (`dock_fs_write`)**：移动端误触覆盖风险高，保持查看 + 复制更安全。

---

## 5. 验证计划

1. 为 P0-1 ~ P1-10 新增回归单测：
   - 真实宿主 `snake_case` 窗口快照（`agent_todo_state`、`agent_plan_state`、`context_state` 含 `compaction_boundaries` + `clear_boundaries`、`Attachment` 含 `type: "image"` / `memory://` / `folder`、`runtime_locked`）。
   - `restore()` 合并 `compaction.boundary` 与保留 `artifacts` / `attachments`。
   - `buildThemedHtml()` 验证 `--chart-1..6`、`window.kivio.sendPrompt`、`kivioHtmlPreview` `message` 转发、无 `scrollHeight` 盲撑。
   - `isImageName('Clipboard', 'image')` 与 `goalStatusLabel()` 全部枚举。
2. 全量执行 `npm run typecheck && npm test` 确保 0 错误、全部通过。

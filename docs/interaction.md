# Kivio Mobile 交互优化与验收

2026 年 12 月 14 日 · 本地候选版 1.0.5（10） · [Android 安装包](../artifacts/Kivio-1.0.5-10.apk) · [签名与升级记录](evidence/interaction-apk10.txt)

## 上手操作

- **快速前往**。点首页右上角的 ⌘，或长按任一导航标签。Android 外接键盘按 Ctrl+K，方向键选中后回车。iOS 已接入 ⌘K，尚未在设备上核验。输入电脑名、项目名和标题中的几个词可以组合搜索。对话中还能直达当前改动、文件和只读输出。[键盘选中](../artifacts/interaction-checks/v10-command-keys.png) · [回车打开](../artifacts/interaction-checks/v10-keys-enter.png)
- **找回现场**。在「设置 → 交互」可关闭默认开启的触觉反馈和重启恢复。重启时只恢复当前授权和电脑环境下仍存在的对话、Bot 或任务。终端、审批入口、具体执行记录与待执行操作不会跟着重开。列表位置和对话阅读锚点在当前进程内保留。[交互设置](../artifacts/interaction-checks/v10-settings.png) · [重启后的草稿](../artifacts/interaction-checks/v10-final-restart.png)
- **工作台筛选**。组合使用分区、关键词、对话状态和电脑。复制的链接仅带分区、状态与搜索词。搜索词可读，分享前请检查是否包含私人内容。接收者只会看到自己已授权的结果。例子是 `kiviomobile://workspace?view=projects&status=pending&q=Kivio`。链接到达时，已打开的编辑弹窗优先，关闭后应用最新链接。[筛选](../artifacts/interaction-checks/v10-filter.png) · [弹窗仍保留](../artifacts/interaction-checks/v10-guard.png) · [关闭后应用](../artifacts/interaction-checks/v10-filter-linked.png)
- **继续输入**。光标在末尾且有合适前缀时，从本话题最近 32 条消息里找用户发过的短句。点击候选，或在 Android 按 Tab，只填入草稿。候选不调用模型。移除附件后可在 8 秒内撤销，附件或投递状态已改变时不覆盖新内容。[候选](../artifacts/interaction-checks/v10-final-suggest.png) · [填入后](../artifacts/interaction-checks/v10-final-tab.png)
- **审阅改动**。在对话的「当前改动」中勾选一个或多个改动块，保留文件名、块头和增删符号，追加到原话题草稿。可以继续编辑，需自己点发送。此操作不会写入项目文件。[选中改动块](../artifacts/interaction-checks/v10-hunk.png) · [返回草稿](../artifacts/interaction-checks/v10-quoted.png)

## 13 个方面的具体变化

| 方面 | 可观察的行为和范围 |
| --- | --- |
| 1. 触控与手势 | 点击容差为 12 个逻辑像素，拖远再移回也会取消点击。分段条根据实测位置锁定横轴，跨过中点再多移 5 个单位才换档。多指取消，换行时保留点选。弹窗标题区可轻拉回弹或下拉关闭，内容区单独滚动。 |
| 2. 响应与动效 | 按下立即锁定重复操作，常用进度指示延迟 160 毫秒出现。分段条和弹窗回弹继承松手速度，可中断。鼠标停留或按住会话可预读，每份授权最多一份短时预览。弹窗、列表与页面使用原生滚动和转场。 |
| 3. 状态连续性 | 按消息或行标识与行内偏移恢复位置，补入历史和长回复增长时保留阅读位置。搜索不污染原列表锚点。原生模态窗口隔离焦点，关闭时尝试归还到仍存在的触发控件。 |
| 4. 可靠性 | 先显示本地记录，后台核对。输入区单独订阅草稿，写入可合并，收件箱乐观已读失败后回滚。目录与会话虚拟化。旧连接、旧分页、重复回执和重复提交都有针对性测试。Bot 记忆在弹窗打开时可跨短暂断线继续编辑，保存前核对版本。 |
| 5. 操作理解 | 区分本机草稿、排队、待核对、已保存和任务结果。待答问题到达时尊重正在编辑的草稿，点开后切换到答案区，回答后恢复原输入。[收到问题](../artifacts/interaction-checks/v10-draft-request.png) · [展开](../artifacts/interaction-checks/v10-draft-open.png) · [回答后](../artifacts/interaction-checks/v10-draft-answered.png) |
| 6. 导航与搜索 | 快速前往兼容中英文、全角字符和多词查询，精确标题优先，在多台电脑间分配最多 24 个结果。无结果时可清空搜索、重置筛选或查看全部入口。 |
| 7. 视觉层次 | 标题、来源、问题和状态分层，活跃分段有下划线，焦点有轮廓，错误与不可用原因靠近相关控件。 |
| 8. 人体工学 | 公共按钮和分段控件的最小触区按 iOS 44、Android 48 个逻辑单位设计。操作面板靠近底部，终端快捷键栏可横滑吸附。 |
| 9. 排版 | 元数据使用等宽数字，标题按平台能力均衡换行，窄窗使用短标签，支持的系统使用连续圆角。字形和字距沿用系统字体。 |
| 10. 无障碍 | 尊重系统减弱动态效果和字号，提供键盘焦点环、可读状态、模态标题和方向适配。320 × 640 dp、200% 字号、深色英文环境实测。[工作台](../artifacts/interaction-checks/v10-large.png) · [键盘展开](../artifacts/interaction-checks/v10-command-2x.png) |
| 11. AI 交互 | 显示原电脑、代理、模型和当前轮次。按宿主问题生成选项与输入框，提交前核对请求身份、权限范围和参数是否改变。建议、引用、执行与授权分开处理。 |
| 12. 容错 | 时间可输入 830、08:30 或全角数字，有常用分钟档位和保存预览。记忆冲突阻止覆盖，放弃未保存修改和结束终端需确认。终端只在原前台会话内按序缓冲按键，断线或结果不明时丢弃余下输入。[终端连续输入](../artifacts/interaction-checks/v10-tty-start.png) · [结束确认](../artifacts/interaction-checks/v10-terminal-close.png) |
| 13. 设计系统 | 共用语义色、字号、按钮、焦点和反馈逻辑。布局依据可用栏宽和字号切换。触觉可关，搜索和补全不主动把输入提交给模型。 |

短暂断线期间，只允许续发用户已明确发送、确认尚未出站的普通文本。重启后待发队列暂停。出站结果未知时查询原回执。回答、授权、附件、终端输入和任务操作均不会离线自动重放。识别为敏感的草稿仅保留在内存中。

## 验收结果

- [类型检查和 115 项测试](evidence/interaction-tests10.txt)通过。包括一万条相似标题后的精确匹配、100 次连续草稿编辑不改变时间线快照、审批变化、手势反向取消、链接校验和暗色对比度。
- [双宿主 20 组联调](evidence/interaction-core10.txt)通过。使用本机两个数据隔离的兼容 Host、真实 WebSocket 与受控模型。覆盖回执丢失、重连、原问题回答、跨设备隔离、文件和终端、Bot 协作、任务和撤权。未使用个人账号。
- Android 16 只读模拟器中，[正式包启动](../artifacts/interaction-checks/v10-installed.png)正常。从构建 9 覆盖至构建 10 后首次安装时间未变。v2/v3 签名与上一包一致，包含三种 ABI，未嵌入联调证书。最终联调包与签名包的 Hermes 字节码哈希一致。配对和交互截图使用本地联调环境，部分截图拍摄于输入订阅优化前。
- [iOS 工程、Swift 语法和 Hermes 导出](evidence/interaction-apple10.txt)通过。当前机器缺 iOS Simulator SDK，未编译并运行 iPhone、iPad 版本，也未生成 IPA。

### 性能读数

Android 16，1080 × 2400，420 dpi。硬件加速使用 Apple M4 图形转译。[逐次启动数据](evidence/interaction-starts10.csv) · [输入相关帧](evidence/interaction-input10.csv) · [两种绘制环境及目录基准](evidence/interaction-gfx10.txt)

| 采样 | 中位数 | P95 |
| --- | ---: | ---: |
| 强制停止后启动，12 次，系统 TotalTime | 84 ms | 109 ms |
| 从桌面恢复，12 次，系统 WaitTime | 28 ms | 36 ms |
| 键入与删除各 15 次，35 个带输入事件的帧 | 16.75 ms | 17.72 ms |
| 同一输入期间全部 121 帧 | 17 ms | 20 ms |

系统启动计时不包含远端内容就绪，输入帧计时从 HandleInputStart 到 FrameCompleted。硬件加速下 46/121 帧超过系统帧期限。SwiftShader 软件渲染下最终输入窗口 117/120 帧超期，P95 为 65 ms。软件渲染下前一轮 8 次冷启动中位数为 508 ms。环境与页面数据不同，不能把差异归为代码提速，也不能据此保证真机稳定满帧或所有请求 400 ms 内完成。

独立 Node 基准使用两台电脑各一万行，30 次草稿更新中目录快照复用的 P95 为 0.0038 ms，重新计算目录为 0.6439 ms。该基准仅测 JavaScript 目录计算。

### 复现与边界

```sh
npm run typecheck
npm test
node_modules/.bin/tsx src/ui/feed.bench.ts
KIVIO_CORE_LAB=1 node_modules/.bin/tsx scripts/core-lab.ts artifacts/kivio-host-aarch64-apple-darwin/kivio
KIVIO_BUILD=10 bash scripts/verify-apk.sh artifacts/Kivio-1.0.5-9.apk
KIVIO_BUILD=10 bash scripts/ios.sh check
```

构建号由环境变量指定，仓库默认仍为 9。安装包 SHA-256 为 `ecedb9246552ed7dc9248dc19195aa5204d2b50ea88bf4fb2db4ce60478d8f20`。双宿主脚本需要本地兼容宿主。Android 性能脚本只在隔离联调包使用，先聚焦空草稿再执行 `scripts/android-input.sh`，启动测试用 `scripts/android-sample.sh 12`，通过 TEST_SERIAL 指定模拟器。

当前宿主未提供多人文档 CRDT 同步或按块应用补丁的接口。Bot 记忆使用版本冲突检测，未保存的记忆编辑不会跨进程恢复。补全取自本话题短句，未接入在线生成。没有级联悬停菜单，未加入安全三角。页面未实现通用跨页共享元素或 FLIP 动画。未验证真机震感、读屏、完整 RTL 语言环境或长期弱网表现。仅在本地生成，未发布。

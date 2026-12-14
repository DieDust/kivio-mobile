# Kivio Mobile 界面复审

2026 年 12 月 14 日，Android 16 模拟器 emulator-5554。安装与操作由集成验收人员执行，界面开发人员逐张检查截图，复核结果并补充状态测试。验收依据为 [移动端设计第 5 至 7 节](prd/mobile/03-mobile-design.md) 和 [交付说明](mobile-handoff.md)。文中截图位于交付目录 `artifacts/screenshots/`，文件名对应各次取证时的版本。联调使用两套隔离运行的 Kivio Host、实验室 HTTPS 环境和可控测试模型。配对页上报宿主版本为 4.0.7。

## 结论

Android 的关键键盘遮挡、多机同名辨识、持续活动冷启动与离线排队已复测。聊天框与发送键在软键盘上方，同一主题的两个来源在工作台、首页、聊天和设置内采用一致的环境短号。竖屏与横屏切换后仍指向相同话题和消息。部分后续改动只有自动化检查，详见下表。模拟器截图不能证明真机触摸、读屏播报、无线切换、后台推送或实际模型交付。

## 截图检查与修改

|检查项|观察与决策|复核证据|
|---|---|---|
|首次连接、浅色、英文|冷启动显示 Link、扫码与手动配对入口。欢迎区图标由浏览器改为手机。320 × 640 dp 中文小屏原先只露出一半的帮助链接。低于 740 dp 或放大字体时缩短插图和留白，继续允许滚动。|[英文入口](../artifacts/screenshots/m1-cold.png) · [原小屏](../artifacts/screenshots/m1-small.png) · [深色手机图标](../artifacts/screenshots/m3-theme.png)。[修改后 320 dp](../artifacts/screenshots/small-verified.png)已完整露出说明链接。|
|双机归属|初版两台同名设备的标题和图标相同，结果重复显示标题。增加环境号唯一短尾及结果类型。设备图标单独打开详情，路由和草稿仍按授权键分区。|[原首页](../artifacts/screenshots/B-connected.png) · [修改后首页](../artifacts/screenshots/m2-upgrade.png) · [工作台](../artifacts/screenshots/m2-workspace.png) · [设置](../artifacts/screenshots/settings-lab.png)。[后续复查](../artifacts/screenshots/m3-work.png) 发现标题不重名的新话题省略归属，已改为按设备类型判断，补了回归测试。|
|键盘与草稿|390 dp 设备进入输入状态时软键盘完全挡住输入框。根容器及弹层按与键盘实际重叠的高度避让。紧凑窗口键盘弹出时收起底栏。|[原遮挡](../artifacts/screenshots/keyboard-a.png) · [升级后草稿](../artifacts/screenshots/upgrade-draft.png) · [键盘修复](../artifacts/screenshots/m2-keyboard.png)。原草稿、附件、语音及发送键均可见。|
|提问、回复和旧请求|原问题可按轮次显示并提交，已失效请求没有新问题的提交控件。旧版选项与面板同色、历史回执靠近下一轮，本机答复成功后使用通用失效提示。随后增加选项边界、按消息 ID 展示回执和单独的提交成功提示。|[原请求](../artifacts/screenshots/m1-ask.png) · [答复后](../artifacts/screenshots/m2-answer.png) · [热启动核验中](../artifacts/screenshots/hot2.png)。[选项边界](../artifacts/screenshots/cold-verified.png) 与 [提交后状态](../artifacts/screenshots/answer-after.png) 均已复拍。|
|断线与自动交付|环境 0480 失联后保留 04:04 的更新时间与草稿。点发送才出现队列记录，允许移回草稿和取消。恢复期间仍显示等待连接。随后可见用户消息、回复与 04:06 电脑接收提示。截图只证明可见状态，唯一执行还需核对宿主记录。|[离线草稿](../artifacts/screenshots/offline-b.png) · [排队](../artifacts/screenshots/queue-b.png) · [重连中](../artifacts/screenshots/reconnected-b.png) · [电脑已接收](../artifacts/screenshots/b-delivery.png)。|
|断线后核对原回执|环境 b0a1 恢复后，已同步的用户消息与待核对记录曾同时显示正文。现仅当同一授权、同一对话的已加载用户消息与发送记录的消息编号完全相同时省略回执中的重复正文。仍显示当前交付状态和核对按钮，保留原始记录。|[修复前重复正文](../artifacts/screenshots/case-result2.png) · [回归用例](../src/ui/flow.test.ts)。覆盖相同内容不同编号、助手消息、缺少编号、其他对话、窗口外消息及回执状态变化。修复后已通过自动化测试，尚待同场景重新截图。|
|Bot 和部分离线|故障设备保留来源与上次更新时间，其余电脑的 Bot 可见。首轮建档提示曾被画成用户发言，已按桌面协议折叠为系统记录，原文可展开。|[部分离线](../artifacts/screenshots/bots-m1.png) · [深色 Bots](../artifacts/screenshots/bots-dark.png) · [原建档提示](../artifacts/screenshots/b-detail.png)。系统消息解析已做自动化检查。|
|新建对话|核对归属、代理、模型、第一条消息、发送后的电脑回执。长路径后续改为可展开的尾部目录。|[执行配置](../artifacts/screenshots/m2-catalog.png) · [创建后的回复](../artifacts/screenshots/m2-new-answer.png)。|
|只读任务与可控任务|M1 只读页能查看关联对话与任务记录。暂停计划原先仍显示下次执行，暂停标签重复。已去掉误导内容，启停计划与立即运行分开。|[原只读页](../artifacts/screenshots/m1-readonly.png) · [深色任务](../artifacts/screenshots/tasks-dark.png) · [暂停后手动运行](../artifacts/screenshots/m3-task-run.png)。|
|文件附件|从环境 b0a1 调用 Android 文档选择器，选择 19 字节文本文件。系统选择器返回后处于重连中，文件留在草稿，发送禁用。恢复并提交后依次看到等待消息回执和电脑已接收。最终气泡保留宿主返回的文件名。当前消息只提供显示名，缺少足以区分原始文件名和宿主生成前缀的信息，不能安全地删掉形似 paste-UUID 的部分。|[附件菜单](../artifacts/screenshots/attachment-choice.png) · [系统选择器](../artifacts/screenshots/pick-file2.png) · [重连中的草稿](../artifacts/screenshots/attachment.png) · [等待回执](../artifacts/screenshots/avatar-file.png) · [提交后结果](../artifacts/screenshots/attachment-result.png)。|
|大目录和文本分页|目录有 1,500 个文件，宿主最多返回先遍历到的 1,000 条再排序，旧版首行显示第 8 号文件。已把截断提示移至搜索框下方。770,000 字节的文件首次加载 65,536 字节，再次加载至 131,070 字节。选中首行并引用，原话题的输入区出现文件名、行号与原文，未自动发送。|[原目录](../artifacts/screenshots/large-dir.png) · [首次读取](../artifacts/screenshots/large-text.png) · [第二页选取](../artifacts/screenshots/code-selection.png) · [回到原话题](../artifacts/screenshots/code-quoted.png)。|
|Diff、终端、开发预览|Diff 同时使用行号、增删符号和配色。终端键条紧贴软键盘，能看到输出，右侧按键可横滑。预览首次请求被拒，后续在环境 b0a1 按端口 18405 重试，看到开发服务返回的页面，标题为「交付验证 · A」。|[变更上下文](../artifacts/screenshots/diff-context.png) · [终端](../artifacts/screenshots/terminal-live.png) · [恢复后的输出](../artifacts/screenshots/terminal-resume.png) · [预览拒绝](../artifacts/screenshots/preview-result.png) · [重试成功](../artifacts/screenshots/preview-retry.png)。|
|通知与锁屏|持续活动只显示类别、计数、时间。未开推送时仍有收件箱入口。热启动进入原问题，连接核验时按钮不可用。首轮冷启动只见首页，修正活动路由读取与状态发布的时序后，可进入环境 0480 的原问题。|[通知设置](../artifacts/screenshots/activity-settings.png) · [通知栏](../artifacts/screenshots/ongoing.png) · [热启动](../artifacts/screenshots/hot2.png) · [首次冷启动](../artifacts/screenshots/notice-open2.png) · [重试前通知](../artifacts/screenshots/cold-before.png) · [重试进入原问题](../artifacts/screenshots/cold-verified.png)。系统持续活动的结果与远程推送分别验收。|
|桌面小组件|Android 桌面显示类别、计数、更新状态及时间，没有项目名和问题正文。点击活动项进入环境 b0a1 的原话题。空闲状态此前显示打开收件箱，实际动作只打开应用，已调整文字。|[桌面](../artifacts/screenshots/widget-busy.png) · [活动目标](../artifacts/screenshots/widget-target.png)。|
|深色、长中文与放大字体|430 dp 首页长标题按行省略，在详情中可查看原文。放大字号时首页行高随内容增长，设备入口、导航保持可见。App 手动切深色后系统三键栏曾为浅色，已接入系统栏明暗切换。|[430 dp 深色](../artifacts/screenshots/dark430.png) · [放大字体](../artifacts/screenshots/large-type.png)。[升级后主题与系统栏](../artifacts/screenshots/final-upgrade.png)均保持深色。|
|平板与旋转|宽屏使用导航栏、目录、详情三部分，竖屏保留话题与定位高亮。后续补充选中行着色，按安全区后实际可用宽度计算。列表占 300 至 360 dp，详情不足 420 dp 时退回单列。|[双栏](../artifacts/screenshots/tablet-conversation.png) · [旋转后](../artifacts/screenshots/tablet-portrait.png)。选中行着色已写入代码，宽度规则经自动化测试。|

## 可重复的检查

在手机仓库根目录运行下列命令。UI 测试只读合成数据，不需要真实账号。

```sh
npm run typecheck
npx tsx --test 'src/ui/*.test.ts' 'src/development/diff.test.ts'
npx tsx src/ui/feed.bench.ts
npx tsx src/ui/markdown.bench.ts
```

本轮类型检查通过，界面测试 21 项、开发工具测试 8 项通过。覆盖宿主分区、过期请求、重复通知、同名设备、撤权、断线队列、Bot 事项与系统消息、旋转布局、Markdown 分段、链接限制、浅深色对比度、文件分页版本、Git 中文路径、空删除范围、引用代码和开发工具授权。打开聊天菜单时按对话解析工作目录，核对终端与开发预览各自的授权。进入目标后重新检查。目录无法核验时保留重试入口，文件与只读输出单独可用。色板检查使用相对亮度公式，正文与主要按钮文字至少 4.5∶1，输入边界至少 3∶1。实机合成、增强对比模式和系统读屏仍需单独验证。

## 性能记录

Node.js v26.0.0，单位毫秒。首页比较每次草稿变化后重算聚合与复用目录快照，预热 15 次，取 30 次。长回复采用相同解析器，比较每次从头解析与仅更新未完结末段，每批增加 16 个 UTF-16 单元，预热 20 次，取 100 次并逐次校验输出一致。代码块、表格和文本使用原生组件，已完成段落保持引用稳定。

|合成输入|原 p50|优化后 p50|原 p95|优化后 p95|
|---|---:|---:|---:|---:|
|两机各 100 条话题|0.0243|0.0030|0.0440|0.0085|
|两机各 1,000 条话题|0.1110|0.0027|0.1985|0.0040|
|两机各 10,000 条话题|1.5786|0.0062|10.2845|0.0132|
|1 万字符的分段回复|0.0572|0.0104|0.0959|0.0170|
|5 万字符的分段回复|0.2496|0.0440|0.5377|0.0800|
|20 万字符的分段回复|1.2732|0.9330|6.8930|3.8620|

这些数字仅衡量 JavaScript 计算开销。超长单一代码块仍需重新布局。设备帧率、内存峰值、触摸响应和端到端延迟需要单独取证。

### 聊天输入期间的列表更新

话题、Bot、定位锚点、待回答列表与回执按相应数据变化重新计算。对待核对的消息从窗口最新端开始查找，全部编号匹配后停止。输入新草稿时，未变更的回执组件复用上次渲染结果。以上是代码审查结论，未单独采集本次调整的真机帧耗时。

### 目录滚动

Android 16 模拟器在主机同时进行编译时采集 54 帧，原版大目录帧耗时 p50 为 150 毫秒，p95 为 300 毫秒，PSS 为 167,801 KiB。这个样本暴露明显卡顿，同时受到主机负载干扰。后续将普通文件行简化为单个原生文本节点，目录保留文件夹图标，采用稳定回调与定高测量。大字号和带完整路径的搜索结果仍使用自适应高度。在同一台 AVD 的 390 dp 窗口以相同手势复测，采集 140 帧，P50 为 61 毫秒，P95 为 81 毫秒，PSS 为 141,527 KiB。[帧统计](evidence/list-gfx-after.txt)中卡顿帧仍有 95 个，主机编译负载有区别，不能据此认定已达到真机流畅度。

### 整机补测

- 回执查询时的[旧界面](../artifacts/screenshots/case-result2.png)将原文显示两遍。[修复后](../artifacts/screenshots/r5-question.png)只显示一份已同步消息和独立核对入口。等待旧轮自动查询结束后答复，程序自动取得[原始回执与模型结果](../artifacts/screenshots/r5-auto-confirm.png)。
- [系统相册](../artifacts/screenshots/camera-allow.png)无照片时取消，不产生附件。模拟相机使用[单次权限](../artifacts/screenshots/camera-select.png)，返回[照片草稿](../artifacts/screenshots/camera-ready.png)后点击发送，[B 的 Bot 确认收到](../artifacts/screenshots/camera-ok.png)。图片为 AVD 合成测试图。
- 320 dp、字号 200% 的[实际输入](../artifacts/screenshots/big-typing.png)显示输入、附件、听写和发送操作。[空态中文提示](../artifacts/screenshots/big-chat.png)曾换行后裁掉第二行，窄屏和大字改用短提示。[1.0.3 同尺寸复拍](../artifacts/screenshots/final-large-chat.png)显示完整。实体输入法与读屏仍需单独验证。

## 待补验证

- Android 实体设备上的 TalkBack、200% 字号与输入法同时使用、外接键盘焦点、系统高对比与折叠屏铰链避让。
- 实际相机、语音及相册权限的完整流程，尤其是取消授权和大附件失败时的恢复。
- iOS 与 iPadOS 的安全区、边缘返回、VoiceOver、系统键盘、实时活动和 APNs。共享页面和平台条件分支不能代替系统验收。

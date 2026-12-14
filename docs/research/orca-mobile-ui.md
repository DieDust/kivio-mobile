# Orca 手机界面源码审查

以下 Kivio 实现观察对应[改版前的 1.0.4 源码快照](../../artifacts/kivio-mobile-1.0.4-source.tar.gz)。本地模块链接指向当前工作区，改版结果请看[同场景实图](../ui-1.0.5.html)。

2026-12-14 · [Orca 固定版本 deded5c5](https://github.com/stablyai/orca/tree/deded5c5d2103a7767131925990b919d3e275fc0/mobile) · [Kivio Mobile 1.0.4 构建 8 的既有截图与测试条件](../ui-1.0.4.md)

[Orca 官方说明](https://orca.dev/docs/mobile)列出 iOS 和 Android 两端。本次沿原生端路由和组件调用阅读源码，排除 Web 专用分支。未运行 Orca，以下数值来自样式或计算，不能证明商店包的实际显示和性能。

**优先改三处。** 首页让问题先于设备名进入视线，工作台让用户看见上次做到哪一步，对话明确此刻能够提交的内容。三处都需要按数据状态决定哪些控件和文字值得占位置。

## 首页与 Bots

[入口](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/app/index.tsx#L1-L3)默认打开 Feed。[五个标签](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/home/tabs/home-tabs.ts#L4-L6)首次访问才挂载，之后保留页面和滚动位置。Android 在其他主标签按系统返回先回 Feed。浮动语音控件按当前页面实测的底栏和搜索栏总高避让。[页面状态与返回处理](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/home/MobileHomeScreen.tsx#L69-L113)

[Feed](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/home/tabs/MobileHomeFeedTab.tsx#L112-L158)汇总 Bots、活跃 Agent、电脑和任务。两个预览区上限相同，行为各有理由。

- **Bots** 按是否需要用户处理、最近活动、名称和稳定键[依次排序](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/home/bots/home-bot-rows.ts#L75-L82)。[前三行](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/home/MobileHomeBots.tsx#L10-L50)里同名且来源不同才给普通 Bot 补电脑名。总数超过三条才显示全部入口。[待处理数紧跟名称，未读、离线和暂停分别传给行组件](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/home/bots/MobileHomeBotRow.tsx#L78-L97)。完整 Bots 页根据[筛选前的来源分布](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/home/tabs/MobileHomeBotsTab.tsx#L144-L153)决定是否分组，搜索只剩一台电脑时仍能看见[原组标题](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/home/tabs/MobileHomeBotsTab.tsx#L223-L238)。
- **Active** 只预览需处理和工作中的 Agent，通往范围更大的 Agents 页，所以有内容时保留全部入口。慢设备首次响应前，依历史数量最多留三个位置，未收齐时隐藏总数。占位直接用[真实的三种文字样式，并从读屏树隐藏](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/home/MobileHomeActiveAgents.tsx#L16-L39)，可随字号变化。[数量和过渡条件](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/home/MobileHomeActiveAgents.tsx#L60-L89)

**对照 [Kivio 首页](../../artifacts/ui-1.0.4/04-after.png)**　[设备消歧](../../src/ui/catalog.ts)只判断是否存在相同类型的设备。两台笔记本会使不同名称的对象也重复显示电脑名。[首页分区](../../src/ui/home.tsx)只要有内容就配置「查看全部」。建议按同组同名且同设备类型判断重名，基于筛选前的集合保持稳定。保留多设备图标、读屏名称和操作确认中的完整来源。只在有更多行或目标页提供额外功能时展示全部入口。沿用 Kivio 四栏和首页统一待处理数，避免引入 Orca 的[双角标](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/home/MobileHomeScreen.tsx#L316-L326)。

## 工作台与 Agent 行

[Agents 默认按状态分组](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/agents/agent-list-model.ts#L19-L39)，顺序为[需处理、失败、工作中、完成](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/agents/agent-list-model.ts#L85-L102)。[状态分组限于实时数据](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/agents/agent-list-model.ts#L176-L215)。空闲项另存，历史快照按电脑另列，注明最后一次看见的时间。搜索无匹配、未配对、连接中、无电脑在线和确实没有 Agent 各有[不同的空态](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/home/tabs/MobileHomeAgentsTab.tsx#L171-L209)。

| 位置 | 源码中的信息取舍 |
| --- | --- |
| 首行 | 标题与时间基线对齐。标题按会话名、显示名、任务名、提示、代理类型回退。未读字重从 500 增至 600。 |
| 中行 | 等待和工作时优先当前工具，其他状态优先最后回复，快照不展示旧工具。回退提示与标题相同就省略提示。状态和摘要都为空时整行消失。 |
| 末行 | 13 单位的代理或 Bot 图标与来源，右侧留给未读和子任务展开。左侧状态始终对齐第一行。 |

依据为[文案选择](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/agents/agent-list-row-text.ts#L13-L59)、[实际渲染与行距](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/agents/MobileAgentListRows.tsx#L292-L398)及[分组样式](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/home/home-list-styles.ts#L10-L55)。虚拟列表仅组首尾画圆角，内部分隔线从文本列开始。[主题](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/theme/mobile-theme.ts#L259-L318)的页面与组边距均为 16，[主栏标题](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/home/tabs/MobileHomeTabHeader.tsx#L55-L80)字号和行高为 23/27。列表三层分别为 16/21、14/19、13/17。默认字号文字区含上下内边距约为 `9 + 21 + 3 + 19 + 3 + 17 + 10 = 82`，省去中行后约 60。大字模式须允许自然增高。

**对照 [Kivio 工作台](../../artifacts/ui-1.0.4/06-after.png)**　[目录已解析 preview](../../src/core/directory.ts)，[搜索也用它](../../src/ui/catalog.ts)，但[列表副标题](../../src/ui/workspace.tsx)只有来源、代理和新鲜度。用户可能搜到一条记录却看不出命中原因。建议主行保留标题，次行优先真实待答题干，其次是去重后的有效预览，来源另列。没有可靠摘要时省去次行。历史通知只能使用对应事件的内容。离线快照即使带有旧的 running，也应显示上次同步时间并收起实时动画。

## 对话、答题与键盘

[会话页](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/session/MobileSessionActiveContent.tsx#L328-L350)挂载[原生聊天层](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/session/native-chat/MobileNativeChatOverlayVisibility.tsx#L16-L35)，首次显示后保留子树。沿[实际渲染入口](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/session/native-chat/MobileNativeChatOverlay.tsx#L283-L294)可见，底部将待答提示、输入锁定、发送错误、离线队列、问题卡和普通输入框[分开渲染](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/session/native-chat/MobileNativeChatView.tsx#L315-L365)。

1. 输入框已有焦点、文字、附件或正在听写时，[新问题先折叠](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/session/native-chat/input/prompts/use-mobile-native-chat-prompt-slot.ts#L47-L73)。[每个问题独立记录](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/session/native-chat/input/prompts/use-mobile-prompt-typing-deferral.ts#L6-L32)，失焦也不会突然弹开。
2. 展开可回答的问题时，[主动让普通输入框失焦](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/session/native-chat/input/prompts/use-mobile-native-chat-prompt-input-owner.ts#L7-L37)，保留挂载和草稿。听写中、只能在终端回答等情况另行处理。Ask 按题推进，[选「其他」或纯文本题才出现输入框](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/session/native-chat/input/prompts/MobileNativeChatAsk.tsx#L341-L386)，[主按钮随进度变更](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/session/native-chat/input/prompts/MobileNativeChatAsk.tsx#L415-L428)。
3. [空闲且无草稿、无附件、无警告时收成单行](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/session/native-chat/composer/MobileNativeChatComposer.tsx#L255-L270)，[收起模式选择](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/session/native-chat/composer/MobileNativeChatComposer.tsx#L337-L367)。固定底边，按实测目标高度做 200 ms 过渡，淡入 150 ms，减弱动态时跳过高度动画，右侧按实际按钮宽度留位。[测量实现](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/session/native-chat/composer/field/use-mobile-native-chat-composer-collapse.ts#L16-L92)
4. [键盘订阅](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/platform/keyboard/keyboard-occlusion.ts#L10-L79)分开记录可见性和遮挡高度。iOS 使用 will 事件并追踪键盘框变化，显式收起后忽略迟到的高度。Android 监听 did 事件。两端不能按同一时序猜测输入框何时完成布局。

**对照 [Kivio 待答页](../../artifacts/ui-1.0.4/08-after.png)**　[多题和允许自填的输入框同时展开](../../src/ui/interaction.tsx)，[普通消息栏的隐藏条件](../../src/ui/conversation.tsx)依赖软键盘和答题焦点。只点选项或使用硬件键盘时会保留[另一组消息操作](../../src/ui/conversation.tsx)。建议按当前问题和用户意图切换输入区，保留原草稿，允许折回消息。停止本轮须与发送独立，符合 [Kivio 轮次要求](../prd/mobile/03-mobile-design.md#L145)，不采用 [Orca 的按钮替换条件](https://github.com/stablyai/orca/blob/deded5c5d2103a7767131925990b919d3e275fc0/mobile/src/session/native-chat/composer/field/mobile-native-chat-composer-layout.ts#L1-L18)。

## 下一轮应复测的操作

- 两台同类设备有同名和不同名对象。搜索、清空、延迟加载后仍能辨别来源，点击设备图标不会进入对话。
- 搜索仅命中预览的词。断开一台正在工作的电脑，确认旧状态不会伪装成实时进度，另一台仍可操作。
- 先写草稿再收到多题请求，切换选择题、自填和原消息。用 320 dp、200% 字号、硬件键盘及 iOS 交互收键盘分别复测，检查输入焦点、提交目标、草稿和滚动位置。

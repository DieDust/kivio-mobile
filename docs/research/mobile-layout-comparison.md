# Kivio Mobile 手机排版对照研究

最影响手机体验的是重要信息出现得太晚、按钮占住了多行文字的宽度，以及键盘把当前操作挤出视口。T3 Code 最适合做主参考，它把状态与标题对齐，并根据草稿实测宽度切换输入布局。DSH Go 适合参考一轮工作中问题、过程和结果之间的留白。RikkaHub 则展示了长文本编辑和工具审批如何共存。建议保留 Kivio 的四个入口与跨设备视角，先试排工作台、输入框和提问区。

2026-12-14 · Kivio Mobile 1.0.5（10）。本地证据来自当前布局源码及既有 Android 16 模拟器截图，含约 411 × 914 dp 常规竖屏和 320 × 640 dp、200% 字号场景。公开证据为三个项目的指定提交和官方展示图。未安装第三方应用，未在 iOS 上复测。

排版现象有代码或截图支持，判断可信度高。改版收益仍需原型验证。下文以触发场景描述影响范围，没有线上频率、转化或满意度数据。不同平台的字号与行高只比较设计基准，不能直接视为物理尺寸。

产品约束见 [移动端设计 PRD](../prd/mobile/03-mobile-design.md)。首页、Bots、工作台、任务面向所有已授权电脑。下文均为研究建议，未改应用。

## 参考范围

### T3 Code · [7353c37b](https://github.com/pingdotgg/t3code/tree/7353c37b3e81a04acd9159c8816b57d0d3eefc21)

首选参考。远程开发的任务和 Kivio 最接近。看会话的行结构、紧凑输入和提问区。 商店第 1 图是项目、标题、分支和机器的三层构图，第 2 图是浅色用户气泡、通栏回答和底部单行输入。当前源码的手机默认行已把项目名、分支移出常驻区。 [官方展示图](https://play.google.com/store/apps/details?id=com.t3tools.t3code)

### DSH Go · [96cfdd97](https://github.com/ccch1mneyyy/dsh-Go/tree/96cfdd9719d2dc82e89c006153ff62948e972ee8)

借鉴过程与结果的间距、完成后折叠和短屏适配。保留 Kivio 跨设备汇总。 仓库的主机切换图中，原生聊天把当前主机放在标题下，过程摘要独占一行，正文直接落在背景上，生成文件和代码改动另列。按当前主机切换的模式不适合 Kivio 的多机收件箱。 [官方展示图](https://github.com/ccch1mneyyy/dsh-Go/blob/96cfdd9719d2dc82e89c006153ff62948e972ee8/docs/assets/f-remote-zh-light.webp)

### RikkaHub · [526cc33d](https://github.com/rikkahub/rikkahub/tree/526cc33d97ae9c514157c20ebac0ade4d3f5e071)

借鉴长文本编辑和工具审批的可见性。会话抽屉和可选 IM 列表要分开看。 商店第 3、4 图将文字和底栏控件分层，长回答和短回答使用同一阅读列。商店画面受版本和设置影响，默认行为以源码的路由和偏好为准。 [官方展示图](https://play.google.com/store/apps/details?id=me.rerere.rikkahub)

## 先看哪几处

| 顺序 | 场景 | 影响 | 验证重点 |
| --- | --- | --- | --- |
| 1 · 会话列表 | 浏览工作台，尤其是多台电脑和大字号并用时 | 高 | 把待办状态留在标题旁 |
| 2 · 消息输入 | 回复长句、粘贴代码或用大字号打字时 | 高 | 长草稿需要整行宽度 |
| 3 · 回答与审批 | Agent 提问，尤其是自填答案、多选及软键盘出现时 | 高 | 让问题和提交动作待在一起 |
| 4 · 消息与过程 | 阅读多轮回答、连续工具调用、失败和生成结果时 | 中 | 用间距划分轮次，把过程和结论分开 |
| 5 · 首页与任务 | 返回首页、复查多个完成事件或查看任务运行详情时 | 中 | 让结果比记录更容易被看见 |

## 01　把待办状态留在标题旁

Kivio 已让状态替换时间。问题出在窄屏重排时，通用列表先放完整摘要和来源，最后才排右侧状态。用户要读完一段文字，才知道该接手哪条对话。

**本地证据**

- [大字工作台 · 320 dp · 200% 字号](../../artifacts/ui-audit-10/11e-search-facet-sm.png)　首条占列表可见高度约 75%。标题 2 行、预览 3 行、来源 1 行，最后才是“需要回答”。
- [常规工作台 · 约 411 dp · 常规字号](../../artifacts/ui-audit-10/09e-multi-list-sm.png)　两个标题相同。预览之后的设备尾码能区分来源，右侧电脑图标形状相同。
- [同名 Bots · 约 411 dp · 常规字号](../../artifacts/ui-audit-10/09i-multibots-sm.png)　两个 Bot 名字相同，头像颜色和末行的设备尾码不同。设备名应该和名称一起被扫到。

本地实现　[workspace.tsx · 79–131](../../src/ui/workspace.tsx#L79-L131) / [kit.tsx · 641–719](../../src/ui/kit.tsx#L641-L719)

**开源实现**

- **T3 Code**　手机首层默认放项目图标、标题、时间。状态可替换时间，标题最多两行。下层可放环境、PR 与 Agent，起点和标题对齐。布局可以自定义。 [手机默认值](https://github.com/pingdotgg/t3code/blob/7353c37b3e81a04acd9159c8816b57d0d3eefc21/packages/client-runtime/src/threadRowLayout.ts#L106-L113) / [实际读取](https://github.com/pingdotgg/t3code/blob/7353c37b3e81a04acd9159c8816b57d0d3eefc21/apps/mobile/src/features/threads/thread-row-layout.ts#L15-L30) / [标题](https://github.com/pingdotgg/t3code/blob/7353c37b3e81a04acd9159c8816b57d0d3eefc21/apps/mobile/src/features/threads/thread-list-v2-items.tsx#L2840-L2848) / [对齐与状态](https://github.com/pingdotgg/t3code/blob/7353c37b3e81a04acd9159c8816b57d0d3eefc21/apps/mobile/src/features/threads/thread-list-v2-items.tsx#L3054-L3117)
- **DSH Go**　原生会话抽屉用单行标题。右侧优先给待处理文字，其次是运行、未读标记。同一主机下，行内无需重复设备名。 [会话行](https://github.com/ccch1mneyyy/dsh-Go/blob/96cfdd9719d2dc82e89c006153ff62948e972ee8/app/lib/ui/shell/drawer/session_tile.dart#L53-L156) / [切换主机](https://github.com/ccch1mneyyy/dsh-Go/blob/96cfdd9719d2dc82e89c006153ff62948e972ee8/app/lib/ui/remote/host_switcher.dart#L90-L155)
- **RikkaHub**　默认聊天用抽屉，置顶、日期分组。可选 IM 模式把头像、单行标题、单行摘要和时间组合起来，运行时用回复状态替换摘要。 [默认入口](https://github.com/rikkahub/rikkahub/blob/526cc33d97ae9c514157c20ebac0ade4d3f5e071/app/src/main/java/me/rerere/rikkahub/RouteActivity.kt#L314-L331) / [抽屉](https://github.com/rikkahub/rikkahub/blob/526cc33d97ae9c514157c20ebac0ade4d3f5e071/app/src/main/java/me/rerere/rikkahub/ui/pages/chat/ChatPage.kt#L193-L261) / [分组](https://github.com/rikkahub/rikkahub/blob/526cc33d97ae9c514157c20ebac0ade4d3f5e071/app/src/main/java/me/rerere/rikkahub/ui/pages/chat/ConversationList.kt#L91-L124) / [可选 IM](https://github.com/rikkahub/rikkahub/blob/526cc33d97ae9c514157c20ebac0ade4d3f5e071/app/src/main/java/me/rerere/rikkahub/ui/pages/home/HomeConversationsTab.kt#L186-L255)

**建议试排**　常规宽度让标题与状态同排。放不下时把状态移到标题前，紧邻设备短名。预览限 1–2 行，完整问题在详情中可读。保留设备独立点击区和离线时的“上次”标记。

**验证方式**　两个同名对话、两台同名电脑、一个待答。无需滚到预览末尾就能选对电脑和待答会话，读屏顺序与视觉顺序一致。

## 02　长草稿需要整行宽度

现有输入框能随内容增高，最多六行，并按可见空间限高。附件、听写和发送三个按钮与多行文字始终同排，换行后按钮上方的空位也无法用来写字。

**本地证据**

- [代码草稿 · 320 dp · 200% 字号](../../artifacts/ui-audit-10/05g-draft-large-sm.png)　光标所在的文本列仍夹在按钮之间，reconcile 被折成 rec 和 oncile。按钮上方的两侧是空的。
- [常规草稿 · 约 411 dp · 常规字号](../../artifacts/ui-audit-10/05f-quoted-sm.png)　即使有五行内容，整段文字都从加号右边开始，两侧始终给按钮让位。
- [键盘弹出 · 320 dp · 200% 字号](../../artifacts/ui-audit-10/06n-history-keyboard-sm.png)　标题与输入框之间只剩约 144 dp 消息高度。固定增加一条工具栏会继续挤压阅读区。

本地实现　[composer.tsx · 229–234](../../src/ui/composer.tsx#L229-L234) / [composer.tsx · 340](../../src/ui/composer.tsx#L340) / [composer.tsx · 434–442](../../src/ui/composer.tsx#L434-L442) / [composer.tsx · 479–559](../../src/ui/composer.tsx#L479-L559) / [kit.tsx · 246](../../src/ui/kit.tsx#L246) / [kit.tsx · 403–410](../../src/ui/kit.tsx#L403-L410)

Android 三键同排且无额外侧向安全区时，文字列约为屏宽减 28 dp 外边距、8 dp 边框与内衬、144 dp 触区。若多行文字独占上排，两侧各用 14 dp 内距替代原 3 dp 内衬，加两侧边框，则约为屏宽减 58 dp。后者是提案推算，实际文字排版还受字体和系统设置影响。

| 屏宽 | 三键同排 | 提案上排 |
| ---: | ---: | ---: |
| 320 dp | 140 dp | 262 dp |
| 360 dp | 180 dp | 302 dp |
| 411 dp | 231 dp | 353 dp |

**开源实现**

- **T3 Code**　测量内容宽高，超过紧凑槽宽或超过约 1.5 倍行高就把编辑区铺到上排，两侧各留 14。保留原紧凑宽度作判断，避免展开后又立即收回。正文最多显示约四行。 [测量与展开](https://github.com/pingdotgg/t3code/blob/7353c37b3e81a04acd9159c8816b57d0d3eefc21/apps/mobile/src/components/ComposerSurface.tsx#L43-L107) / [保留窄宽度](https://github.com/pingdotgg/t3code/blob/7353c37b3e81a04acd9159c8816b57d0d3eefc21/apps/mobile/src/components/ComposerSurface.tsx#L126-L140) / [聊天接入](https://github.com/pingdotgg/t3code/blob/7353c37b3e81a04acd9159c8816b57d0d3eefc21/apps/mobile/src/features/threads/ThreadComposer.tsx#L578-L586)
- **DSH Go**　根据键盘上方高度的 40% 和缩放后行高计算最大行数，限制在 2–6 行。普通窄屏可让模型等控件另起一行，短横屏节省高度。 [行数计算](https://github.com/ccch1mneyyy/dsh-Go/blob/96cfdd9719d2dc82e89c006153ff62948e972ee8/app/lib/ui/chat/composer.dart#L174-L185) / [短屏条件](https://github.com/ccch1mneyyy/dsh-Go/blob/96cfdd9719d2dc82e89c006153ff62948e972ee8/app/lib/ui/chat/chat_screen.dart#L661-L666) / [工具布局](https://github.com/ccch1mneyyy/dsh-Go/blob/96cfdd9719d2dc82e89c006153ff62948e972ee8/app/lib/ui/chat/chat_screen.dart#L2675-L2709)
- **RikkaHub**　文字与操作分层，文本框最多五行，聚焦后可以切换到共享同一草稿的全屏编辑器。适合长提示词。 [输入层次](https://github.com/rikkahub/rikkahub/blob/526cc33d97ae9c514157c20ebac0ade4d3f5e071/app/src/main/java/me/rerere/rikkahub/ui/components/ai/ChatInput.kt#L242-L335) / [全屏编辑](https://github.com/rikkahub/rikkahub/blob/526cc33d97ae9c514157c20ebac0ade4d3f5e071/app/src/main/java/me/rerere/rikkahub/ui/components/ai/ChatInput.kt#L615-L671)

**建议试排**　短句保持现有一排。溢出时上排独占编辑区，按钮移到下排，按键盘上方空间限高。短横屏先收次要工具。保留 48 dp 热区，切换时保持选区、中文输入法组合态和草稿。

**验证方式**　用 320、360、411 dp，标准与 200% 字号反复增删临界字、切键盘和粘贴代码。观察是否反复换排、光标跳动或盖住发送键。

## 03　让问题和提交动作待在一起

题卡激活时已隐藏普通输入框，问题和提交仍在消息列表内，停止与运行状态另排在列表外。小屏输入时，题干、答案和操作难以同时看清。

**本地证据**

- [自填答案 · 约 411 dp · 常规字号](../../artifacts/ui-audit-10/06d-typed-sm.png)　题卡内已经有提交按钮，底部另起一行显示 Waiting 和停止本轮。两块都在描述同一次等待。
- [大字自填 · 320 dp · 200% 字号](../../artifacts/ui-audit-10/06i-large-custom-sm.png)　键盘上方露出选项和自填框，当前视口看不见题干与提交。这一帧不能证明滚动后也不可达。

本地实现　[conversation.tsx · 863–926](../../src/ui/conversation.tsx#L863-L926) / [interaction.tsx · 180–212](../../src/ui/interaction.tsx#L180-L212) / [interaction.tsx · 451–481](../../src/ui/interaction.tsx#L451-L481)

**开源实现**

- **T3 Code**　有待答问题时隐藏普通编辑区。问题区按键盘、顶栏和重叠量限高，选项可滚动，收起、提交和停止位于滚动区外。审批有独立分支。 [模式切换](https://github.com/pingdotgg/t3code/blob/7353c37b3e81a04acd9159c8816b57d0d3eefc21/apps/mobile/src/features/threads/ThreadDetailScreen.tsx#L1079-L1088) / [面板接入](https://github.com/pingdotgg/t3code/blob/7353c37b3e81a04acd9159c8816b57d0d3eefc21/apps/mobile/src/features/threads/ThreadDetailScreen.tsx#L2015-L2055) / [限高](https://github.com/pingdotgg/t3code/blob/7353c37b3e81a04acd9159c8816b57d0d3eefc21/apps/mobile/src/features/threads/pendingUserInputLayout.ts#L10-L27) / [操作行](https://github.com/pingdotgg/t3code/blob/7353c37b3e81a04acd9159c8816b57d0d3eefc21/apps/mobile/src/features/threads/PendingUserInputCard.tsx#L350-L401)
- **DSH Go**　题卡负责选择和补充文字。只在单个请求、单题且无附件或引用等约束下，让普通输入作为回答，并提示当前发送目标。 [题卡](https://github.com/ccch1mneyyy/dsh-Go/blob/96cfdd9719d2dc82e89c006153ff62948e972ee8/app/lib/ui/chat/widgets/question_card.dart#L162-L227) / [判断](https://github.com/ccch1mneyyy/dsh-Go/blob/96cfdd9719d2dc82e89c006153ff62948e972ee8/app/lib/ui/chat/chat_screen.dart#L919-L937) / [输入提示](https://github.com/ccch1mneyyy/dsh-Go/blob/96cfdd9719d2dc82e89c006153ff62948e972ee8/app/lib/ui/chat/chat_screen.dart#L2695-L2710)
- **RikkaHub**　工具链折叠时仍展示从首个待审批起的后续步骤。用户无需先发现折叠入口，才能看见需要自己处理的请求。 [可见数量](https://github.com/rikkahub/rikkahub/blob/526cc33d97ae9c514157c20ebac0ade4d3f5e071/app/src/main/java/me/rerere/rikkahub/ui/components/message/ChatMessage.kt#L354-L381) / [操作控件](https://github.com/rikkahub/rikkahub/blob/526cc33d97ae9c514157c20ebac0ade4d3f5e071/app/src/main/java/me/rerere/rikkahub/ui/components/message/ChatMessageTools.kt#L185-L259)

**建议试排**　将当前问题放在输入位置，题目与选项可滚，提交固定在面板底部。收起后保留“继续回答”。停止为次操作，避免和提交等权。授权仍要看设备、对象、风险和明确的文字复核。

**验证方式**　自填时看得见答案和提交，收起可查历史，重新打开答案仍在。提交后区分“等待电脑确认”和“电脑已收到”。授权与普通消息不共用发送动作。

## 04　用间距划分轮次，把过程和结论分开

正文和气泡比例已经接近参考项目。Kivio 按单条消息设置内边距，工具入口会报告次数和失败数。长任务更需要看清一轮从哪开始、正在做什么、最后得到什么。

**本地证据**

- [普通回答 · 约 411 dp · 常规字号](../../artifacts/ui-audit-10/04c-chat-sm.png)　右侧浅底气泡、通栏回答、弱化时间，已经有清楚的左右关系。短对话留白来自内容少。
- [工具与提问 · 约 411 dp · 常规字号](../../artifacts/ui-audit-10/06d-typed-sm.png)　“1 个工具调用”说明了数量。要了解是哪一步，仍需展开。

本地实现　[kit.tsx · 252–257](../../src/ui/kit.tsx#L252-L257) / [conversation.tsx · 132–141](../../src/ui/conversation.tsx#L132-L141) / [conversation.tsx · 194–222](../../src/ui/conversation.tsx#L194-L222)

**开源实现**

- **T3 Code**　正文令牌 16/23，Kivio 为 16/24。普通单栏最小水平留白 16，用户气泡上限为内容宽度的 85%。折叠行可显示运行时间、摘要及加载错误。 [字号](https://github.com/pingdotgg/t3code/blob/7353c37b3e81a04acd9159c8816b57d0d3eefc21/apps/mobile/src/lib/typography.ts#L1-L11) / [内容宽度](https://github.com/pingdotgg/t3code/blob/7353c37b3e81a04acd9159c8816b57d0d3eefc21/apps/mobile/src/features/threads/ThreadFeed.tsx#L3619-L3631) / [过程摘要](https://github.com/pingdotgg/t3code/blob/7353c37b3e81a04acd9159c8816b57d0d3eefc21/apps/mobile/src/features/threads/ThreadFeed.tsx#L2065-L2109)
- **DSH Go**　原生默认气泡上限 82%，回答平铺。换轮 24、同轮 8、卡片前 12、脚注前 4、相邻过程行额外间距 0。连续至少 3 次普通工具调用成组，正常完成可再收起整轮过程，保留结果。 [尺寸](https://github.com/ccch1mneyyy/dsh-Go/blob/96cfdd9719d2dc82e89c006153ff62948e972ee8/app/lib/themes/theme_pack.dart#L984-L999) / [间距](https://github.com/ccch1mneyyy/dsh-Go/blob/96cfdd9719d2dc82e89c006153ff62948e972ee8/app/lib/ui/chat/chat_list.dart#L1450-L1460) / [工具分组](https://github.com/ccch1mneyyy/dsh-Go/blob/96cfdd9719d2dc82e89c006153ff62948e972ee8/app/lib/ui/chat/chat_rows.dart#L236-L261) / [折叠规则](https://github.com/ccch1mneyyy/dsh-Go/blob/96cfdd9719d2dc82e89c006153ff62948e972ee8/app/lib/ui/chat/chat_rows.dart#L177-L201) / [保留结果](https://github.com/ccch1mneyyy/dsh-Go/blob/96cfdd9719d2dc82e89c006153ff62948e972ee8/app/lib/ui/chat/chat_rows.dart#L320-L380) / [折叠偏好](https://github.com/ccch1mneyyy/dsh-Go/blob/96cfdd9719d2dc82e89c006153ff62948e972ee8/app/lib/state/settings_state.dart#L24-L27)
- **RikkaHub**　普通聊天外侧留 16 dp，Markdown 内再留 4 dp，与 Kivio 的 20 dp 基本一致。段距随字号变化。默认卡片收起后保留末两步，若有待审批则从第一个待审步骤起全留。 [列表](https://github.com/rikkahub/rikkahub/blob/526cc33d97ae9c514157c20ebac0ade4d3f5e071/app/src/main/java/me/rerere/rikkahub/ui/pages/chat/ChatList.kt#L343-L379) / [段距与边距](https://github.com/rikkahub/rikkahub/blob/526cc33d97ae9c514157c20ebac0ade4d3f5e071/app/src/main/java/me/rerere/rikkahub/ui/components/richtext/Markdown.kt#L150-L216) / [默认样式](https://github.com/rikkahub/rikkahub/blob/526cc33d97ae9c514157c20ebac0ade4d3f5e071/app/src/main/java/me/rerere/rikkahub/data/datastore/Settings.kt#L162-L206) / [末两步](https://github.com/rikkahub/rikkahub/blob/526cc33d97ae9c514157c20ebac0ade4d3f5e071/app/src/main/java/me/rerere/rikkahub/ui/components/message/ChatMessage.kt#L298) / [审批例外](https://github.com/rikkahub/rikkahub/blob/526cc33d97ae9c514157c20ebac0ade4d3f5e071/app/src/main/java/me/rerere/rikkahub/ui/components/message/ChatMessage.kt#L354-L381)

**建议试排**　先沿用 16/24 正文、20 dp 侧距、85% 气泡。以 24/8/4 试排换轮、同轮与脚注。运行时展示可核实的最近一步，成功后收起过程。失败、待审批和交付结果保持可见。

**验证方式**　逐一检查短问答、长 Markdown、连续工具、失败及有附件的结果。展开和收起时保住当前阅读位置，不重复展示同一步。

## 05　让结果比记录更容易被看见

首页按通知逐条展示，设备和事件很容易重复。任务详情先显示触发、执行和步骤，用户得一路找结果。相似标题在视觉上过于突出，而真正的差别常常是某次运行的结论和来源。

**本地证据**

- [最近结果 · 约 411 dp · 常规字号](../../artifacts/ui-audit-10/09h-home-sm.png)　五条记录只有两个不同标题。三条同名检查各自带有绿勾、已完成、时间和设备，但看不出每次检查的不同。
- [大字首页 · 320 dp · 200% 字号](../../artifacts/ui-audit-10/11d-shown-sm.png)　待办卡占内容区约 74%。问题三行，下面的完整来源串用了四行。
- [运行详情 · 约 411 dp · 常规字号](../../artifacts/ui-audit-10/09j-tasks-dual-sm.png)　触发、执行、结果与交付都用相同级别的标题。结果在两组时间之后，manual、Succeeded 混在中文文案里。
- [大字按钮 · 320 dp · 200% 字号](../../artifacts/ui-audit-10/08a-task-detail-sm.png)　“恢复计划”的最后一个字单独换行。并排按钮可用宽度不足。

本地实现　[feed.ts · 85–103](../../src/ui/feed.ts#L85-L103) / [home.tsx · 195–250](../../src/ui/home.tsx#L195-L250) / [home.tsx · 285–328](../../src/ui/home.tsx#L285-L328) / [tasks.tsx · 450–469](../../src/ui/tasks.tsx#L450-L469) / [tasks.tsx · 633–701](../../src/ui/tasks.tsx#L633-L701)

**开源实现**

- **T3 Code**　首页能按状态显示工作中、稍后处理及已收尾的分组。分组按偏好启用或收起。可借鉴将当前工作与历史分开。 [分组渲染](https://github.com/pingdotgg/t3code/blob/7353c37b3e81a04acd9159c8816b57d0d3eefc21/apps/mobile/src/features/home/HomeScreen.tsx#L738-L784) / [分组偏好](https://github.com/pingdotgg/t3code/blob/7353c37b3e81a04acd9159c8816b57d0d3eefc21/apps/mobile/src/features/threads/use-thread-list-v2-shelf-preferences.ts#L11-L24)
- **DSH Go**　完成后可把过程折成摘要，保留最终回答和独立结果卡。映射到任务详情时，可把执行记录放在结果后。 [过程与输出](https://github.com/ccch1mneyyy/dsh-Go/blob/96cfdd9719d2dc82e89c006153ff62948e972ee8/app/lib/ui/chat/chat_rows.dart#L320-L380) / [展开锚定](https://github.com/ccch1mneyyy/dsh-Go/blob/96cfdd9719d2dc82e89c006153ff62948e972ee8/app/lib/ui/chat/widgets/turn_process.dart#L149-L192)
- **RikkaHub**　会话抽屉用置顶和时间分段。短屏时头部随列表一起滚动，给正文腾出高度。适用于 Kivio 的长列表和筛选页。 [短屏判断](https://github.com/rikkahub/rikkahub/blob/526cc33d97ae9c514157c20ebac0ade4d3f5e071/app/src/main/java/me/rerere/rikkahub/ui/pages/chat/ChatDrawer.kt#L187-L189) / [短屏头部](https://github.com/rikkahub/rikkahub/blob/526cc33d97ae9c514157c20ebac0ade4d3f5e071/app/src/main/java/me/rerere/rikkahub/ui/pages/chat/ChatDrawer.kt#L301-L320) / [时间分组](https://github.com/rikkahub/rikkahub/blob/526cc33d97ae9c514157c20ebac0ade4d3f5e071/app/src/main/java/me/rerere/rikkahub/ui/pages/chat/ConversationList.kt#L91-L124)

**建议试排**　首页首先保留待答问题和可区分的设备。仅对同设备、同会话的连续成功事件尝试合并，保留展开和全部历史。任务详情先给执行状态、输出或错误、交付状态及原对话，再列时间和编号。中文界面翻译已知状态。

**验证方式**　同名但不同设备的结果不能合并，失败和待办不被吞掉。执行成功不推断为已送达。没有证据支持的结果摘要留空。放大字体后按钮文案能读完整。

## 验证顺序

- **第一周 · 先验证三处**　在同一组长标题、双设备和长草稿下，比较状态前置、按内容换排、题卡底部固定提交。任务按钮按可用宽度改纵排，已知状态使用当前语言。
- **本季度 · 通过验证后推广**　按会话轮次定义间距和收纳条件，在首页、Bots、工作台复用标题与来源顺序。运行详情先展示结论，再放过程。跨设备同名项目必须能区分。
- **需要另行研究**　测试短横屏、iOS 键盘、中文输入法组合态、读屏和大字体。用同名设备的找会话任务记录误选、滚动和首次正确提交，单独比较合并完成事件是否导致漏看。

截图与图文对照页在本地 artifacts 目录，仓库未包含时可按以上场景复测。所有外部源码链接定位到本次读取的提交。

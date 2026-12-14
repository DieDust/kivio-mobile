# T3 Code 移动端排版对照

以下 Kivio 实现观察对应[改版前的 1.0.4 源码快照](../../artifacts/kivio-mobile-1.0.4-source.tar.gz)。本地模块链接指向当前工作区，改版结果请看[同场景实图](../ui-1.0.5.html)。

对照 [Kivio 1.0.4 构建 8](../ui-1.0.4.md) 的 Android 实图，390 × 844 dp、3 倍像素、默认字号。T3 依据源码快照 `c7f502c1`，未运行其安装包。下文目标值用于下一轮排版验证。

**两边的字号已经很近。** [Kivio](../../src/ui/kit.tsx) 正文 16/24、辅助 13/18、大标题 26/32，[T3](https://github.com/pingdotgg/t3code/blob/c7f502c1d82e10e790f0950a798e0157e573dd36/apps/mobile/src/lib/typography.ts#L1-L11) 分别为 16/23、13/17、26/32。最值得改的是第一眼读到什么、文字从哪里开始，以及待答时哪些控件该让位。

## 工作台 · 让视线先落在会话标题上

T3 的 [Home 路由](https://github.com/pingdotgg/t3code/blob/c7f502c1d82e10e790f0950a798e0157e573dd36/apps/mobile/src/Stack.tsx#L587-L615) 在 [Android](https://github.com/pingdotgg/t3code/blob/c7f502c1d82e10e790f0950a798e0157e573dd36/apps/mobile/src/features/layout/workspace/WorkspaceRootScreen.android.tsx#L69-L85) 和 [iOS](https://github.com/pingdotgg/t3code/blob/c7f502c1d82e10e790f0950a798e0157e573dd36/apps/mobile/src/features/layout/workspace/WorkspaceRootScreen.tsx#L189-L202) 的 threads 分页都进入 [HomeRouteScreen](https://github.com/pingdotgg/t3code/blob/c7f502c1d82e10e790f0950a798e0157e573dd36/apps/mobile/src/features/home/HomeRouteScreen.tsx#L230-L244)，再渲染 [ThreadListV2Row](https://github.com/pingdotgg/t3code/blob/c7f502c1d82e10e790f0950a798e0157e573dd36/apps/mobile/src/features/home/HomeScreen.tsx#L766-L783)。这页最接近 Kivio 的「最近」。

- [旧 PRD 的商店图](../prd/mobile/03-mobile-design.md#L13-L18) 把项目放在标题上方。沿 [移动端偏好](https://github.com/pingdotgg/t3code/blob/c7f502c1d82e10e790f0950a798e0157e573dd36/apps/mobile/src/features/threads/thread-row-layout.ts#L15-L30) 追到 [共享默认配置](https://github.com/pingdotgg/t3code/blob/c7f502c1d82e10e790f0950a798e0157e573dd36/packages/client-runtime/src/threadRowLayout.ts#L106-L113)，当前默认首行是项目图标、可换行标题、时间，下一层是机器、PR 和 Agent。项目名与分支默认收起。[标题可以占两行](https://github.com/pingdotgg/t3code/blob/c7f502c1d82e10e790f0950a798e0157e573dd36/apps/mobile/src/features/threads/thread-list-v2-items.tsx#L2839-L2856)，布局也允许自定义。
- [行内规则](https://github.com/pingdotgg/t3code/blob/c7f502c1d82e10e790f0950a798e0157e573dd36/apps/mobile/src/features/threads/thread-list-v2-items.tsx#L3041-L3108) 让状态替换时间，错误替换标题下的说明。图标和时间对齐标题首行，下一行与标题文字左对齐。[Android 实测首行高度](https://github.com/pingdotgg/t3code/blob/c7f502c1d82e10e790f0950a798e0157e573dd36/apps/mobile/src/features/threads/thread-list-v2-items.tsx#L2734-L2758)，差值超过 0.5 才修正。默认字号下项目图标约 20，机器图标约 13。[Android](https://github.com/pingdotgg/t3code/blob/c7f502c1d82e10e790f0950a798e0157e573dd36/apps/mobile/src/features/threads/thread-list-v2-row-appearance.android.ts#L7-L21) 关闭行分隔线，[iOS](https://github.com/pingdotgg/t3code/blob/c7f502c1d82e10e790f0950a798e0157e573dd36/apps/mobile/src/features/threads/thread-list-v2-row-appearance.ts#L7-L21) 开启。

[工作台实图](../../artifacts/ui-1.0.4/06-after.png) 里，两条同名会话各约 88 dp。设备名、标题、项目与 Agent 分占三层。右侧状态和电脑按钮都居中。[现有行](../../src/ui/workspace.tsx) 已实现状态替换时间，[通用 Row](../../src/ui/kit.tsx) 决定了其余层次。

**建议**　首行标题与「需要回答」对齐。次行写「Kivio · ZMair · 8a4e」，同名时保留设备后缀，默认 Agent 名放详情，非默认或有区分价值时保留。单行标题的普通行试排 64–68 dp，长标题和大字自然增高。把[常驻搜索框](../../src/ui/workspace.tsx)收进标题栏，点开替换标题，空闲时可还给列表约 56 dp。保留「最近／项目／集」和唯一的新建入口。

## 首页 · 让问题比栏目更醒目

[首页实图](../../artifacts/ui-1.0.4/04-after.png) 有三组粗体栏目、三个蓝色跳转、五个电脑图标。待答与 Bot 文字从 x≈64 dp 开始，结果从 x≈48 dp 开始。只有一条待办时，[栏目仍显示「查看全部」](../../src/ui/home.tsx)。真正要回答的「要同时验证 Wi‑Fi 切换到蜂窝网络时的重连吗？」却是第三行灰字。

**建议**　把这句问题提为首行 16 号正文，设备与项目放入 13 号次行。组标题降为 14–15 号中等字重，预览有溢出才出现「查看全部」。保留完整 Bots 入口。三组统一使用 32 dp 前导位和 12 dp 间距，正文左边界均为 60 dp。Bot 保留头像，结果用较小的状态符号居中。设备按钮保留 48 dp 触区，弱化图标，避免压过正文。首页仍按待办、Bot、结果分组，仅借用 T3 的行内对齐规则。

## 对话 · 一个时刻只呈现一个输入目标

[待答实图](../../artifacts/ui-1.0.4/08-after.png) 的问答面板约 285 dp，下面另有 Waiting、红色停止按钮、草稿栏及底部导航。面板顶部至应用底部共约 485 dp，占全屏 57%。「自己输入」与「写下草稿」同屏，[当前逻辑](../../src/ui/conversation.tsx) 要等键盘展开且答案框聚焦才[隐藏普通输入栏](../../src/ui/conversation.tsx)。

T3 [对话详情](https://github.com/pingdotgg/t3code/blob/c7f502c1d82e10e790f0950a798e0157e573dd36/apps/mobile/src/features/threads/ThreadScreenHost.tsx#L114-L127) 按[请求 ID](https://github.com/pingdotgg/t3code/blob/c7f502c1d82e10e790f0950a798e0157e573dd36/apps/mobile/src/features/threads/ThreadDetailScreen.tsx#L1074-L1086)切换，出现问题即[隐藏普通编辑器并保持挂载](https://github.com/pingdotgg/t3code/blob/c7f502c1d82e10e790f0950a798e0157e573dd36/apps/mobile/src/features/threads/ThreadDetailScreen.tsx#L2054-L2098)。[选项可滚动，提交和停止固定在其下](https://github.com/pingdotgg/t3code/blob/c7f502c1d82e10e790f0950a798e0157e573dd36/apps/mobile/src/features/threads/PendingUserInputCard.tsx#L354-L400)。[Android 在布局中预留空间，iOS 采用覆盖层，审批另算](https://github.com/pingdotgg/t3code/blob/c7f502c1d82e10e790f0950a798e0157e573dd36/apps/mobile/src/features/threads/ThreadDetailScreen.tsx#L1172-L1200)。[面板高度](https://github.com/pingdotgg/t3code/blob/c7f502c1d82e10e790f0950a798e0157e573dd36/apps/mobile/src/features/threads/pendingUserInputLayout.ts#L1-L28)扣除键盘、页头、遮挡和 12 点余量后限制为 160–560。

**建议**　待答时直接用问题接管底栏，保留草稿。问题本身做标题，图中单选题改成单选行，选「其他」才展开文本框，多选题保留复选框。提交为唯一主动作，停止保留独立、可识别的次级入口。权限审批继续明确展示对象和决定。普通聊天可参考 [T3 气泡](https://github.com/pingdotgg/t3code/blob/c7f502c1d82e10e790f0950a798e0157e573dd36/apps/mobile/src/features/threads/ThreadFeed.tsx#L3594-L3605) 以内容宽度的 85% 为上限，[编辑器](https://github.com/pingdotgg/t3code/blob/c7f502c1d82e10e790f0950a798e0157e573dd36/apps/mobile/src/components/ComposerSurface.tsx#L44-L84) 按实测宽高换行，至多四行后内部滚动。

**复核**　用同一组数据比对 390 dp 默认字号、320 dp 两倍字号与横屏键盘。重点核对同名设备能否一眼区分、长标题换行后状态是否仍贴首行、普通草稿与答案能否分别恢复。极矮窗口优先保证提交可达，不机械套用 160 点下限。

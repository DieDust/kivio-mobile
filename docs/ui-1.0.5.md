# Kivio Mobile 1.0.5 · 手机界面排版复测

2026-12-14 · 构建 9 · [新版三屏](../artifacts/ui-1.0.5/overview-compare.png) · [六组原图对照](ui-1.0.5.html) · [签名 APK](../artifacts/Kivio-1.0.5-9.apk)

## 三张图里最影响观感的地方

| 界面 | 1.0.4 构建 8 | 1.0.5 构建 9 |
| --- | --- | --- |
| [首页对照](../artifacts/ui-1.0.5/home-compare.png) | 三个蓝色文字入口与三个粗标题反复出现。最重要的问题在最小的灰字里。每个常用 Bot 再重复一遍设备名、头像和两行摘要。 | 待答区用一块浅蓝底，题干从 13/18 提到 19/28。常用 Bot 并排，长摘要进入 Bots 页。同一屏能读完三条最近结果，旧版只露出第一条的开头。 |
| [对话对照](../artifacts/ui-1.0.5/chat-compare.png) | 单选框、空白输入、提交、停止、草稿框、四个底部入口各占一个形状。上方第一条消息已经看不到。 | 用轻灰用户气泡与通栏回复区分说话人。短选项并排，点「其他」才出现自填框。普通编辑区在答题时收起。手机详情用返回键回到来源页。图中能看全前一个问题和回复。 |
| [工作台对照](../artifacts/ui-1.0.5/workspace-compare.png) | 搜索框和灰色分段条叠在一起。每行先读电脑编号，再读标题，最后是重复的项目和代理名。 | 搜索移入顶栏，分段用文字和短下划线。第一行对齐标题与时间或状态，第二行显示题干或消息，末行收纳项目。390 dp 示例中第六条会话完整可见。 |

以上首屏数量取自本轮配对数据，长标题、大字号、更多待处理事项都会改变行数。字号和行高采用 React Native 的逻辑单位。手机的标题、正文、摘要、来源分别用 28/36、16/24、14/21、13/18。列表与聊天正文左右各留 20。导航和行内图标的线宽分别按选中状态和内容层级调整，小图标保留独立触区。

## 视觉取舍的依据

- [T3 Code 列表排版](research/t3-mobile-ui.md)和 [Android 展示图](https://play.google.com/store/apps/details?id=com.t3tools.t3code)提供了标题、时间及次级信息的几种组合。Kivio 采用当前源码默认布局中的首行对齐方式。会话内容用系统中文字体，避免每行都加粗。
- [Orca 列表与输入区](research/orca-mobile-ui.md)和 [Android 展示图](https://play.google.com/store/apps/details?id=dev.orca.app)展示了摘要、来源与动作的不同权重。Kivio 保留多机图标，同名且图标相同时补机器名。问答间距根据选项长度、窗口和字号调整。
- [Apple 排版指南](https://developer.apple.com/design/human-interface-guidelines/typography)强调在字号变化时保持阅读层级。[Google 标签](https://developer.android.com/develop/ui/compose/components/tabs)区分同一内容区的分类和顶层导航。[Microsoft Fluent 按钮](https://fluent2.microsoft.design/components/ios/core/button/usage)强调主要操作的视觉优先级。这里分别用于字阶、页内分类与答题操作。
- [Linear 的移动端改版](https://linear.app/changelog/2025-10-16-mobile-app-redesign)用材质表现前后层次。Kivio 仅在[消息输入区](../artifacts/ui-1.0.5/bot-compare.png)加浅阴影，普通列表保持白底。头像来自[桌面 Kivio 的墨团几何](../scripts/momo.mjs)，预生成 20 套轮廓和眼睛。两台电脑的初始默认角色相同时，用不同颜色辅助辨认。照片、表情和自定义配色按宿主数据展示。

参考产品的依据为公开源码和商店展示图，未安装竞品。字号、色值和排版取舍是本次 Kivio 的设计判断。

## 运行证据

使用 Android 16 模拟器。主图为 390 × 844 dp，原始分辨率 1170 × 2532。用归档源码重建 1.0.4 联调包，在同一实例覆盖为 1.0.5。两台隔离的本地 Host 使用同一组中文测试会话和受控模型回复。两版拍摄时间有差异。对照图由本地图库并排展示两张原图生成，点击图库图片可阅读未缩放截图。

- [深色首页](../artifacts/ui-1.0.5/dark-home.png) · [深色对话](../artifacts/ui-1.0.5/dark-chat.png) · [工作台搜索](../artifacts/ui-1.0.5/search.png) · [退出搜索](../artifacts/ui-1.0.5/restored.png)。点常用 Bot 旁的设备图标进入该宿主详情，点头像打开 Bot 主话题。
- 320 × 640 dp、200% 字号下，[首页](../artifacts/ui-1.0.5/large-home.png)回落为纵列表，[选项](../artifacts/ui-1.0.5/large-chat.png)纵排。[软键盘](../artifacts/ui-1.0.5/large-key.png)弹出后能看见输入内容，[收键盘](../artifacts/ui-1.0.5/large-submit.png)后可提交。小窗标题按一行截断。
- 390 dp 下[选择一起验证](../artifacts/ui-1.0.5/final-choice.png)后[收到后续回复](../artifacts/ui-1.0.5/answered.png)，[首页待答区消失](../artifacts/ui-1.0.5/home-resolved.png)。测试驱动发题请求的 45 秒等待先结束，宿主继续等待。约 136 秒后原宿主存储的 ask_user 记录显示回答成功，另一宿主没有对应记录。[核验信息](evidence/ui-answer9.txt)
- [安装记录](evidence/ui-apk9.txt)确认正式版从 1.0.4 覆盖到 1.0.5，首次安装时间保持一致。[正式版启动](../artifacts/ui-1.0.5/install.png)正常。正式包通过 v2/v3 签名检查，包含 arm64-v8a、armeabi-v7a、x86_64，未嵌入联调证书。联调包和正式包的 Hermes 字节码哈希相同。
- [TypeScript 和 70 项测试](evidence/ui-tests9.txt)通过，[离线图库](evidence/ui-gallery9.txt)在五种宽度验证无横向溢出。[iOS 工程和 Hermes 导出](evidence/ui-apple9.txt)通过。当前环境缺少 iOS Simulator SDK，未在 iPhone 或 iPad 验证这轮界面，也没有生成 IPA。未公开发布。

这一轮结论限于上述视觉和操作路径。还没有实体机触感、读屏、听写或长期弱网实测。前序项目验证范围见[总体报告](verification.md)。

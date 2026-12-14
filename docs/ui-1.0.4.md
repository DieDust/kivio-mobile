# Kivio Mobile 1.0.4 · 界面与交互复测

2026-12-14，Android 构建 8，包名 `app.kivio.mobile`。本次范围是移动端界面，沿用原有 Host 和 Link 服务。尚未发布或提交应用商店。之前的全项目验收范围和未完成项见[验收矩阵](acceptance.md)。

[安装 Android 签名包](../artifacts/Kivio-1.0.4-8.apk) · [查看 10 组前后对照](ui-1.0.4.html) · [检查签名、哈希及升级记录](evidence/ui-apk8.txt)

最终 APK 的 SHA-256 为 `dfcee7d4a9be0baf17bea2672a047604a7dbfb365215bc1471b2b4ebae9f097e`。Android 7.0 起可安装，包含 arm64-v8a、armeabi-v7a 与 x86_64。内部签名与构建 6、7 一致。模拟器在原安装上依次覆盖 [6 → 7](evidence/ui-apk7.txt) 和 [7 → 8](evidence/ui-apk8.txt)，保留首次安装时间。请使用构建 8。

## 这次调整了什么

| 使用情境 | 旧版观察 | 构建 8 的变化 |
| --- | --- | --- |
| 第一次连接 | 手机与电脑用两个单独图标展示，展开指引后步骤落在折叠线下 | 新的矢量示意图复用 Kivio 标志，[展开时滚动到步骤](../artifacts/ui-1.0.4/guide.png)。小屏大字优先保留连接操作。未配对的[横屏](../artifacts/ui-1.0.4/landscape.png)只显示连接区。 |
| 配对和管理 | 扫码和手动填写缺乏分区，授权状态混在辅助文字里 | 地址、配对码各有就近提示。提交前核对电脑。[设备行](../artifacts/ui-1.0.4/devices.png)使用图标、文字和状态点区分状态。 |
| 首页和列表 | 同名设备的名称、提问与摘要挤在一行，结果与请求不易区分 | 设备名独立显示，待处理数、结果图标、选中标签都有独立的视觉提示。仅一台电脑且只有一个常用 Bot 时，[直接显示消息摘要](../artifacts/ui-1.0.4/single-after.png)。 |
| 对话与回复 | 短对话贴在输入框上方，运行状态重复，选项与普通按钮难区分 | 短对话从顶部开始。工具事件可展开，[单选状态](../artifacts/ui-1.0.4/selected-answer.png)与提交动作分开。已接收回执贴近对应的用户消息，运行状态另列。 |
| 大字与键盘 | 复测中发现 320 dp 下键盘会遮住自定义答案，英文标签可能在单词中间断行 | 答题时暂时收起消息栏，按键盘和焦点坐标校正滚动。[收起键盘](../artifacts/ui-1.0.4/large-submit.png)后保留提交空间。分段标签可按文本分配宽度。 |

## 验证记录

独立 Android 16 模拟器，390 × 844 dp 主对照，另测 320 × 640 dp、430 × 932 dp、844 × 390 dp 与 1200 × 800 dp。图库的改版前画面取自 1.0.3 构建 6，改版后取自 1.0.4 构建 8。首次连接来自正式签名包。联调使用独立应用 ID、临时测试证书和两个隔离的 macOS Host 进程，模型回复可控。两次测试均使用同名项目和 Bot，环境标识、时间与消息顺序会变化。正式包未包含测试证书，两个构建 8 的 Hermes 代码 SHA-256 一致。

1. **连接与归属通过**　使用两份短期配对码，逐台核对设备后提交。单机不显示列表设备按钮。双机时可区分同名对象，设备名与项目、Agent 信息分层显示。
2. **待答与键盘通过**　从首页进入原问题，在 320 dp、200% 字号下打开[自定义答案键盘](../artifacts/ui-1.0.4/large-key.png)，输入后收起键盘，答案与提交按钮都可见。另在 390 dp 选择“一起验证”并提交，[电脑继续回复](../artifacts/ui-1.0.4/answered.png)。[英文工作台](../artifacts/ui-1.0.4/large-en.png)的 Projects 完整显示。
3. **断连与交付通过**　A 断线后，[首页](../artifacts/ui-1.0.4/partial-offline.png)与[工作台](../artifacts/ui-1.0.4/partial-list.png)仍显示其上次更新时间。在 B 上发送 [Verify on B.](../artifacts/ui-1.0.4/partial-send.png)，B 的测试对话由 2 条消息增至 4 条，模型调用由 1 次增至 2 次。A 重连后该测试对话仍为 4 条、3 次。由[交付记录](../artifacts/ui-1.0.4/delivery-history.png)返回，[原消息高亮](../artifacts/ui-1.0.4/thread-return.png)。回执仅表示电脑已接收。
4. **适配通过**　复查[深色首页](../artifacts/ui-1.0.4/dark-home.png)、[双栏待答](../artifacts/ui-1.0.4/tablet.png)、选中背景、键盘避让与中英文。图库在五个浏览器宽度通过[图片解码、切换、导航和宽度检查](evidence/ui-gallery8.txt)。
5. **工程检查通过**　TypeScript 检查通过，[69 项自动化测试](evidence/ui-tests8.txt)无失败或跳过，含宽屏配对布局、消息归属、问题校验、主题对比度等。iOS 共享同一套界面源码，[工程生成、配置核验、Swift 语法解析和 Hermes 导出](evidence/ui-apple8.txt)通过。工程与资源包需配合同版源码使用。

## 性能抽样

在 390 × 844 dp、字号 100%、双 Host 已配对的 Android 16 模拟器上，用 [android-sample.sh](../scripts/android-sample.sh) 和 [android-input.sh](../scripts/android-input.sh) 采样。使用构建 8 联调包。[汇总数据](evidence/ui-performance8.txt)

|指标|样本数|P50|P95|峰值|
|---|---:|---:|---:|---:|
|[冷启动 TotalTime](evidence/ui-starts8.csv)，毫秒|30|473|636|735|
|前台恢复 WaitTime，毫秒|30|81|136|267|
|启动约 1 秒后的进程 PSS，KiB|30|114,962|117,518|117,637|
|[输入相关帧](evidence/ui-input8.csv)，毫秒|32|16.608|35.157|41.312|

系统启动时间不代表缓存首屏已可操作或网络同步结束。输入帧取有输入事件标识的 HandleInputStart 到 FrameCompleted，包含输入法和调度影响。设备、负载和分辨率会影响测量值。本轮未复测超大文件列表的滚动性能，之前的峰值问题仍见[性能记录](verification.md)。

## 验证边界

- Android 使用模拟器，双宿主运行在同一台 Mac。断开单个 Host 仅验证局部不可用，不能替代实体设备蜂窝切网、长时间后台和电量测试。
- 自动化包含主题色对比度测试。未在实体设备完成 TalkBack、VoiceOver、高对比度或外接键盘全路径验收。
- 本机只有 Command Line Tools，未找到 iOS Simulator SDK。未生成可安装的 IPA，尚无 iPhone、iPad 画面或签名运行结果。

# Kivio Mobile 1.0.3 交付与验收

> 以下为历史验收。当前主仓整合版请查看 [1.0.6（13）实测记录](integration-13.md)。

2026 年 12 月 14 日，上海时间。Android 内部签名 Release，构建号 6。可安装和连接已授权电脑。**双端全量验收尚未通过**。iOS 缺少完整 Xcode，Android 真机、生产推送、Windows 组合和最终性能预算仍有缺口。版本只在本地生成，未上传、提交商店或发布。未改动相邻的桌面工作区。

## 安装与升级

|交付物|位置与用途|
|---|---|
|Android 通用 APK|[Kivio-1.0.3-6.apk](../artifacts/Kivio-1.0.3-6.apk) · 90,911,114 字节，约 86.7 MiB。包名 app.kivio.mobile，最低 API 24，目标 API 36，ARM64、ARMv7、x86_64|
|Apple 芯片 Mac Host|[压缩包](../artifacts/kivio-host-aarch64-apple-darwin.tar.gz) · 4.0.7 加移动兼容补丁。解压后参照[首次启动和配对](host-start.md)|
|可选 Link|[自托管服务](../artifacts/kivio-link-server-aarch64-apple-darwin.tar.gz) · [部署与停用](link-service.md)。本次没有开通线上服务|
|iOS|[工程与资源压缩包](../artifacts/kivio-mobile-ios-project-1.0.3.tar.gz) · [Xcode 工程](../ios/Kivio.xcodeproj) · [Hermes 资源](../artifacts/ios-js)。与源码解压至同一目录。没有可安装的 .app 或 .ipa|
|项目与验证|[源码](../artifacts/kivio-mobile-1.0.3-source.tar.gz) · [脱敏取证](../artifacts/kivio-mobile-verification.tar.gz) · [校验清单](../artifacts/SHA256SUMS)|

Android 安装文件相对仓库根目录的路径为 `artifacts/Kivio-1.0.3-6.apk`。SHA-256 为 `2d7ae81851fdd142b74504ec2ce46e62fb00d48cc7c56d5455c529519b94bbe4`。

1. 核对校验值，将 APK 传到手机后点击安装。若系统询问，仅对这次使用的可信文件来源授权。已有同签名旧版直接覆盖，不要先卸载。也可在选中测试设备后使用下方 adb 命令。
2. 使用已配置代理和模型的在线电脑。旧 Host 通过能力协商降级，按轮次停止、分段读取、群组和条件取消等功能需要对应扩展。独立目录启动的初始 Host 不包含用户的现有项目或模型。请按[指南](host-start.md)选择数据来源。
3. 通过 Kivio Link 登录并批准设备，或用可信 HTTPS 和一次性配对码直接连接。新对话在「工作台 → 项目」选定归属，已有 Bot 直接点进「Bots」。单设备隐藏来源标签，多台同名电脑按环境短号区分。
4. 若连接成功却只读，查看设备详情的能力和授权。直连超时先检查电脑是否唤醒、证书、代理的 WebSocket 转发和时钟。通知关闭时回首页补读。网络中断后请先看原话题和原回执，避免把同一意图再次当成新消息发送。

```sh
# 从手机仓库根目录执行
shasum -a 256 -c artifacts/Kivio-1.0.3-6.apk.sha256
adb install -r artifacts/Kivio-1.0.3-6.apk
```

## 阶段判定

|阶段|已实测|未通过整体验收的原因|
|---|---|---|
|M0|独立构建、真实双 Host、单机离线、身份和能力隔离、Link 与 HTTPS 直连|两台宿主是同一台 Mac 上的数据隔离进程。没有 Windows 组合|
|M1|0.1.0（1）签名安装，四个入口、新建、流式对话、Bot、原问题、收件箱、任务记录、同机回执及撤权|测试模型与真实本地推理分开验证。未接入用户真实账号|
|M2|0.2.0（2）覆盖升级、附件、断线续发和暂停、任务控制、Git 和受限工具、通知去重与定位|听写未在支持离线模型的手机完成，生产推送与锁屏缺真机证据|
|M3|1.0.0（3）至 1.0.3（6），终端、预览、Bot 协作、平板分栏、持续活动、小组件、性能抽样、独立构建及升级|滚动和启动仍有超预算样本。缺外部连接器账号、真机可用性和持续低电量测试|
|M4|共享业务、原生 Swift 传输、语音和活动模块、APNs 适配、iPad 配置、WidgetKit 扩展已写入。工程生成、语法、权限与模拟提供方检查通过|缺 Xcode、iOS SDK 和模拟器。未编译 UIKit 和 Expo 原生桥，未运行 iOS App，未签名、安装或接收真实 APNs|

[用例矩阵](acceptance.md)覆盖 M0-01 至 M3-01、A1–A7 与界面规范。M4 对照同一套用例，尚不能认定 iPhone 或 iPad 上实际可用。

## 实测条件与可核验证据

- Apple M4，macOS arm64。Node 26、JDK 21、Expo 58、React Native 0.88。Android Studio AVD KivioLab，Android SDK built for arm64，Android 16 API 36，2 个虚拟核心，2 GiB RAM，SwiftShader 软件渲染，无 Play 服务。**实体手机数量为零**。其他 ABI 只核对打包内容。
- 正式包和联调包都使用 Release 构建。[正式包核验](evidence/apk.txt)验证签名 v2/v3、六版同一身份、禁止备份与明文连接、资源和三种 ABI。[联调包 JS 摘要](evidence/lab-js.txt)与正式包一致。联调使用独立 .lab 应用 ID、两天有效的测试证书和回环代理，未更改系统信任库。正式包没有测试证书，未用生产证书和个人电脑做公网配对。两种安装结果不能混为同一项证据。
- Android 在不依赖 Metro、Expo Go 的情况下冷启动。[早期升级后保留主题](../artifacts/screenshots/final-upgrade.png) · [正式包覆盖升级](evidence/upgrade6.txt) · [联调包跨版本记录](evidence/lab-upgrades.txt)。测试数据目录彼此独立。
- [移动测试 68/68](evidence/mobile-tests.txt)，其中核心 39、界面 21、开发工具 8。TypeScript 与 Expo 依赖检查通过。[兼容宿主与对照宿主](core-checks.md)涵盖真实消息、重复回执、撤权、过期停止、委派和预览。[界面审查](ui-review.md)包含修改前后截图。CI 定义在仓库内，未推送触发远程运行。
- [原生传输](transport-checks.md)包含 7 项 Kotlin 测试、9 项 Link Rust 测试、Swift 本地协议检查、Android 独立测试客户端与分发器。Apple 使用本地 HTTP/2 模拟服务。收到模拟通知不能证明实际运营商或 Apple 已投递。
- 两台真实 Host 使用隔离目录和合成账号，手机操作使用可控流式模型。另以 [MLX Qwen2.5 0.5B](local-model.md) 驱动 Kivio Agent，核对真实流、重启和三次提交只调用一次模型。该轮通过协议客户端执行，未用手机访问外部模型。小模型没有完全遵守回答格式。

最终 Mac Host 从桌面提交 cb228810a94007cf0d0c75da47eadf1edd55ec55 和 8 个兼容补丁构建，[补丁验证](evidence/patches.txt)通过。最终 SHA-256 为 `68e448157bf59a9ee8ead11bcf69798f6e6beafefee44c8614ea42f1f3ec53ed`，自托管 Link 的 SHA-256 为 `56df881d3b9b69e915b8a255e02c8af11df7ff41cffcb7e3b80e7fb6ac1ce083`。手机界面、初次原生系统通知和 MLX 使用排序修复前的兼容 Host。针对同秒重启时上一轮被错误显示为最新运行的问题，增加毫秒精度和兼容历史时间的稳定排序。[新旧隔离对照](evidence/core-order.txt)从 5/6 到 6/6。最终二进制的[双机完整回归](evidence/core-final.txt)连续两轮各 21/21，含按运行编号停止、同秒重启、撤权及原命令核对。

新 Host 进一步通过 [7 组浏览器与独立服务检查](evidence/host-final.txt)、[Kotlin/JVM 直连和 Link](evidence/transport-jvm.txt) 与 [Swift 长连接及模拟 APNs](evidence/transport-swift.txt)。移动补丁合入的独立桌面工作副本还通过协议一致性检查与 TypeScript 检查。工程边界检查 21 组和环境运行时等 178 项前端测试在自动化排序补丁前执行，该补丁未触及桌面前端。

[桌面 Rust 定向检查](evidence/desktop-rust.txt)分两批执行，鉴权、交互、收件箱和推送 15/15，终端、目录、开发命令和自动化 29/29。两批使用同一份在排序补丁前开始编译的测试可执行文件。新增排序回归另以隔离单测和最终 Host 两轮联调验证。没有运行全部 4,234 项桌面 Rust 测试。

## 整机联动与故障恢复

1. 手机在电脑 A 的项目里发送带延时和提问的任务，随即在 B 的 Bot 发送另一条消息。切飞行模式、关闭 Wi-Fi 与数据、回到桌面并用系统 am kill 回收联调进程。再次确认进程不存在，恢复连接，冷启动。电脑独立运行。[首页待处理](../artifacts/screenshots/case-restored.png) · [B 的 Bot 结果](../artifacts/screenshots/case-b-chat.png)。
2. 打开 A 的原问题，查看真实仓库 [Diff](../artifacts/screenshots/case-diff.png)，返回同一问题并答复。[原回执](../artifacts/screenshots/case-lookup.png)核对成功。A 的模型计数从 8 增到 10，分别是提问前和答复后。B 从 6 增到 7。每端仅一条对应的用户输入。另一次独立停止 A 的 Host，B 仍能收发。系统持续活动入口另做了[冷启动定位](../artifacts/screenshots/cold-verified.png)。
3. 发现长任务可能在用户作答前耗尽四次自动查询。第 5 版针对原话题结束事件与目录从运行转为空闲做合并查询，仅查原指令。第 4 版发起新任务、回收进程、覆盖安装第 5 版、等待超过四次退避后再作答。[等待中](../artifacts/screenshots/r5-question.png)只显示一份消息，[答复后](../artifacts/screenshots/r5-auto-confirm.png)自动取得原回执。A 在这轮的模型计数为 12 → 13 → 14，没有重发用户输入。另修复历史增量使用秒时间戳时回复时间短暂显示 1970 年的问题。
4. 在 B 引用代码并断网发送，[等待连接](../artifacts/screenshots/whole-queue.png)后重启，[恢复网络仍暂停](../artifacts/screenshots/after-reconnect.png)。手动移回草稿再发送，[B 收到一次](../artifacts/screenshots/queue-confirm.png)。未重启的短断线则可[自动续发](../artifacts/screenshots/b-delivery.png)。在模拟器设置上行 512 kbit/s、下行 1,536 kbit/s、120–250 ms 延迟，断开虚拟 Wi-Fi 后恢复并[发给 B](../artifacts/screenshots/weak-sent.png)。回环探针未显示设定的全部延迟，故只计网络切换，不视为真实蜂窝 RTT 测量。
5. 独立读取两台 Host SQLite 的 user 记录。[9 组输入计数](evidence/avd-counts.csv)均为目标一条、另一台零条。另用第二个客户端抢答、同话题下一题、迟到停止、重复命令、丢响应、令牌轮换和撤权检验授权边界。测试中没有访问个人数据或生产账号。

## 性能与界面

[离线截图浏览](screens.html)可从首次连接切换到跨设备联动、开发工具及平板画面。每张图均可点开原图。屏幕中展示的项目和代码为本地测试仓库。系统通知和小组件只呈现状态摘要。

|测量项目|调整前 P50 / P95|调整后 P50 / P95|说明|
|---|---:|---:|---|
|Android 冷启动，毫秒|1,335 / 2,198|1,160 / 1,688|第 3、4 版各 30 次 am start -W，启用延迟加载等调整。[原始](evidence/android-before.csv)和[复测](evidence/android-after.csv)|
|启动后进程 PSS，KiB|128,976 / 135,145|130,029 / 134,116|峰值 135,706 和 135,878。采样内存整体接近，未观察到稳定下降|
|1,500 文件目录，滚动帧毫秒|150 / 300|61 / 81|同一分辨率 5 次滑动，普通文件行简化、固定高度测量、小窗口批量渲染。[复测](evidence/list-gfx-after.txt)仍有 95/140 卡顿帧|
|输入相关帧，毫秒|40.87 / 191.12|41.79 / 177.30|复用目录、话题、回执和锚点。第 4、5 版分别记录 [34](evidence/input-before.csv) 和 [35](evidence/input-after.csv) 帧，延迟改善尚无稳定结论|
|10,000 个话题，50 次更新归约，毫秒|118.16 / 271.82|17.80 / 34.78|共用 TypeScript 层合并增量，结果和游标逐项一致。Node 上执行|
|20 万字符长回复的增量解析，毫秒|1.27 / 6.89|0.93 / 3.86|仅重算未完成末段，逐次核对解析结果。Node 上执行|

**1.0.3 最终抽样**　同一 AVD、两台已配对 Host、每档 30 次。下表中的对照仅改变本次两条 Rust 编译任务是否同时运行。停止干扰后冷启动 P95 仍超过建议值，不能用热启动代替。

|场景|冷启动 P50 / P95 / 峰值，毫秒|恢复 WaitTime P50 / P95 / 峰值，毫秒|PSS P50 / P95 / 峰值，KiB|
|---|---:|---:|---:|
|[编译并行](evidence/android-final.csv)|1,800 / 2,354 / 2,512|837 / 1,331 / 1,468|104,478 / 116,655 / 120,863|
|[无并行编译](evidence/android-isolated.csv)|1,081 / 1,243 / 1,287|347 / 550 / 593|122,275 / 123,340 / 123,533|

双 Host 各 100、1,000、10,000 条历史及变化 1、50 条的 30 次读数、字节、读取条数和 RSS 见[性能记录](core-performance.md)。万条时双机首读 P95 225.63 ms，1 条变化 P95 5.64 ms，50 条变化 P95 10.84 ms。这里使用同机回环的签名请求。手机网络和界面延迟不包含在内。

脚本 `bash scripts/android-sample.sh 30` 对专用模拟器做冷启动和恢复。第 4 版前后台切换 WaitTime 为 182 / 709 ms，早期 TotalTime 样本不完整，不能横比。输入抽样用 `bash scripts/android-input.sh`，先在联调包聚焦空白对话输入框，脚本交替输入和删除 15 次。取 gfxinfo 有输入事件编号的 HandleInputStart 到 FrameCompleted，未测物理按键或屏幕发光时间。模拟器采用软件渲染，测试期间有原生编译和内存压力。系统启动指标不能代表缓存页面可操作，也不能断言已达到 PRD 建议的 1 秒首屏、3 秒热恢复指标。

## 构建与环境

[构建步骤](../README.md)包含依赖和签名初始化。独立目录从仅包含项目文件的副本执行 npm ci、协议生成、终端资源生成、类型检查、单元测试与 Gradle 构建。前一构建从空原生项目执行全部 552 个 Gradle 任务。随后将窄屏提示及版本更新同步到第二份独立目录，使用原生缓存重建最终版本。实验室包、交付 APK 和独立复建的 Hermes 内容一致。对解压后的 1,302 项分别计算 SHA-256，1,281 项一致，18 个原生共享库和 3 个签名清单不同。[差异清单](evidence/rebuild.txt)列出具体文件。构建可重复执行，未实现二进制逐字节复现。签名材料保存在项目外，未放入交付包。

Android 正式版 [1.0.3 新装记录](evidence/fresh6.txt)和[首次启动画面](../artifacts/screenshots/release6.png)均来自最终签名文件。APK 更新身份必须保持不变。源代码包、验证包、Host 与 Link 分别打包。源码可重建原生工程。截图在验证包中，解压时保持 docs 和 artifacts 的相对位置。

## iOS 与剩余复测

生成工程位于 `ios/Kivio.xcodeproj`。iOS 16.4 起的主应用与扩展目标均为 1.0.3（6）。[配置检查](evidence/apple-config.txt)覆盖默认与开发推送环境、两个目标、活动、权限、嵌入与应用组。iOS Hermes 资源在 `artifacts/ios-js`，其中 index-4c81a718aafd74398588eb4d363dd6a9.hbc 的 SHA-256 为 `7c37f5c9344776d32e695ac8a0ce499b6b64a16806c313aa081bd84f2a8f8cb0`。这些资源不能单独安装。

|尚缺条件|下一轮验收|
|---|---|
|完整 Xcode、iOS SDK、CocoaPods、可用的 iPhone 与 iPad 模拟器|已尝试构建，本机仅有 Command Line Tools，[xcodebuild、SDK 与 simctl 均不可用](evidence/xcode.txt)。在完整环境运行下方 simulator 命令，核对原生编译、两个目标、手势返回、安全区、键盘、语音权限和 iPad 分栏，再重跑 A1–A7|
|本地可用的开发团队和签名配置、主程序与 Widget 描述文件、注册过的设备|应用标识 app.kivio.mobile、扩展 app.kivio.mobile.widget、应用组 group.app.kivio.mobile。归档并本地导出，实测 iPhone 安装与覆盖升级、锁屏实时活动和组件。不得上传|
|APNs 提供方凭据、实际 Link 服务及 Android 兼容分发器|环境与签名一致。检查权限拒绝、真实锁屏投递、令牌变化、旧通知定位、应用被回收与撤销。Android 已实现 UnifiedPush，未启用 FCM。推送租约至多一小时，长期休眠后需前台补读|
|物理 Android 设备、Windows Host、用户可用的代理和连接器测试环境|在 Wi-Fi 与蜂窝切换、弱网、省电模式下复测。加入 TalkBack、VoiceOver、实体相机、离线听写、长时间后台、生产模型与连接器。对四个落库时点分别强杀进程，核对两端消息与实际运行次数|

```sh
npm ci
bash scripts/ios.sh simulator
KIVIO_TEAM_ID="$TEAM_ID" KIVIO_APNS_ENVIRONMENT=development \
  KIVIO_EXPORT_OPTIONS="$EXPORT_PLIST" bash scripts/ios.sh archive
```

导出参数只允许 destination 为 export。iOS 的后台更新依赖系统调度、授权与服务，实时活动通过本机状态更新。未验证远程实时活动更新。两端都不会要求手机常驻执行电脑任务。群组成员当前限同一 Host，跨机采用独立委派。群组详情缺变更事件时需下拉刷新，已发附件保留宿主文件名前缀。

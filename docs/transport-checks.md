# 移动传输和通知验收记录

## 主仓整合后的验证

2026 年 12 月 14 日，使用相邻桌面工作区实际构建的独立 Host 和 Link。整合基线为 [`c14e7cfd`](../host/desktop-revision)。所有账号、临时根、通知目标和模型均为隔离测试数据。普通联调直接使用主仓二进制。模拟投递单独复制当前两份 Rust crate 到临时目录，只在测试进程中替换提供方地址、解析和信任根。

手机仅对已启用且有完整授权的 Link 原生推送协商独立通知租约。双方支持时，租约取两端声明上限与 86400 秒的最小值。Link 的 `lease`、Host 的 `leaseSeconds` 均为秒。两端的 `leaseUntil` 及订阅的 `expirationTime` 为 Unix 毫秒。Host 订阅后，必须再用不透明路由查到登记，才显示已注册。到期时间取两端较早值，Swift 在原生侧用秒比较，桥接给界面时输出毫秒。控制凭据的续期、作用域和撤销规则不变。

|环境|本轮实测|
|---|---|
|[Android 模拟器与 JVM](evidence/push-android13.txt)|JVM 12 项通过。模拟器独立测试包以两个身份分别连接两台 Host，每台的直连和 Link 公钥一致，DPoP 密钥不同。退出 Link 后两条直连仍可核验。拒绝通知权限时不能注册。允许后，两次真实 Host 发布均返回 HTTP 204。临时分发器转交加密通知，系统通知栏可查。对同一路由续租 24 小时、令牌过期后通用提示、重复投递、端点轮换、越过租期拒收、移除和旧 Host 短租均做了断言。|
|[Swift 与本地 HTTP/2 模拟 APNs](evidence/push-swift13.txt)|每台 Host 发布一次，均返回 HTTP 204。模拟服务核验 JWT、设备路径与分类提醒。Swift 验证同一路由续租 24 小时、令牌轮换、重复点击去重、冷启动定位、越过租期拒绝跳转、移除后重连和旧能力短租。两台 Host 的模型调用各一次。|

控制过期与租约过期测试通过变更隔离私有目录内的测试时间字段实现。控制时间设为已过期 3700 秒，租约分别设为即将到期和已到期。旧端兼容通过去掉测试设备的 Host 租约能力模拟。没有实际锁屏等待一小时或一整天。iOS 锁屏提示由 APNs 和系统展示，Swift 进程只验证模拟服务收到的分类提醒与客户端收到点击后的行为。Apple 实际队列中的历史通知可能在本地离线注销后送达，应用已删除的映射不能再触发跳转。

## 历史版本验收记录

以下为整合前独立版本的验收，不能作为新版构建证据。此前的测试环境为 macOS arm64、JDK 21、Android SDK 37.0、Android 16 模拟器 API 36 和 Swift 6.4.2。

|检查项|结果|证据边界|
|---|---|---|
|Kotlin 协议与存储边界|7 项 JUnit 通过|P-256 签名与规范化目标、跨桥字段、地址和重定向限制、完整目录、分片、RFC 8291 解密向量和通知定位隔离|
|两台直连宿主|通过|原生 Kotlin 在 JVM 上使用 HTTPS、DPoP 一次性配对和续期。核对票据、WS 首帧、目录、聊天事件、命令回执。撤销 A 后 B 仍可发送。每台测试模型只触发 1 次|
|自托管 Link 登入和发现|通过|实际运行交付的 Link 二进制。覆盖密码、设备码取消、待批准、批准与刷新令牌轮换。两个反向隧道在线，两台同名项目分别签名、订阅、重复提交同一命令、核对单次执行并退出|
|Android 原生测试包|通过|在 API 36 上安装两个独立 UID 的临时 APK。运行真实私有文件、网络、签名、通知和广播接收代码。内部目录 0700，文件 0600，业务区键不能覆盖授权区。测试后卸载两个 APK。没有替换主应用或系统信任库|
|Android 通知|本地链路通过|拒绝通知权限时不能注册。允许后验证订阅、回执、错误令牌、错误环境、密文篡改、前台抑制、完成默认关闭、系统通知展示、重复送达、临时故障恢复、端点轮换、取消与旧点击清理|
|中央登记与投递|本地链路通过|两台宿主分别从真实收件箱事务队列出发。宿主签名发布，Link 复核环境、DPoP 安装映射和时效，本地 HTTPS 分发服务验证 VAPID、主题和密文。Android 通过临时分发器接收并解密。两台宿主各获得一次 HTTP 204。模拟租约即将到期后自动替换映射，旧入口失效，待处理点击保留|
|Swift 传输|macOS 进程通过|同一份 Swift 传输代码连接两台真实宿主。验证私有存储、TLS、配对、设备授权、双隧道、消息重放、冷重载与退出隔离。长时间检查保持直连空闲 46 秒后读取项目，重启宿主后旧连接代际不能发请求，新连接可订阅和读取|
|Apple 推送|本地 HTTP/2 模拟服务通过|在隔离构建中将 Apple 目的地替为测试域名，使用生成的临时 ES256 密钥。验证两次宿主发布、提供方 JWT、HTTP/2、设备路径、主题、消息脱敏、令牌轮换、旧通知点击去重、冷启动待处理队列与注销。未发送到 Apple，也未测试真机令牌|
|Link 服务|9 项 Rust 测试通过|2 项移动推送单元测试、3 项原有服务端集成测试、4 项 OAuth 测试。包含 HTTPS 前缀校验、ES256 签名验证、缓存和轮换。另已用发布构建跑通 Android 登录、两台宿主及中央订阅的登记、查询、撤销|

测试中的客户端地址为受独立临时根保护的 HTTPS 和 WSS。桌面进程通过仅绑定回环的 HTTP 和 WS 接口连接同机临时 Link。Link 公共地址包含路径前缀，移动端校验该前缀和签名。Android 分发器是无互联网权限的测试 APK。模拟分发服务器和分发器之间由测试程序搬运密文。Swift 端用注入的测试令牌和点击回调替代 Apple 设备。生产 Link 构建未包含这些测试入口。

首次 `delivery.sh` 验证的宿主 arm64 二进制 SHA-256 为 `13d7cbb64058a9b544755a6ead1fe1a3d6f570ebb8a9c345da8d4163ddbef760`。独立构建的 Link arm64 二进制 SHA-256 为 `56df881d3b9b69e915b8a255e02c8af11df7ff41cffcb7e3b80e7fb6ac1ce083`。Expo 自动链接识别到 `KivioTransportModule` 与 `KivioPushDelegate`。以上记录未保存任何可用密码、配对码、授权令牌、URL 签名、设备令牌或用户正文。

自动化排序补丁合入后，用最终宿主 `68e448157bf59a9ee8ead11bcf69798f6e6beafefee44c8614ea42f1f3ec53ed` 和交付的 Link 二进制复跑 [Kotlin/JVM](evidence/transport-jvm.txt) 验证。7 项单测、两台直连、两条隧道、单次执行与本地分发租约均通过。另从相同的 Link 补丁重新构建隔离提供方，执行 [Swift 长连接与模拟 APNs](evidence/transport-swift.txt)。两次发送均为 HTTP 204，重启与授权隔离通过。

### Apple 侧历史分项复核

* 04:16 的长连接测试中，登录 Link 和退出 Link 都没有中断已建立的独立直连。直连空闲 46 秒后仍能读取项目。宿主重启后客户端收到断线事件，旧连接的请求返回 `STALE`，新连接重新订阅并读取成功。
* 04:19 的令牌轮换测试中，两个宿主各发布一个完成提醒，Link 分别返回 HTTP 204。测试先取得通知，再替换模拟设备令牌，确认路由已经变化。连续两次点击同一条旧通知后，重新从私有目录加载的 Swift 实例只读出一个待处理入口，解析出的宿主 ID 和事件 ID 与原记录一致。两个宿主各执行一次模型调用，最后均成功注销订阅。这一轮重跑了宿主重启流程，未重复计入 46 秒空闲检查。
* 代码复查确认重连时会同时检查 Link 路由与宿主登记。自动换路后，手机为同一授权保留旧通知定位信息至多一小时。它不能续期、批准请求或接收新投递。注销时会请求系统移除现有路由与历史路由的通知。测试注入了令牌、点击和系统清理接口，尚未在 iOS 通知中心实际观察清理结果，也未单独注入“只丢失宿主登记”的故障。
* 本机已有两轮 iOS 工程生成和配置检查通过，覆盖主应用、WidgetKit 扩展、Live Activities 配置、App Group、权限文案和 APNs 配置一致性。另已导出 iOS JavaScript 包，通过 Swift 传输公共代码类型检查、Podspec 语法检查与 Expo 自动链接检查。macOS 类型检查不编译 `#if os(iOS)` 中的 UIKit 和 Expo 实现。

## 如何复核

在 Mobile 根目录运行。脚本需要当前基线的桌面源码、Node、Rust、OpenSSL、Swift，Android 还需要 JDK 21、Gradle 9.4.1 分发包、平台 37.0 和 Build Tools 37.0.0。Kotlin 测试运行时会核验 Maven JAR 的 SHA-256。测试代理使用本机回环端口 18451 至 18458，请串行运行。

```sh
host=$(bash scripts/host.sh ../Kivio)
link=$(bash scripts/link.sh ../Kivio)
KIVIO_LINK_PUSH_LAB=1 bash modules/kivio-transport/tests/run.sh "$host" "$link"
KIVIO_ANDROID_LAB=emulator-5554 bash modules/kivio-transport/tests/delivery.sh android "$host"
KIVIO_LONG_WS=1 bash modules/kivio-transport/tests/delivery.sh swift "$host"
```

Android 命令只接受显式指定的 Android 模拟器。测试包名为 `app.kivio.transport.lab` 和 `app.kivio.transport.distributor`。若发现同名包已经安装，会直接停止，避免覆盖。用别的模拟器时将序列号替换为实际值。

### iOS 工程与签名条件

以下命令分别复核公共 Swift 代码、Podspec、自动链接以及关闭和开启开发环境 APNs 时的工程配置。`scripts/ios.sh check` 会重新生成 `ios/`，建议在独立源码副本执行。最后一条命令只设置工程标记，不会注册真实设备。

```sh
swiftc -swift-version 5 -typecheck modules/kivio-transport/ios/*.swift
ruby -c modules/kivio-transport/ios/KivioTransport.podspec
node_modules/.bin/expo-modules-autolinking resolve --platform apple --json
env -u KIVIO_APNS_ENVIRONMENT bash scripts/ios.sh check
KIVIO_APNS_ENVIRONMENT=development bash scripts/ios.sh check
```

在装有完整 Xcode、CocoaPods 和可用 iPhone、iPad 模拟器的 Mac 上，`bash scripts/ios.sh simulator` 才会编译原生应用并尝试在两类模拟器中启动。本机已执行脚本，配置检查成功后停在 xcodebuild，详见[工具链记录](evidence/xcode.txt)。真机归档入口是 `bash scripts/ios.sh archive`，需要本地团队标识 `KIVIO_TEAM_ID`、主应用和扩展的签名描述文件。只有同时设置本地导出配置 `KIVIO_EXPORT_OPTIONS` 且其 `destination` 为 `export` 时才会导出 IPA。

APNs 真机验收需核对签名中的 `aps-environment`、应用内的 `KivioAPNsEnvironment` 和 Link 配置文件的 `environment` 三者一致，取值为 `development` 或 `production`。Link 另需显式启用 `KIVIO_LINK_APNS=1`，配置与应用匹配的 Bundle ID 和 Apple 签名私钥。上线前仍需用真实设备覆盖拒绝与允许通知、锁屏收到提醒、点击冷启动、桌面已答后的回源核对和撤销后的停止投递。

## 交付边界和真实设备待验项

* Android 没有集成 Firebase Messaging。所核对的 [Firebase 注册流程](https://github.com/firebase/firebase-android-sdk/blob/main/firebase-messaging/src/main/java/com/google/firebase/messaging/FirebaseMessaging.java#L775-L795) 会调用 [Store 保存令牌](https://github.com/firebase/firebase-android-sdk/blob/3f01b025b5b651d084902c96168fea89bdb0f50d/firebase-messaging/src/main/java/com/google/firebase/messaging/Store.java#L99-L109)，落在 SharedPreferences，不能满足项目凭据文件要求。只关闭自动初始化仍不能阻止注册后落盘。FCM 通道保持关闭。
* 自托管通道依据 [UnifiedPush Android AND_3.1.0](https://unifiedpush.org/developers/spec/android/) 和 [RFC 8291](https://www.rfc-editor.org/rfc/rfc8291.html)。尚未完成实际分发商、GMS 与无 GMS 真机、锁屏和系统回收后的外网投递测试。第三方分发器的存储合规性需要单独检查。
* 当前环境只有 Apple Command Line Tools。Swift 和模拟 HTTP/2 测试不覆盖 UIKit、Expo iOS 桥接、系统授权回调、生产签名、局域网权限、iPhone 真实通知展示或 Apple APNs。真实 APNs 验收还需匹配签名和 Apple 提供方凭据。[Apple 设备注册](https://developer.apple.com/documentation/usernotifications/registering-your-app-with-apns)与[提供方签名说明](https://developer.apple.com/documentation/usernotifications/establishing-a-token-based-connection-to-apns)分别说明这两部分。
* 只有有效的 Link 和宿主授权可以建立推送。新版支持最长 24 小时的提醒授权。旧版缺少独立租约能力时，租约取当前宿主授权剩余时间与一小时的较小值。手机在前台且授权仍有效时续租。长时间离线或进程休眠超过租期后需重连，补读仍以宿主收件箱为准。未配置通知服务、拒绝授权和独立直连都不承诺锁屏通知。
* 尚未用真实蜂窝切换、Mac 和 Windows 的混合物理设备、真实模型账号或设备备份还原做这套测试。完整业务恢复和主应用测试另见 [核心验收](core-checks.md)。自托管参数及停用步骤见 [Link 服务部署说明](link-service.md)。

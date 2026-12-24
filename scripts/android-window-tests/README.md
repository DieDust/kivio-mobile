# Android 原生窗口回归

先从桌面入口启动已安装的 Kivio Mobile Local 发布包，再在五套独立的合成界面里测试实际 DEX。测试包只对自身执行 instrumentation，不包含真实账号、网络权限或消息发送入口。请单独使用 API 34 及以上的 ranchu QA 模拟器，保持已解锁，运行期间不要切换窗口。

| 套件 | 核对内容 | 通过标记 |
| --- | --- | --- |
| launch | 冷启动桌面入口，等待 React 首页出现可交互控件，确认同一进程与窗口保持前台，结束后回到桌面 | LAUNCH PASS |
| entry | 慢启动、固定和滚动搜索栏、联系人页签、误触排除、控件替换后重新核对 | QA62 ENTRY PASS |
| detour | 搜索点击无效后换页、前后台引导恢复、控件替换后停止点击 | QA62 DETOUR PASS |
| contacts | 空编辑器返回、草稿保护、同名群聊、口语更正后实际搜索框只保留姓名、原消息和应用不变、搜索结果闪动 | QA62 PASS |
| posts | 原生 IME 首搜与换词再搜、换窗和擅自改词拒绝、排除广告与空结果、核对动态正文及时间 | QA62 POSTS PASS |
| wake | 短答可见、长答滚动、键盘与操作栏、展开及清空重进 | QA62 WAKE PASS |

## 构建

使用 PowerShell 7、JDK 17 或 21 和 Android SDK Platform、Build Tools 34 以上版本。设置 `JAVA_HOME` 和 `ANDROID_HOME`，后者也可使用 `ANDROID_SDK_ROOT`。在 kivio-mobile 目录执行下列命令。省略参数或加上 `-BuildOnly` 只构建测试包，不访问设备。

```powershell
pwsh ./scripts/android-window-tests/run.ps1 -BuildOnly
```

各包用独立于产品的临时测试签名，产物路径会打印到终端。输出和共用测试签名保存在系统临时目录的 `kivio-android-window-tests` 下。测试签名丢失后，旧测试包可能无法覆盖安装，请使用干净的 QA 模拟器。

## 运行

需要已安装待测发布版单 APK 的专用模拟器和 Android SDK Platform Tools。将示例序列号与发布包路径替换为实际值。脚本只安装所选测试包，不安装或更新 Kivio，不更改权限、无障碍、键盘或网络设置。默认运行全部套件。使用 `-Suite` 加表中名称可单独构建或运行。

```powershell
pwsh ./scripts/android-window-tests/run.ps1 -Serial emulator-5554 -ReleaseApk ./release.apk
pwsh ./scripts/android-window-tests/run.ps1 -Serial emulator-5554 -ReleaseApk ./release.apk -Suite launch
pwsh ./scripts/android-window-tests/run.ps1 -Serial emulator-5554 -ReleaseApk ./release.apk -Suite entry
pwsh ./scripts/android-window-tests/run.ps1 -Serial emulator-5554 -ReleaseApk ./release.apk -Suite detour
pwsh ./scripts/android-window-tests/run.ps1 -Serial emulator-5554 -ReleaseApk ./release.apk -Suite posts
```

所有设备命令使用同一个显式模拟器序列号。执行前检查 ranchu、系统版本和已安装 APK 的 SHA-256。默认及 `-Suite launch` 会先停止该模拟器上的 Kivio 进程，请确保没有进行中的任务。启动检查直接打开发布版，不需要夹具。即使 `am start` 返回成功，若应用在加载原生模块时退出，检查也会失败。其余五套测试均需打印对应的通过标记和唯一的 `INSTRUMENTATION_CODE: -1`，否则脚本报错。

好友入口测试从启动页或消息首页开始，在显示唯一的正确联系人候选时停止。每个点代表一次等待。测试同时检查群聊搜索、添加好友、共用按钮和名为“搜索”的聊天行不会被当作安全入口。三套联系人测试均通过发布包的 ContactWindow.read 获取实时页面，无需复刻 Page 构造参数。

在第 66 版 QA 构建（Android versionCode 83）上，`detour` 的四项模拟器回放全部通过。首项让 Android 接收第一次搜索点击，但页面保持不变。测试要求先等待，再切换到联系人页签，打开新搜索框，只输入一次合成姓名并停在候选确认。另两项用 `visible` 和 `background` 模拟前后台请求，等到 `GUIDE` 后由测试界面显示空搜索框，后台用例还会调用 `resumeEntry()`。末项在点击前替换控件，验证旧动作被拒绝，随后两次只观察页面。测试在同一合成窗口里运行，未通过触屏操作真实 `TaskPreview`，也未验证虚拟屏接管。

这些用例不验证真实聊天软件、社交平台登录、语音识别或在线模型。帖子搜索测试使用自己的包名，直接调用发布包的页面解析、搜索动作与正文筛选逻辑。浮窗测试使用发布包的 AssistantPanel 和 VoiceReplyView，键盘高度通过 WindowInsets 模拟。

`posts` 保留单次搜索测试（`Single search IME=1 listener=1 secondary=0`），另有同框两次搜索测试（`Same editor refinement IME=2 listener=2 secondary=0`）。第二项先搜 `Acme`，确认空结果、旧提交不能重放且不能覆盖非空输入。合成页面自行清空原搜索框，随后沿用同一窗口、原生节点和 `SearchEdit` 实例输入 `Acme 浏览器`。测试检查相同布局下两次搜索的操作标识不同，Android 的搜索键回调分别收到两个词，且仅第二次结果含可核对的正文。全套合计 `IME=3 listener=3 secondary=0`。合成应用未列入社交应用名单，非空框直接换词由 Kotlin 测试另行覆盖。

## 好友列表视觉回归

视觉场景使用 `run-visual.ps1`，不改变上面五套的构建和运行方式。它们通过 Android PixelCopy 读取各自测试 Activity 的合成画面，用已安装发布包内的 ML Kit 中文模型实际识字。判定方式参考 AndroidWorld 的[控件、字段值和位置检查](https://github.com/google-research/android_world/blob/main/android_world/task_evals/single/contacts.py#L59-L138)和[任务状态检查](https://github.com/google-research/android_world/blob/main/android_world/task_evals/single/contacts.py#L206-L225)。这里只运行 Kivio 自己的场景。

| 套件 | 场景 | 核对内容 |
| --- | --- | --- |
| live | 5 | 调用 `ContactWindow.readResultPixels` 和 `withReading`。三个正例各点击两位合成好友，核对对应行的回调。原窗口更换控件或切换 Android 窗口后，旧动作必须失效 |
| reader | 5 | 调用会话自带的 `resultReader`，从首次等待、稳定后识字、接收结果到复查绑定。每例只做一次 OCR，替换像素或控件、清空状态后均不能复用旧结果 |
| look | 13 | 传统分区和控件绑定。使用真实 `AgentPlanner` 序列化，模型回复由内存函数提供。十例逐字节比对独立裁剪编码的 JPEG 和请求图片，核对两行好友及 OCR 坐标，排除搜索框、草稿与历史。未授权、没有行内个人标记也没有控件、没有好友的三例不走该转录接口 |
| badge | 11 | 六个正例必须打开对应合成单聊的标题页，分别覆盖有控件、只有像素和深色高亮。五个反例包含群聊、记录、伪标签和无依据的文字。计数以实际打开为准 |
| locator | 13 | 核对纯文字请求与模型要求补看图的两条路径。五个正例打开目标标题页。其他用例检查授权、越界、错行、群名、额外动作和误改搜索词。用内存函数返回模型协议样例 |
| hybrid | 8 | 覆盖不同高度的可点击横条、另一位可读联系人、第二行目标、侧边控件、深浅主题和同名群聊或记录。要求真实查看裁剪范围、进行 OCR、打开六个正确目标、拒绝两个误导项 |
| gap | 8 | 对本机真实识别结果注入故障，删去姓名、清空所有文字或模拟识别器无响应。四个正例需要直接读图并打开对应的单聊。另四个用例检查仅文字授权、无模型授权和负面分区均不会触发误点 |
| frame | 3 | 用 RGBA_8888 的 ImageWriter 和 ImageReader 检查高清原帧与缩略预览。识别第二行，验证替换、清空及过期后的绑定失效 |

`live` 和 `reader` 都覆盖纯画布、可访问标题与画布姓名混合、深色新姓名、仅群聊与聊天记录、画面有姓名但无可点击行五种情况。`look` 还核对无效行号、重复行、群聊或记录标签、额外动作和指令等回复不会覆盖本机证据。每个场景只允许一次搜索输入，且不能发生误操作。脚本逐项检查场景名称、动作计数、视觉证据与唯一结束码，缺失或重复都会报错。

### 构建和运行视觉测试

构建工具、环境变量和临时签名沿用上文配置。默认只构建，不访问设备。可用 `-Suite` 加上表中的名称选择单套，省略时包含全部八套，共 66 个场景。新版测试需使用同时支持 `ContactHit` 和混排识别的发布包。

测试中的无节点导航先用发布包里的 `ContactHit` 校验当前窗口、覆盖区域、控件和实际包名，再验证换成其他包名会被拒绝。随后在合成 Activity 内派发触摸，核对跳转后的标题。该方式不启用系统无障碍服务，无法替代真实手机上 `dispatchGesture` 的验证。点击合成页面和模型请求回放均不代表消息已经送达。

```powershell
pwsh ./scripts/android-window-tests/run-visual.ps1 -BuildOnly
pwsh ./scripts/android-window-tests/run-visual.ps1 -Serial emulator-5554 -ReleaseApk ./release-x86_64.apk
pwsh ./scripts/android-window-tests/run-visual.ps1 -Serial emulator-5554 -ReleaseApk ./release-x86_64.apk -Suite reader
```

运行前请准备干净、已解锁的 API 34 及以上 x86_64 ranchu 专用模拟器。启用飞行模式，确认无 IP 路由、无活动默认网络、无启用的无障碍服务，主用户停在 `com.android.launcher3` 或本目录的测试界面。预装已签名、不可调试、内含 x86_64 原生库与中文 OCR 资产的 `app.kivio.mobile.local` 单 APK。脚本核验本地签名和已安装包的 SHA-256，仅安装所选测试包，不调整设备设置，不卸载签名冲突的旧测试包。早期单独构建的测试包使用不同签名，遇到冲突请换用干净的 QA 模拟器。

脚本向终端输出合成测试结果，不导出截图。第 67 版 QA 构建（Android versionCode 84）的原始离线回放通过 23 个场景，每例查询一次，误操作为零。该次 `look` 测试的十张请求图片均为 1344 × 537 像素，实际裁剪范围取决于模拟器的布局。这些结果仅覆盖合成窗口、本机中文识字和内存回复，不能据此判断真实 QQ 账号、ARM64 真机或付费模型的表现。

# Kivio Mobile 14 · Android 应用操作调研与实现

## 任务从对话开始

| 参考的手机交互 | Kivio 测试版 14 的处理 | 边界 |
| --- | --- | --- |
| [Eta 的设备授权](https://github.com/Mangi-11/Eta/blob/main/app/src/main/kotlin/io/github/mangi/eta/ui/screens/enhance/SystemEnhanceScreen.kt) | 任务只显示下一步需要的操作。权限管理按设备状态显示开启、授权或管理。Shizuku 已授权时不再申请 Root。 | 无障碍、系统助理、Root 和模块作用域仍需系统或管理器确认。 |
| [Eta 的任务控制](https://github.com/Mangi-11/Eta/blob/main/app/src/main/kotlin/io/github/mangi/eta/agent/runtime/GuiControlCoordinator.kt) 和 [显示生命周期](https://github.com/Mangi-11/Eta/blob/main/app/src/main/kotlin/io/github/mangi/eta/agent/virtualdisplay/VirtualDisplayController.kt) | 一项任务占用一个独立显示。收起界面后继续运行，完成或停止时清理，结果回到原对话。可从任务页回看。 | 同时只执行一项手机操控任务。系统或应用不允许分离显示时会停止。 |
| [DSH Go 的手机操控](https://github.com/xian-Prototype/DSH-Go/blob/main/docs/guide/zh/04-phone-control.md) | 在原对话、任务胶囊和通知中暂停、继续或停止。在线模型可按次授权，保留的授权可撤销。发给规划器的文字尝试隐藏长号码，已检测出长号码的页面不发图。 | 未增加跨应用常驻悬浮球或用户自定义的逐应用策略。识别不到的文字和纯图片仍可能含有隐私。 |
| Kivio 手机与电脑 | 先判断命令指向已配对的电脑还是手机。明确的闹钟和设置操作交给系统，需要逐步决策才进入手机规划。在线规划通过 Kivio Rust Agent SDK，显示、授权与执行均由 Android 管理。 | 手机授权不会覆盖电脑授权。复杂任务能否完成还取决于所选模型、目标应用和系统。 |

在 LSPosed 里，普通应用作用域只启用「交给 Kivio」快捷菜单。Android 14 及以上可另外选择「系统框架」并重启设备。Kivio 使用 libxposed 102 的系统启动回调和远程偏好变更通知，只有系统进程回传本次握手凭据后才显示副屏已连接。单独勾选普通应用不能开启副屏，启用副屏也无需为每个目标应用勾选菜单。长按电源仍走 Android 数字助理。

[Gemini 的唤起浮窗](https://support.google.com/gemini/answer/14554984?co=GENIE.Platform%3DAndroid&hl=en)提供了停留在当前应用发问的参考。Kivio 的试用入口和系统助理共用浮窗，只有后者可接收本次系统提供的页面上下文。

## 如何判断任务是否由模型规划

点聊天上方的任务卡，在「任务详情」里核对计划、操作记录和调用次数。「本机控件导航」表示这次只执行了可直接识别的导航。06 版的 13 步测试在指令里指定了多次切换，验证了执行长度和副屏隔离，不能用来证明模型能自行拆解任务。

对于需要综合判断的目标，即使某个关键词已经匹配到应用，07 版也会在支持的功能范围内向当前模型请求应用顺序和各自要查的信息。模型每轮根据实际页面选择动作。跨页面时，[TaskMemory](android/src/phone/java/app/kivio/agent/TaskMemory.kt) 临时保留此前看到的文字，每轮最多带入四段，每段最多 1000 个字符。旧页面的控件编号和图片不会跟随。更改目标、完成任务或结束服务时清除这些片段。

## 一句话是怎样执行的

例如「看看秒表，再查看下载目录里的图片」。不必指定使用时钟或文件管理器。

1. 对话框和唤醒浮窗把完整目标交给 [决策模型](android/src/main/java/app/kivio/agent/GoalPlan.kt)。默认跟随对话模型，可在设置的模型分组单独选择。规划只用原话、唤醒上下文是否存在及手机具备的功能类别。模型一次列出有序目标，具体应用名在本机绑定。没有单独配置时使用同一套工具协议。专用模型第一次规划超过 12 秒或计划格式无效时，在任何工具执行之前由对话模型重试。应用名称、包名和授权在手机上核对，界面文字不能扩大执行范围。不同模型的控件和图片授权相互独立。
2. 先使用 Kivio 以前验证通过的 Root。独立进程从标准输入接收本次任务凭据，连接时必须重新核对 UID 0、凭据和进程身份。检测到 su 文件本身不会触发授权。Root 未领取副屏且无法连接时，可以改用已握手的 LSPosed 系统模块。两者均未配置就绪时才选择已授权的 Shizuku。任一进程领取副屏后不切换宿主。系统须能隔离副屏焦点和键盘，锁屏、显示失效、操作服务断开或会话到期时结束。支持重新打开任务卡，收起卡片不取消任务。
3. [ClickService](android/src/phone/java/app/kivio/agent/ClickService.kt) 通过 [Android AccessibilityService](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService) 按显示器查窗口，每轮读取新树。核对包名和窗口，收集可见文字、控件类型、资源名、选中状态和可用滚动方向。跳过输入的内容，遇到密码或标明敏感的节点暂停。普通文字也可能有隐私，向外部模型发送前需要同意该服务的后台任务授权。
4. [本机导航](android/src/phone/java/app/kivio/agent/NavigationGoal.kt) 按用户点名的页面尝试定位，必要时尝试导航菜单或滚动，不消耗模型调用。只有按钮被选中、出现标题等证据才判断已经到达，不能只看文字出现。浏览器画布、自绘控件和界面语义缺失会降低成功率。
5. 规划后的明确操作可由本机直接执行。需要进一步判断时，[AgentPlanner](android/src/phone/java/app/kivio/agent/AgentPlanner.kt) 把目标、允许的应用名、近期步骤、可见文字和结构化控件交给当前模型。已安装的本机模型使用手机上的推理引擎，在线任务通过 [Rust 适配层](rust/src/mobile.rs) 交给 Kivio Agent SDK 临时会话，沿用当前模型对应的 Chat Completions 或 Responses 和思考参数。Android 层核对任务代次、窗口和控件后才执行。本轮停止信号和正常聊天互相独立。每次只收一个决定。在线模型首次使用按配置授权，可选仅本次或记住此模型，后者可在权限管理中撤销。只有允许按需识屏并授权当前模型时，控件不足或模型请求补充画面才会发送副屏图。旧版的纯文字授权不自动扩展到图片。预览副屏需要显示缓冲区，持续显示与把图片发送给模型是两件事。
6. [执行服务](android/src/phone/java/app/kivio/agent/BackgroundService.kt) 再次校验目标，并通过 [节点操作](https://developer.android.com/reference/android/view/accessibility/AccessibilityNodeInfo) 点击、滚动或在空搜索框填入指令中的原文。应用切换仅使用任务内的应用。每次动作后比较页面再决策。模型可请求等待、补充信息或报告结果，结果可能有误，建议核对。涉及购买、登录、发出消息等操作要由本人接管。
7. 重复无进展会暂停，允许补充目标继续。结果按对话和消息编号写回发起任务的对话。保存指令和最终回复，不保存控件树和截图，已删除对话不会被重建。没有固定八步上限。会话总计 15 分钟，完成时自动释放副屏。系统不允许副屏时不在主屏补点。Android 仍可能拒绝[后台启动应用](https://developer.android.com/guide/components/activities/background-starts)，也可能由应用自身的单实例策略引发窗口冲突，测试时请避免同时使用同一个应用。

## 具体借鉴了什么

| 参考资料 | 关注的问题 | Kivio 中的取舍 |
| --- | --- | --- |
| Eta [任务循环](https://github.com/Mangi-11/Eta/blob/87a9f5c12b261abec1a9dddff6fe85f845bf3640/app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentLoop.kt) 和 [副屏控制器](https://github.com/Mangi-11/Eta/blob/87a9f5c12b261abec1a9dddff6fe85f845bf3640/app/src/main/kotlin/io/github/mangi/eta/agent/virtualdisplay/VirtualDisplayController.kt) | 任务、画面、焦点和用户接管各有独立状态 | 后台服务持有任务，卡片只负责预览和控制。先检查独立显示能力，卡片可随时收起 |
| [Freedive 控制说明](https://github.com/LarryWg/freedive/blob/HEAD/docs/control-commands.md) 和 [控件测试](https://github.com/LarryWg/freedive/blob/HEAD/src/androidTestControl/kotlin/dev/freedive/ControlNodeTest.kt) | 控件与画面分别授权，输入框内容和按钮名称如何区分 | 模型可以只读控件。仅授权且按需识屏时才可自动查看副屏图，输入内容不作为标签，重复名称不盲点 |
| [Joyride 的窗口选择](https://github.com/fundotinc/joyride/blob/HEAD/kernel/service/src/inc/fun/joyride/skydive/SkydiveWindows.kt) | 当前窗口会变，输入目标可能敏感 | 副屏绑定显示器、窗口和应用，点击前重新获取目标 |
| [SkyTaps 的 ScreenReader](https://github.com/himanshujain112/skytaps/blob/HEAD/app/src/main/java/io/github/himanshujain112/skytaps/control/ScreenReader.kt) | 子节点文字、可滚动方向、异常树的边界 | 合并按钮内部说明，限制遍历深度与数量。搜索框与普通编辑框分开 |
| [GKD 节点时效](https://github.com/gkd-kit/gkd/blob/HEAD/gkd-app/src/androidMain/kotlin/li/gkd/app/matching/query/A11yNodes.kt) 和 [AutoJs6 坐标边界](https://github.com/SuperMonster003/AutoJs6/blob/HEAD/app/src/main/java/org/autojs/autojs/core/accessibility/AccessibilityNodeInfoHelper.kt) | 控件在翻页后失效，同名按钮的边界不同 | 操作前刷新并匹配名称、边界、状态和窗口。副屏实测发现时钟标签页有缓存滞后，已改为重新取树 |
| [Skydive Android](https://github.com/vamsipolineni/skydive-android) 与 [DroidDive](https://github.com/wafleaidev/DroidDive) | 如何在手机上把界面树交给模型 | 使用受限动作集合，省掉每轮图片编码与上传。支持用户自选兼容服务 |
| [Mobilerun Portal](https://github.com/droidrun/mobilerun-portal) 与 [mobile-agent](https://github.com/CaiZongyuan/mobile-agent) | 按编号引用元素和导出状态 | 编号只用于本次观察，不暴露对外的通用手机控制端口 |
| [Freefall](https://github.com/colonelpanic8/freefall)、[Droidance](https://github.com/ybblab/Droidance)、[MiniSkydive](https://github.com/MiG-NJU/MiniSkydive) | 可收起的控制条、虚拟空间与语音交互 | 主对话显示任务进度，通知可停止。语音与文本进入同一判断流程 |
| [UIAutomator2](https://github.com/openatx/uiautomator2) 和 [Appium Android](https://github.com/appium/appium-android) | 测试时识别控件、检查页面是否真的改变 | 用 Android 测试环境验收，不要求用户在电脑运行自动化框架 |
| [Shizuku API](https://github.com/RikkaApps/Shizuku-API) 与 [libxposed API](https://github.com/libxposed/api) | 如何使用已有授权 | 系统框架与菜单分开申请。副屏服务只接受当前任务的启动和手动迁移命令。无障碍负责页面核对及操作。 |

轻量包的可选图片功能使用 Google 官方的[文字识别](https://developers.google.com/ml-kit/vision/text-recognition/v2/android)和[图片分类](https://developers.google.com/ml-kit/vision/image-labeling/android)按需模块。缺少 Google Play 服务时本机图片识别可能不可用。副屏控件导航、用户批准的模型副屏图分析不依赖这两项模块。

## 检索范围

GitHub 以 `skydive android` 检索时返回 40 项，其中 33 项取得根目录 README。下列清单保留同名运动工具、移植、分支和缺少说明的项目，便于复查。另按 Android 自动化、无障碍和虚拟显示主题补查上表相关项目。只有上表列出源码的部分做了相应源码抽查，未逐个安装，也不代表 GitHub 全部同类软件。

1. [fundotinc/joyride](https://github.com/fundotinc/joyride)
2. [LarryWg/freedive](https://github.com/LarryWg/freedive)
3. [colonelpanic8/freefall](https://github.com/colonelpanic8/freefall)
4. [platypii/BASElineFlightComputer](https://github.com/platypii/BASElineFlightComputer)
5. [AlexanderDetkov/droid](https://github.com/AlexanderDetkov/droid)
6. [chongyangzhang92-hub/codex-go](https://github.com/chongyangzhang92-hub/codex-go)
7. [dafaaifiando/skydive-fold](https://github.com/dafaaifiando/skydive-fold)
8. [thekaifansari01/Jarvis-OS-Agent](https://github.com/thekaifansari01/Jarvis-OS-Agent)
9. [StarLight1212/open-skydive-mobile](https://github.com/StarLight1212/open-skydive-mobile)
10. [PHANTOMTONYT/line](https://github.com/PHANTOMTONYT/line)
11. [jpbonch/skydiver](https://github.com/jpbonch/skydiver)
12. [kisara115522/Skydive-Mobile](https://github.com/kisara115522/Skydive-Mobile)
13. [yash1501-arch/SkydiveAndroid](https://github.com/yash1501-arch/SkydiveAndroid)
14. [I-Believe-I-Can-Fly/SkydiveLogbook](https://github.com/I-Believe-I-Can-Fly/SkydiveLogbook)
15. [Whom001x/Skydive-Android](https://github.com/Whom001x/Skydive-Android)
16. [vamsipolineni/skydive-android](https://github.com/vamsipolineni/skydive-android)
17. [nilsejlertsson/EpicSkydiver](https://github.com/nilsejlertsson/EpicSkydiver)
18. [digitalica/skydivekompasroos](https://github.com/digitalica/skydivekompasroos) （未取得 README）
19. [ankitanant21-stack/ankitanant21-stack](https://github.com/ankitanant21-stack/ankitanant21-stack)
20. [ajufeng/skydive-android-copy](https://github.com/ajufeng/skydive-android-copy)
21. [arsh-aitech/ai-skydive-android](https://github.com/arsh-aitech/ai-skydive-android) （未取得 README）
22. [y521188/skydive](https://github.com/y521188/skydive)
23. [SoCalSkydiver/skydive-log-android-releases](https://github.com/SoCalSkydiver/skydive-log-android-releases)
24. [Nomi011/NoseDive-](https://github.com/Nomi011/NoseDive-) （未取得 README）
25. [spaidevelopment/Drawgen](https://github.com/spaidevelopment/Drawgen) （未取得 README）
26. [usman-97/SkyDiverAndroidApp](https://github.com/usman-97/SkyDiverAndroidApp) （未取得 README）
27. [wafleaidev/DroidDive](https://github.com/wafleaidev/DroidDive)
28. [himanshujain112/skytaps](https://github.com/himanshujain112/skytaps)
29. [MAnderson95/skydive_gps_app](https://github.com/MAnderson95/skydive_gps_app) （未取得 README）
30. [wildlava/skydiving-formations](https://github.com/wildlava/skydiving-formations)
31. [kargnas/joyride](https://github.com/kargnas/joyride)
32. [wspi/Sky-Zone](https://github.com/wspi/Sky-Zone) （未取得 README）
33. [StarLight1212/open-skydive-moblie](https://github.com/StarLight1212/open-skydive-moblie)
34. [kuba88pl/GoSkydive-mobile-app](https://github.com/kuba88pl/GoSkydive-mobile-app)
35. [VoidGravity/skydive-android](https://github.com/VoidGravity/skydive-android)
36. [ColeMcGregor/SkyDiver](https://github.com/ColeMcGregor/SkyDiver)
37. [Manoj-11-Dahal/skydive-phone](https://github.com/Manoj-11-Dahal/skydive-phone)
38. [gc40800/joyride-skydive](https://github.com/gc40800/joyride-skydive)
39. [wildlava/skydiving-formations-lite](https://github.com/wildlava/skydiving-formations-lite)
40. [its-zain-dev/skydroid](https://github.com/its-zain-dev/skydroid)


### 手机测试版 12

对照 Eta 的[运行浮层](https://github.com/Mangi-11/Eta/blob/87a9f5c12b261abec1a9dddff6fe85f845bf3640/app/src/main/kotlin/io/github/mangi/eta/agent/runtime/AgentRuntimeOverlayHost.kt)和[可见性策略](https://github.com/Mangi-11/Eta/blob/87a9f5c12b261abec1a9dddff6fe85f845bf3640/app/src/main/kotlin/io/github/mangi/eta/agent/overlay/AgentOverlayVisibilityPolicy.kt)，Kivio 的进度窗口随任务服务创建和销毁。只在主屏放置小尺寸、不可获取键盘焦点的进度控件。它不参与副屏控件读取和点击。权限操作交还应用完成。

## 助理接入和语音目录

在没有其他语音识别服务的 Android 16 系统上，默认助手名称仍有可能显示为 Kivio，而系统实际没有绑定。对照 [Android 16 初始化逻辑](https://android.googlesource.com/platform/frameworks/base/+/android16-release/services/voiceinteraction/java/com/android/server/voiceinteraction/VoiceInteractionManagerService.java) 和 [Eta 的服务声明](https://github.com/Mangi-11/Eta/blob/87a9f5c12b261abec1a9dddff6fe85f845bf3640/app/src/main/AndroidManifest.xml)，手机包声明了可发现的低优先级识别服务。系统入口只转交本机识别，不能调用配置在 Kivio 内部的云端语音服务。安装包检查需要同时核对默认助手、交互服务、识别服务及实际窗口，覆盖安装后还要整机重启复测。

系统支持时使用 [Android 语言检测和切换](https://developer.android.com/reference/android/speech/RecognizerIntent#EXTRA_ENABLE_LANGUAGE_SWITCH)，范围为普通话和美式英语。OpenRouter 官方地址使用独立的[转写模型目录](https://openrouter.ai/docs/guides/overview/multimodal/stt)和[朗读模型目录](https://openrouter.ai/docs/guides/overview/multimodal/tts)，朗读模型按 PCM 兼容性筛选并读取音色。转写仅在录音完成后提交内存中的 WAV 音频。没有声音或取消时不提交该段录音。其他兼容服务使用其实际协议。

语音协议参考 [Eta 的识别](https://github.com/Mangi-11/Eta/blob/87a9f5c12b261abec1a9dddff6fe85f845bf3640/app/src/main/kotlin/io/github/mangi/eta/agent/voice/asr/StreamingSpeechRecognition.kt)和[合成](https://github.com/Mangi-11/Eta/blob/87a9f5c12b261abec1a9dddff6fe85f845bf3640/app/src/main/kotlin/io/github/mangi/eta/agent/voice/tts/StreamingSpeechSynthesis.kt)。本地协议测试使用虚构密钥和回环服务，不能替代供应商账号和真机音频链路实测。

### 副屏接管

从小窗点「接管」可直接操作副屏，点「移到主屏」会结束自动控制并交还同一任务。只有应用、用户、显示和任务都能核验时才执行。系统拒绝时留在副屏，迁移结果无法确认时提示核实。主屏正在使用的应用不会被强行移走。消息发送、身份核对或受保护页面不会显示迁移按钮。

当前独立副屏仅面向 Android 14 及以上的设备所有者用户。工作资料及多用户任务不跨用户迁移。兼容性取决于系统的焦点与输入法隔离、应用的多显示支持、框架版本，以及授权服务是否运行。

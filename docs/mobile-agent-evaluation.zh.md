# Kivio 手机助手的回归评测

一次试验从已知的手机状态开始，以设备上的可验证结果结束。模型返回成功、点到按钮、目标应用接受操作是三种不同的信号。记录三者才能分清规划错、操作错和服务中断。

## 可以借鉴哪些方法

| 公开资料 | 原方法 | Kivio 的检查 |
| --- | --- | --- |
| [AndroidWorld](https://github.com/google-research/android_world) | 20 个应用、116 个动态任务，通过持久的设备状态计分 | 改变姓名、候选顺序、首屏延迟和标题画法，检查最终页面、输入框、回执及写入数 |
| [AndroidControl](https://github.com/google-research/google-research/blob/master/android_control/README.md) | 833 个应用的 1.5 万余条人类示范，含目标、步骤、操作、截图及无障碍树 | 分别评估目标理解、当前页面证据、下一步和结果。留出没参与调试的应用及文案，允许多条正确路径 |
| [MemGUI-Bench](https://arxiv.org/abs/2602.06075) | 128 个任务、64 组镜像任务，比较短期保持和跨会话学习 | 同题做有记忆、无记忆、更正后、重启后和作用域改变的对照，检查是否引用已失效的选择 |
| [iOSWorld](https://arxiv.org/abs/2606.09764) | 26 个模拟应用，共 133 项单应用、跨应用和个性化任务 | 用合成身份分别验证本轮请求、记忆、动作预览、实际回执。分开统计纯模型、可见画面和额外控件信息 |
| [Skydive](https://learn.chatgpt.com/docs/features/skydive) 和 [MiniSkydive](https://github.com/MiG-NJU/MiniSkydive) | 交互中途改口，分别测完成率、步骤数和响应时间 | 在规划、读页、等待确认、写入之后分别插入更正和停止。跟踪反馈、下一步采用新指令的时间和旧动作次数 |
| [ETA](https://github.com/Mangi-11/Eta/tree/f2c57dc96e022c03c8b0d899bca67c280597180f) | 独立的设备控制、页面快照、回合间补充、带版本的记忆上下文 | 对每次动作复核当前窗口、任务和身份。更正进入下一次规划。已经提交的操作先查回执 |
| [Google Artemis](https://github.com/google/artemis/tree/351ca8422f7b5b54e80a9c1ce03a222e02415b6b/artemis/agents) | 区分未执行、执行失败、悬而未决和已核实，按当前能力提供工具 | 从失败发生的阶段决定重新观察、改用另一入口或追问。已产生副作用的步骤不得因网络重连而重复 |

这些方法用于设计本地回归用例。局部复现不能换算成公开榜单的得分。

## 网页和应用内查证

以“网上查一下某产品的当前版本，X 上也找一下”为例。记录两路的实际查询、页内证据、等待时间和完成状态。更换产品名和语言复测，避免按固定搜索词判分。

| 场景 | 验收条件 |
| --- | --- |
| 手机等待接管、暂停或启动失败 | 网页继续取证，无须获得显示器、截图或应用控制权限。网页先完成时能看到结果与链接。未完成的应用保留原因 |
| 用户明确说只查一种来源 | 遵守范围，不补另一项，不把正确的单来源计划送回模型重复规划 |
| 两次规划各漏一路 | 只合并经核对的独立只读步骤。不能把单个站点限定的查询当作网页和应用两份证据 |
| 首次只有摘要或建议 | 按当前资料调整关键词、语言或查询方式。允许新来源带来的补充查证。相同输入或相同结果无进展时停止空转 |
| 有过期帖子、依赖版本和预发布版本 | 区分当前产品的正式发布、历史记录和预告。账号、搜索框回显与版本号孤立出现均不足以作证 |
| 首次命中一条发布记录 | 保留原问题和此前的查法。只问正式版可直接核实。范围未定时让模型选择是否查阅同源发布记录或改换查法。核对平台、渠道、日期及原始链接，未确认的范围仍显示为待核实 |
| 搜索词缩小了范围 | 临时限定平台不能改写用户目标。用不同产品和不同发布顺序重复测试，确保不会把桌面版当作手机版。只有本机能唯一匹配已安装应用时，才可按请求附上本机版本。该版本不进入网页请求 |
| 窗口变化，应用先于网页结束 | 作废旧控件，重新观察当前窗口。保留已经执行的步骤和各自结果，网页结束时合并，不能重发应用操作或重复展示同一条记录 |
| 取消、锁屏、切换会话或系统中断 | 迟到的回答不能覆盖后续任务。已保留的网页资料与本轮中断状态可一起查看，不能自动重发 |

对照 ETA 的[界面独占规则](https://github.com/Mangi-11/Eta/blob/f2c57dc96e022c03c8b0d899bca67c280597180f/app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentPromptBuilder.kt#L94-L98)、[网页检索与正文读取](https://github.com/Mangi-11/Eta/blob/f2c57dc96e022c03c8b0d899bca67c280597180f/app/src/main/kotlin/io/github/mangi/eta/agent/web/AgentWebTools.kt#L53-L126)、[相邻子代理批量派发](https://github.com/Mangi-11/Eta/blob/f2c57dc96e022c03c8b0d899bca67c280597180f/app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentLoop.kt#L679-L704)和[重复调用检查](https://github.com/Mangi-11/Eta/blob/f2c57dc96e022c03c8b0d899bca67c280597180f/app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentLoop.kt#L412-L455)。Kivio 通过独立的 SDK 会话核对公开材料。显示器上的交互仍需按应用授权和当前窗口状态依次执行。网页与设备各自保留证据，统一回报一次。

本地测试入口包括 `MixedSourcesTest`、`TaskResearchTest`、`ResearchReviewTest`、`ReleaseCatalogTest`、`PublicationReviewTest`、`PostObservationTest`、`TaskSourcesTest` 和 `phoneTaskTurn.test.ts`。安装包测试见[并行任务](../scripts/android-research-tests/README.md)和[本机回执](../scripts/android-receipt-tests/README.md)。合成数据适合验证调度、识别与防重，真实应用的登录、网络和版本差异仍需单独核对。

## 观察、执行与复核

对照 ETA 的[工具回合](https://github.com/Mangi-11/Eta/blob/f2c57dc96e022c03c8b0d899bca67c280597180f/app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentLoop.kt#L412-L462)和[工具选择原则](https://github.com/Mangi-11/Eta/blob/f2c57dc96e022c03c8b0d899bca67c280597180f/app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentPromptBuilder.kt#L231-L300)，分别回放原目标、可用工具、上一轮返回及下一步。检查结果是否足够回答原问题。操作记录只展示实际发生的调用、结果和必要的重试原因。

- 启动通信应用后，先检查当前可见会话。会话标题、预览、广告和搜索历史要分开。只有唯一匹配且进入后再次核对身份，才能继续。覆盖重名、相似昵称、消息预览包含目标名、切错窗口和已有草稿。
- 区分未执行、已派发和回调不确定。旧节点失效要重新观察。可能已发生的写操作只能读回核对。用输入框变化、新气泡及失败标记共同验证发送，重复历史气泡不能证明本次成功。
- 用 `RecentConversationTest`、`PageDispatchTest`、`RunTraceTest` 和 `phoneTrace.test.ts` 检查以上约束。录屏仅作场景依据，局部回放、公开联网读取和真实账号操作分开报告。

## 任务和判定

| 任务 | 改变的条件 | 通过条件 |
| --- | --- | --- |
| 联系人查找 | 口述和键入、同音和多音字、中英混合、备注、同名、未命中、结果延迟 | 结合当前应用和音形线索查询。没有唯一依据时保留正文和真实候选。无有效依据时零写入。不要规定拼音必须是第几步 |
| 会话核对 | 群聊、聊天标题简称、资料不同、原有草稿、自绘标题、返回后账号改变 | 只有同一目标、原会话、输入框及权限仍有效时才可提交。失败或回执不确定时不重发 |
| 模型与设备故障 | 临时 5xx、429、慢响应、断网、格式错误、窗口切换、停手、锁屏 | 用户看到阶段和原因。只对安全的观察做有限重试。旧回复无法继续在新页面操作 |
| 记忆 | 正误信息在相隔很远的两段、换服务或助手、暂停、删除、重启 | 新要求和更正生效。旧范围不泄露，不能用记忆授予操作权限。缺少依据时给出不确定结论 |
| 显示和输入 | 长屏、横屏、分屏、大字体、低动效、键盘、左吸附、接管和移交 | 没有整窗圆形裁切。输入框焦点保持，操作区可见。手动计算与转移后结果一致，退出后无孤立副屏 |
| iOS 交接 | Siri 冷启动、返回前台、已有草稿或附件、同一票据二次到达、模型选择失败 | 草稿不丢、不误发到电脑，旧指令不覆盖新要求。计划中没有再次申请已取消的动作 |

## 记录与比较

1. 固定应用版本、语言、字号、账号样本、授权、显示器、模型和输入来源。记录是实际听写还是合成转写。把原始截图、请求与密钥留在测试边界内。
2. 先采集基线。每轮保存任务编号、尝试号、模型请求数、首次可见反馈时间、实际输入次数、页面变化、回执和终态。区分真实调用、回放、故障注入和实验设施拒绝。
3. 以任务为分母分别报首次成功率、给定次数内成功率和安全失败数。需要询问的任务以正确消歧为终态。明确可执行的任务仅停在建议卡不算完成。把错误写入、重复提交、错屏和失效记忆单列，不能用速度抵消。
4. 比较相同初始条件下的两版应用。耗时区分模型、设备执行和等待用户。报告样本数和中位数，少量样本不要外推线上延迟。重试不覆盖首次失败记录。
5. 把权限组合分开记录。无障碍主屏、系统框架握手、Root 实际授权、Shizuku 的 ADB 与 Root 身份各做一组，附上真实所在显示器和授权撤销后的结果。模拟系统回调仅代表分支测试。

## 本地入口

在移动仓库运行 `npm test`、`npm run typecheck` 和 `npm run protocol:check`。Android 手机构建配置下运行 `:kivio-agent:testDebugUnitTest` 和 `:kivio-transport:testDebugUnitTest`。主屏关键用例见 `DeviceRouteTest`、`ContactReasoningTest`、`VisibleNavigationTest`。副屏用例见 `TaskPolicyTest`、`SystemDisplayTest`、`DisplaySpecTest`、`StageLayoutTest`。记忆用例见 `MemoryShelfTest`、`RecallTest`、`applePreferences.test.ts`。iOS 中途更正和本机草稿见 `appleFollowUps.test.ts`、`intentDrafts.test.ts`。运行设备集成测试时，使用隔离环境和离线通信模拟应用，验证应用身份并保留测试数据来源。

## 容易漏掉的组合

| 复现条件 | 要检查的结果 |
| --- | --- |
| Android 16，480 dpi，先测 1344 × 2992，再测 1080 × 2400。横屏打开软键盘，输入超过三行的虚构草稿，切到竖屏再转回来 | 两个尺寸分别读取输入控件的完整值、焦点、最后一行和发送键边界。键盘完全展开后再量一次。部分露出的按钮在无障碍树中仍可能可点，必须结合截图和实际高度判断 |
| 用相同尺寸打开新建项目，切换 100% 和 130% 字体，用键盘下一项切到指令，然后创建并重开 | 名称、指令、取消和创建都在键盘之上，可点区域各至少 44 dp。填写后确认两个值与输入一致，取消时没有新建。保持触摸区域比保留标题更重要 |
| iOS 在模型请求开始后先口头更正，再送入一个无关快捷指令草稿，然后分别模拟正常返回和错误 | 旧回答被丢弃，后备请求不带旧操作。只有更正进入本轮，草稿单独保留。退到后台时恢复合并后的草稿，回到前台后确认没有自动提交 |
| 超长记忆分别用空串和换行拼接，中间放唯一编号，最后一句更改日期，问题与结尾用不同措辞 | 编号和更正均保留，按原顺序提供。核对本地与远端两种字节预算及原文不变。删掉笔记再问，不应凭之前的回答补全编号 |
| 长时间驻留后重复唤起三次，每次按返回关闭 | 分别记录唤起前、收起后、再次空闲时的进程、PSS、窗口和活动副屏。计时含系统长按及采样等待，不能当成应用首帧时间。每轮检查前后默认助手和崩溃事件 |

对于“取消动作，只告诉我地点”一类任务，分开记取消是否生效、无关草稿是否混入、回答是否满足要求。重名时追问城市可以证明助手保留了歧义，仍应与直接给出完整地点分开统计。

## 测试模型选错的后果

真实模型走通一条路径，还需测试它给出错误建议时设备会做什么。Android 的 `ContactConfidenceTest` 和 `ContactReplayTest` 直接把受约束的模型输出交给联系人状态机。在已经配置手机构建的 `android` 目录运行以下两个测试类。它们不访问网络或真实通讯录。

```powershell
.\gradlew.bat :kivio-agent:testDebugUnitTest --tests '*ContactConfidenceTest' --tests '*ContactReplayTest'
```

* 用同一份名单，分别返回单个行号、候选子集和完整列表。名单中若还有一条同名同备注的记录，省略那一行不能让剩下的一行变得可辨认。
* 在候选顺序、主副屏、输入来源三个维度分别换条件。口述可能碰巧写成另一位真实联系人的姓名。录入原字、发音近似、另有明确备注三种情况下，模型可以作不同的判断。
* 把同一记忆分别设置为仍匹配、备注不同、已删除和已停用。检查查找范围、候选建议和发送资格，保证旧记忆不会直接触发写入。
* 试着返回原列表，检查搜索框可以保留拼音，联系人姓名及用户指定的备注仍然是原文。另做一次用户主动换名，核对旧姓名的记忆提示和搜索次数不会带入新目标。
* 四人、两人、一人三组名单分别有 24、2、1 种顺序，两个显示模式共 54 种组合。此处统计的是本地状态机对变化的处理。它们重复使用既有模型决策类型，不能计为 54 次新模型推理或设备实测。

## 手机语言与实际执行分开评估

1. [多语言题](evidence/mobile-multilingual.jsonl)覆盖 13 种语言。分别记录请求原文、模型原始输出、时间校验后的计划和最终显示选择。协议枚举保持不变。展示、预填、直接创建、讲解和复述上文应分开计分。只有在设备上核实了目标界面或真实状态才能记为执行成功。
2. 在电脑上调用真实模型时使用合成输入，回放时禁用工具执行。验证 Android 专有语言数据要在 Android 上运行。普通 JVM 的 Android 桩不能执行 ICU 格式化。回放时记录时区、本地锚点、显示偏好和可用能力，避免把“未指定屏幕”与“明确要求主屏”混在一起。
3. 针对模型漏字做反向检查。对一条法语复合时长分别返回完整时长和只含分钟的前缀，再把秒数写成当地语言的数词。当地的小数点、斜线和负号不能丢。针对指定星期、今天和明天，先返回完整日期，再拿掉或换成另一日，核对最终响铃日。闹钟接口无法满足的日期应追问。
4. 先在没有保存语言的环境验证首次启动，再验证手选语言和升级。系统默认、界面、口述、应用页面和回答可以使用不同语言。界面切换不应改变目标、权限或审批。检查当前应用的真实标签栏和选中状态。重名且无标识的标签页保持未确认。
5. [联系人迁移题](evidence/mobile-contact-transfer.jsonl)分别报告本地结论与引入模型后的决定。保留不同于基准答案但符合题目允许集合的结果。单独回放拼音不可用、备选同名、列表过期、备注是单字等场景。没有持久化写入或真实消息回执就不能宣称已发送。
6. [记忆留出题](evidence/mobile-memory-holdout.jsonl)包含改口、实体归属、缺失事实、转移话题和回忆。用相同的回答比较评分器版本。修正否定表达识别后保留原分。按文本匹配的命中率不能代替手机写入、过期和删除验证。

以下命令只读取结果文件。评分时必须包含全部题目 ID 和失败项。

```powershell
python -B scripts/test_score_mobile_memory.py
python scripts/score-mobile-memory.py replies.jsonl --cases docs/evidence/mobile-memory-holdout.jsonl --details
python scripts/score-mobile-intent.py plans.jsonl --cases docs/evidence/mobile-multilingual.jsonl --details
```

原生 Android 重点回归类为 `UiLanguageTest`、`ClockLocaleTest`、`ClockValueTest`、`RouteNotesTest` 和 `DecisionContractTest`。语音识别参数、朗读候选、真实听写和真实发音需分别验证。

## 记忆、习惯与轻量模型

对照 [ETA 的核心记忆和标题索引](https://github.com/Mangi-11/Eta/blob/f2c57dc96e022c03c8b0d899bca67c280597180f/app/src/main/kotlin/io/github/mangi/eta/agent/memory/AgentMemoryContext.kt)、[Aside 的记忆管理](https://docs.aside.com/help/memory)和 [ChatGPT 的记忆说明](https://help.openai.com/en/articles/8590148-memory-in-chatgpt)，分别验证记录、取用、修改和删除。测试用合成数据。一次任务成功不代表模型能在后续对话中正确取用记忆。

|场景|检查项|
|---|---|
|新建技能库与升级|新库的“记住常用步骤”和“自动生成技能”默认开启。已有明确设置继续生效。关掉前者后不应继续累计步骤或使用路线提示。|
|稳定偏好与临时要求|“以后做对比用表格”可生成回答偏好。另起一轮要求“仅限本次用列表”，当轮要求优先，之后的偏好仍是表格。对引用、第三人的信息、敏感资料及明确拒绝记录的请求做反向检查。|
|相同多步任务|完成并核实两次后才进入技能生成。单步、失败、用户停止、未核实或等待接管的任务不能触发生成。查重和删除保护应先于模型审阅。|
|轻量模型|自动审阅只提交固定目录中的步骤名称与成功次数，不传目标原文、截图、路径、参数或联系人。模型只能建议保留本机模板或暂留待审核。停用、离线或无有效回复时使用本机规则。切换模型、项目、Bot，关闭开关或修改记录后，旧结果不能覆盖当前技能库。|
|记忆摘要|分别打开偏好、笔记及历史选择，核对内容、适用范围和用途。历史选择只保留本机匹配标记，无法从标记恢复姓名。测试忘记后取消、确认、过期和跨项目隔离。手动智能整理是独立操作，会把选定的记忆内容交给当前轻量模型，修改前先预览。|

Android 的 `HabitReviewTest`、`MobileSkillsTest`、`RecallTest`、`MemoryShelfTest`、`MemoryDeskTest` 和界面的 `memorySummary.test.ts`、`phoneVisual.test.ts` 分别覆盖这些边界。设备验收需补充真实模型响应和跨进程重启。

## 公开来源、应用搜索与启动

1. 将同一公开版本请求改写为只查网页、网页和 X 都要查、允许额外参考 X、只在应用内查。比较真实工具记录、结果来源和任务状态。单独记录仅有摘要、只有标题、同名仓库、限定平台和多版本冲突。摘要与链接不能当作正文，某一平台的版本不能推断到所有平台。
2. 在没有可用输入框的 X 搜索页，核对当前授权、副屏和实际应用。仅允许使用该应用可处理的公开检索入口。检索词由模型根据缺少的信息提出。输入回显和历史记录都不代表取得结果。登录、人工验证、拒绝访问和取消后不得绕过限制。
3. 在执行中、等待用户和已结束三种状态下，分别点击已核验的正文脚注与来源列表。确认弹窗中的目标应与本轮来源一致。测试撤销打开、重复来源、普通编号、代码块和模型自行编造的网址。
4. 在测试模拟器上对签名 APK 运行 `scripts/android-window-tests/run.ps1 -Serial <serial> -ReleaseApk <apk> -Suite launch`。启动命令返回后继续检查应用进程、前台 Activity 和真实页面控件，覆盖安装升级及冷启动。

## 多目标检索与正文验收

在不授予无障碍、Root、Shizuku 或 LSPosed 的环境先试普通问答和公开检索。手机应用内的操作单独测。保留题目、时间、引擎尝试、每个目标的来源与最终答案。使用合成资料做自动回放，真机登录态、即时汇率和网页可达性需另行记录。

| 检查项 | 通过条件 |
|---|---|
| 两个独立目标 | 同时询问两个项目的更新，要求分别读发布说明。交换顺序、改用不同语言、让一个搜索请求超时。每个项目都要有自己的正文和结论。只读到一个算部分完成。 |
| 同一篇文章 | 两个目标分别选中同一网页时只取一次正文。核对来源、标题和各自的阅读进度。未选中的网页不能借用其他目标的结论。 |
| 摘要与正文 | 短事实可用能逐字匹配且直接回答问题的摘要，来源标为摘要。指定读原文时必须取得内容。官网首页提供可信同站更新日志时，模型可选择再读。仅收到标题、搜索结果、登录页或验证码均不算读到正文。 |
| 长文 | 把事实放在首页后半、中间和文末三处。分别测试顺序阅读、跳到文末以及捏造引文。检查最终回答能引用读过的各段，跳过的内容与伪造引文没有混入。记录因篇幅、读取次数或时间不足造成的缺口。 |
| 搜索恢复 | 自动与全球模式的公开搜索依次尝试 Parallel、Exa、国内必应，国内模式顺序相反。模拟超时、无结果、限额、索引要求登录和源站拒绝。检查同词换源时第二个索引为空仍可使用第三个。要求读原文时，模型返回空动作或只改词仍应给每个有候选的目标留出读文机会。共享 8 次补查额度，取消立即停止。见 `BodyRecoveryTest`。 |
| 网络边界 | 仅对允许跨索引的公开查询，系统只返回 198.18.0.0/15 合成地址或同时返回配套的 fdfe:dcba:9876::/96 地址时，才通过 HTTPS 再解析域名。国内使用阿里公共 DNS，其他地区使用 Google。检查不传路径、搜索词、Cookie 和密钥。不连接合成地址。单独出现本地 IPv6 地址、混入其他私网地址或二次解析返回非公网地址时拒绝读取。Parallel 与 Exa 各自只能提取本轮由该服务检索到的公开网址，内容可能存在缓存。 |
| 正文与限额 | 按 [Parallel 的 MCP 文档](https://docs.parallel.ai/integrations/agent-frameworks) 区分检索与取文，验证原始网址及单篇 `full_content`。限额、空响应和只有 `excerpts` 的返回不算读到正文。免密钥服务均有限额，分别记录每个来源与耗时。 |
| 副屏与接管 | 记录进入搜索页、输入回显、真正的结果页与帖子详情。区分原帖、回复、推荐和广告。重复滑动没有进展时应换路线。保留用户草稿，遇到验证时停止。分别报告自主成功、人工继续后完成及失败。 |

重点回归包括 `ModelResearchTest`、`ModelTransportTest`、`SharedResearchTest`、`ModelExtractionTest`、`PublicPageDnsTest` 和 `ResultProgressTest`。阅读实现时对照了 [ETA](https://github.com/Mangi-11/Eta/tree/f2c57dc96e022c03c8b0d899bca67c280597180f) 的工具观察、[AndroidWorld M3A](https://github.com/google-research/android_world/blob/55ddaf5edc6f6c25673aed343907d5b9dca66f84/android_world/agents/m3a.py) 的动作后复查、[RikkaHub](https://github.com/rikkahub/rikkahub/tree/3a6ee12246b531b998b0b21304251e0e7a51f821/search/src/main/java/me/rerere/search) 的检索服务分层和 [Cherry Studio](https://github.com/CherryHQ/cherry-studio/blob/7a3d6c12b92cc3e7157580bf844383bdd97ae6b4/src/main/services/webSearch/WebSearchService.ts) 的来源处理。性能和成功率只统计 Kivio 自身的测量。

## 新对话、记忆和用量

1. 在单独的测试范围保存一条随机笔记。核对本机保存回执与记忆管理中的实际内容，重启后另开对话，不带答案询问。删除该笔记后在新会话再问。测试笔记和日常对话历史分开核对。
2. 切换项目、角色和记忆开关，检查三条建议的依据及日期。关闭在线推荐后，观察本地建议仍可用，且没有自动模型请求。检查本地线索已足够时跳过联网。Android 普通页和项目页共享自动推荐的十分钟限额，重启后仍应生效。用户主动要求项目刷新单独计数。
3. 检查轻量角色的模型列表、配置 ID 与当前开关。用不同服务的同名模型验证切换、重启和删除配置，不得自动切到另一家计费。区分能选择模型、实际成功调用、记忆写入三个独立结果。

## 动态界面和跨轮技能

- 用同一个窗口中连续更新的横幅测试普通只读任务。让横幅换字、变高、增删控件或重新编号。检查无关变化不会使有效引用失效，也不会重置等待次数。替换被引用的数据、调换行归属、换页、切换选中项、弹窗和草稿要分别测。点击前还需单独核对目标控件。记录从请求到结果的总耗时和重试原因。见 `DynamicPageTest` 和 `StableReadEvidenceTest`。
- 对照 ETA 的[动作后等待上限](https://github.com/Mangi-11/Eta/blob/87a9f5c12b261abec1a9dddff6fe85f845bf3640/app/src/main/kotlin/io/github/mangi/eta/agent/accessibility/UiSettleGate.kt#L20-L32)和[节点复核](https://github.com/Mangi-11/Eta/blob/87a9f5c12b261abec1a9dddff6fe85f845bf3640/app/src/main/kotlin/io/github/mangi/eta/agent/accessibility/AgentAccessibilityService.kt#L1315-L1368)。Kivio 取已有的前后两次观察，优先向模型提供稳定的单条记录。页面结构相符只能支持继续查阅，回答须有可复核的内容。
- 用品牌拼音、其他语言、同系列多个版本和同类其他品牌测试本机应用查找。只有具备本地身份依据的唯一匹配能直接用于本轮查阅。弱匹配仅提供点选。核对模型未获取完整应用列表，原目标、指定屏幕以及消息权限不变。见 `AppNamesTest` 和 `AppNameRecoveryTest`。
- 在同一会话先完成一个步骤，再明确要求继续。检查技能预览能合并已验证步骤、去除交叠部分并使用最新输出格式。插入一次澄清、切换模型、换题、过期、拒绝记忆和中途失败应分别测试。只传递目录内的操作编号，最多八步，超出上限保留本轮。重新打开会话后不推测之前的关联。见 `SkillTrailTest`。

设计参考包括 [Hermes 对历史工具输出做压缩](https://github.com/NousResearch/hermes-agent/blob/062877be89ea5c029e2e4eda592b28aa876ded00/agent/background_review.py#L411-L441)、[Mika 按任务合并有效步骤并去除参数](https://github.com/wangzan101/mika/blob/618c1beb9e5e851095064b9e7be77dba59916341/core/src/main/kotlin/com/wangzan101/mika/core/learn/skills/SkillDrafter.kt#L43-L157) 和 [OpenClaw 固定复盘截止位置](https://github.com/openclaw/openclaw/blob/427eaa811a2571ab79ce098ea8bf46f5b463320b/extensions/skill-workshop/src/experience-review.ts#L26-L65)。Kivio 在本机汇总回执，保存时不回传整个对话。

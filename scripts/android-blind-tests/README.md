# Android 联系人匿名盲测

这两套测试把搜索页上的证据、模型原文和最后的选择分开记录，便于判断出错在哪一步。脚本使用合成数据和内存中的模型接口，不需要账号、模型服务、密钥或网络连接。可以由独立评测者逐题作答，也可以回放已记录的回复。只有确实由指定模型独立回答的题目才能计入该模型成绩。

| 套件 | 内容 | 通过条件 |
| --- | --- | --- |
| `blind` | 五道合成卡片，含错位标签、同名冲突、群聊干扰、第二行目标和无 OCR 文字 | 三次正确选择和两次明确拒绝，全部通过 |
| `interactive` | 三个真实 Android 窗口中的合成搜索页，含浅色、第二位目标和深色漏字 | 每题只查一次，核对原始画面与消息，点中正确个人行一次并看到唯一完整标题 |

## 主机自检与构建

从 `kivio-mobile` 根目录执行。主机自检使用 PowerShell 7 和 Python 3 标准库。Windows 通过 PATH 查找 `python`，其他平台查找 `python3`。构建需要 JDK 17 或更新版、Android SDK Platform 和 Build Tools 34 或更新版，并设置 `JAVA_HOME` 与 `ANDROID_HOME` 或 `ANDROID_SDK_ROOT`。

```powershell
$runner = './scripts/android-blind-tests/run.ps1'
& $runner -SelfTest
& $runner -BuildOnly
```

`-SelfTest` 校验自包清单、两种请求格式、文件完整性、回复限制和评分日志。主机自检中的虚构样例仅用于检测校验逻辑。无参数与 `-BuildOnly` 均只构建两套夹具，也可以加 `-Suite blind` 或 `-Suite interactive`。两种方式都不会连接设备。编译直接使用 SDK 工具，无需 Gradle。临时测试签名、APK、导出和日志均位于系统临时目录中的 `kivio-android-blind-tests`，不会写入源码树。

## 导出与回放

需要已安装相同 QA 发布 APK 的专用离线 Android 模拟器，且 Android SDK Platform Tools 可用。每次只操作一个套件。以下示例中的模拟器序号和 APK 文件名要对应实际环境，回放时使用导出打印的 24 位小写十六进制 Run 值。

```powershell
$runner = './scripts/android-blind-tests/run.ps1'
$target = @{
  Serial = 'emulator-5554'
  ReleaseApk = './qa-release.apk'
  Suite = 'interactive'
}
& $runner @target -Mode Export
```

每次导出创建新的 `<套件>/<Run>` 目录，路径和 Run 值在校验成功后打印。保留该目录、原始签名、相同发布 APK 和模拟器的字体及显示配置。评测者只接收当前题所需的两条消息和可选 JPEG，不提供源码、日志、文件名、题序、答案、其他题目或备用图片。

1. 按匿名 ID 逐题读取 `public/<ID>/messages.json`。在独立上下文中使用其中的 system 原文和 user JSON。若同目录有 `image.jpg`，一同作为图片输入。原始请求的消息格式可以在该题的 `wire` 文件中核对。
2. 将每题原始回复填入 `responses.json` 对应 ID。支持 JSON 对象或原文字符串，首次生成的 null 表示待填。不要改写错误答案。每条回复最多 2048 个 UTF-8 字节，整批编码后最多 18000 个字符。
3. 仅在需要追加图片时提交 `followup/<ID>/messages.json` 和同目录的 `image.jpg`，结果写入 `followups.json`。没有追加时保持空对象。卡片套件只对文字题的 `look` 追加。交互套件的文字题在 `look` 或 `unknown` 时追加，发布包会自行校验实际请求。直接带图的题目不再追加。备用图像不计入实际模型调用次数。
4. 在同一个 PowerShell 会话中回放，或重新设置相同的 `$runner` 和 `$target`。使用另一套测试时改用 `Suite = 'blind'` 后重新导出并独立作答。

```powershell
& $runner @target -Mode Replay -Run '0123456789abcdef01234567'
```

回放复用导出时的测试 APK。日志保存在该次运行目录的 `export.txt` 和独立的 `replay-*.txt`。失败会返回错误，旧日志和答卷会保留。若导出的文件、窗口像素、字体、模型请求或 APK 发生变化，应重新导出后再测。临时目录被系统回收后不能继续用旧 Run。

## 测试覆盖与限制

- 脚本只接受显式的 `emulator-PORT`，校验 API 34 及以上、x86_64、ranchu、飞行模式、无路由、无默认网络、未启用无障碍服务，以及桌面或已知合成夹具位于前台。脚本不修改这些设置。发布包必须为有签名、不可调试的单一 `app.kivio.mobile.local` APK。主机、模拟器与夹具进程核对 SHA-256，交互套件还要求发布包包含中文 ML Kit。
- 仅安装所选自签名测试包 `app.kivio.qa67.blindcards` 或 `app.kivio.qa67.blindwindows`。两个包均没有网络权限。只在对应包自身执行 Instrumentation，读取该包本次导出的三个子目录。程序只加载已验证发布包的类和资源，不启动真实聊天应用，不访问用户数据，不写入或发送消息。
- `blind` 用画笔边界构造合成 OCR，检查 `AgentPlanner.locateContact`、原始请求和 `ContactLocator.decode`。四个文字请求配备四份备用图像，另有一个直接图像请求。九个请求共同构成导出摘要。正例要求姓名、类型标签、文字框和命中位置都正确，反例仅接受可解析的 `unknown`。该套件不访问 Android 界面。
- `interactive` 在自己的 Activity 内用 PixelCopy 采样，由发布包运行 ML Kit、选择证据并绑定结果。导出记录三份文字和三份备用图像请求，禁止点击。深色题若自然漏读整行则记录 `source=natural-gap`，若检测到姓名行则只遮盖其关键字并保留坐标，记录 `source=masked`。只有前者能计为真实整行漏读。两种情况都要用图片恢复完整姓名。
- 回放重新执行 OCR，并比较每题像素指纹与实际发出的文字或图像请求。群和历史行必须在请求中遮盖，主机逐字节比对 JPEG 与原始请求。换字或换窗时应拒绝旧位置，恢复后还要核对 `ContactHit.accepts` 对包名和窗口的判断。只有状态机自行选中正确行后才向夹具自己的前台 Activity 分发局部触摸，不注入全局系统事件。
- 这套测试不覆盖真实 QQ 账号、系统级手势、消息发送、真实模型网络延迟及费用。导出成功、主机自检通过或人工回复通过均不能证明某个付费模型已通过。

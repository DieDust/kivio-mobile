# Android 网页与手机并行任务离线测试

这组测试从模拟器上已安装的 Kivio 发布 APK 加载 DEX 和原生库，运行真实的查询校验、重试调度、结果合并与取消逻辑。测试引擎在内存里提供合成网页和固定的改词建议。它不登录账号、不请求网络、不调用模型，也不打开 X 或操作手机界面。

在 `kivio-mobile` 目录中使用 PowerShell 7。主机自测只检查预期日志和清单，覆盖缺项、重复、摘要错误、误报手机已完成、运行失败、申请联网权限和测试目标错误。

```powershell
pwsh -NoProfile -File scripts/android-research-tests/run.ps1 -SelfTest
```

编译需要 JDK 21 以及 Android SDK Platform 和 Build Tools 34 或更高版本。设置 `JAVA_HOME` 和 `ANDROID_HOME` 后运行以下命令。测试包会在临时目录内编译、签名、验签并检查对齐及权限。以上两种模式均不会连接设备。

```powershell
pwsh -NoProfile -File scripts/android-research-tests/run.ps1 -BuildOnly
```

## 在专用模拟器运行

使用 API 34 或以上的 x86_64 模拟器，开启飞行模式，保持无网络路由、无默认网络、未启用无障碍服务。预先安装单 APK 的 `app.kivio.mobile.local` 非调试版，并确保它含有 `lib/x86_64/libkivio_phone.so` 和新版 `TaskResearch.detach`。将参数替换为你的模拟器序号、AVD 名称和对应的本地 APK 文件。

```powershell
pwsh -NoProfile -File scripts/android-research-tests/run.ps1 -Serial emulator-5554 -AvdName OfflineQA -ReleaseApk ./release-qa.apk
```

脚本比对本地 APK 与已安装 APK 的 SHA-256，并校验实际加载的原生库与 APK 内的原生库相同。如果工作树存在本地编译的 x86_64 库，也会核对它。原生库在打包时如经裁剪，需要安装对应的 Android NDK。

脚本只安装零权限测试包 `app.kivio.qa.research`，若已安装同名包会停止。测试在自己的进程中运行。结束时再次核对模拟器和测试包摘要，只卸载本轮安装的测试包。成功日志包含两行摘要、七行检查结果、`RESEARCH PASS` 和 `INSTRUMENTATION_CODE: -1`。

## 验收范围

| 检查项 | 预期行为 |
| --- | --- |
| JNI 取消与并发 | 取消旧请求不会停止新请求、手机决策或定时任务。已完成和格式错误的请求句柄无法复用。用无效地址在联网前终止调用。 |
| 查询范围 | 中英文与搜索运算符可用。拒绝偏题、隐私内容和控制字符。 |
| 证据与改词 | 引文保留预发布版本后缀。改词保持原主题、时效和来源限制，拒绝原样重试与虚构版本号。区分搜索为空和访问受限，不向已拒绝请求的来源换词重试。 |
| 版本识别 | 从混有 nightly、侧栏、旧版和依赖版本的合成更新日志中提取明确标记的稳定版。 |
| 手机先失败 | 分别模拟一次、两次网页查询为空。下一轮应收到已试过的查询与结果，第二次空结果后仍可换语言找到原文。核对实际请求顺序，只交付一份结果，网页标为完成，手机步骤保留待处理。 |
| 网页先完成 | 重复启动不再查网页，手机步骤独立完成后总进度为 2/2。 |
| 中途取消 | 首次网页结果送达前后分别取消。仅保留已收到的证据，迟到的回调不更新界面、不重复提交。 |

这组测试无法评价付费模型能否自行提出有效的下一步，也无法证明真实网页、应用搜索或网络可用。

# 使用主仓的独立 Host 和 Link

手机安装和打包只依赖本仓库。联调使用桌面工作区的真实源码和 Cargo 指定的产物目录。原九份兼容补丁已退役。桌面整合基线为 [`c14e7cfd`](desktop-revision)。构建时保留实际工作区中后续的更新。

在手机仓库根目录运行以下命令。两个脚本也接受已构建的可执行文件路径，或在目录后加 `--check` 仅查找现有二进制。构建 Host 需要桌面仓库已安装 npm 依赖。脚本只在本地构建，不启动或部署服务。

```sh
npm run protocol:check -- ../Kivio
HOST=$(bash scripts/host.sh ../Kivio)
LINK=$(bash scripts/link.sh ../Kivio)
KIVIO_LAB_WATCH=1 KIVIO_LAB_PREVIEW=1 ./node_modules/.bin/tsx scripts/core-lab.ts "$HOST"
KIVIO_LAB_WATCH=1 KIVIO_LINK_CATALOG_LAB=1 KIVIO_LINK_PUSH_LAB=1 bash modules/kivio-transport/tests/run.sh "$HOST" "$LINK"
```

协议检查只读取两边的聊天类型、事件与同步 schema，以及手机端生成的校验器。省略桌面路径时只核对手机仓库内的校验器。联调旧构建时按其能力去掉文件订阅和模型库条件读取的测试开关，核对基础功能仍可用。

测试只使用临时目录、回环代理、独立账号和可控模型。Android 模拟器的 .lab.integration 包单独信任限时证书。正式包不接受测试证书。通知测试见[传输验证](../docs/transport-checks.md)。

## 断线与恢复

与桌面仓库的 `docs/design/kivio-platform/connection-reliability.md` 对照验收。手机上的每条授权线路只允许一次连接尝试，手动重试和网络恢复共享进行中的尝试。连接失败时等待 0.5–1 秒再试，后续等待区间依次扩大至 1–2、2–4、4–8、8–16、15–30 秒，在区间内随机取值。连接收到有效目录并继续保持 25 秒后清除失败次数。进入后台时停止倒计时，回到前台重新建立授权连接。等待设备确认时单独每 5 秒查询。登录失效、指纹不符或协议不兼容时停止自动重试。恢复后按原授权和命令编号核对未确认的发送结果。

在手机仓库执行 `npm test` 检查抖动、换网、登录失效和发送回执。执行 `bash modules/kivio-transport/tests/run.sh` 检查[原生心跳](../modules/kivio-transport/README.md)。传入上方的 Host 与 Link 两个二进制文件时，还会在真实的本地直连、双隧道上核对带编号应答。真机验收需另外覆盖锁屏唤醒、车载或热点网络切换、Wi-Fi 与蜂窝网络间连续切换。

要复现宿主在多次掉线后仍长时间等待的问题，先按上方步骤设置 `HOST` 和 `LINK`，然后执行以下命令。

```sh
KIVIO_LINK_RESTART_LAB=1 KIVIO_LAB_WATCH=1 KIVIO_LINK_CATALOG_LAB=1 KIVIO_LINK_PUSH_LAB=1 \
  bash modules/kivio-transport/tests/run.sh "$HOST" "$LINK"
```

脚本仅中断自己启动的本地 Link 子进程，保留两台宿主、临时数据库和签名密钥。连续重启三次，双隧道稳定 30 秒后再重启一次。每隔约 100 毫秒检查双隧道是否都已恢复，并核对原授权是否仍可用。最后一次恢复的 4 秒上限用于发现退避没有重置的回归，仅适用于本地测试。手机会话在重启实验结束后建立，已打开的手机会话在切网时能否恢复需要另外验证。

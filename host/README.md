# 使用主仓的独立 Host 和 Link

手机安装和打包只依赖本仓库。联调使用桌面工作区的真实源码和 Cargo 指定的产物目录。原九份兼容补丁已退役。桌面整合基线为 [`c14e7cfd`](desktop-revision)。构建时保留实际工作区中后续的更新。

在手机仓库根目录运行以下命令。两个脚本也接受已构建的可执行文件路径，或在目录后加 `--check` 仅查找现有二进制。构建 Host 需要桌面仓库已安装 npm 依赖。脚本只在本地构建，不启动或部署服务。

```sh
HOST=$(bash scripts/host.sh ../Kivio)
LINK=$(bash scripts/link.sh ../Kivio)
KIVIO_LAB_PREVIEW=1 ./node_modules/.bin/tsx scripts/core-lab.ts "$HOST"
KIVIO_LINK_PUSH_LAB=1 bash modules/kivio-transport/tests/run.sh "$HOST" "$LINK"
```

测试只使用临时目录、回环代理、独立账号和可控模型。Android 模拟器的 .lab.integration 包单独信任限时证书。正式包不接受测试证书。通知测试见[传输验证](../docs/transport-checks.md)。

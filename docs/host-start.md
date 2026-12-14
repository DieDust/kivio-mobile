# 在 Mac 上启动 Kivio 并连接手机

这份指南适用于从主仓构建独立 Host 的 Mac。Mac 上的 Host 保存项目和会话、运行 Agent 和 Bot。使用手机时，请保持 Mac 开机、唤醒、联网，并让 Host 持续运行。

第一次使用建议先用独立数据目录启动，再通过 **Kivio Link** 登录。需要一个可用的 Link 服务和它支持的登录账号。已有可信 HTTPS 入口时可以直接配对。同时使用两种方式时，首次核验后手机只显示一台电脑。

## 1. 准备当前 Host

如果电脑端已开启远程访问，可直接在手机登录同一个 Link 账号，不必再启动独立 Host。开发联调需要桌面仓库已安装构建依赖。请在手机仓库根目录执行下列命令，或将第一行改成已有新版 Host 的绝对路径。

```sh
HOST=$(bash scripts/host.sh ../Kivio)
"$HOST" --help
```

检查帮助中有 `up`、`pair`、`status` 和 `link`。旧版独立分发包的兼容补丁已退役，详见[主仓构建说明](../host/README.md)。

## 2. 启动 Host

下面所有命令都使用 `$HOME/.kivio-mobile-host` 保存数据。**新目录初始为空**，不会自动带入桌面端已有的项目、模型密钥或历史。以后请继续使用同一目录。

如果要沿用桌面端资料，先在桌面端确认实际数据目录、项目和模型配置，退出桌面端及其他使用此目录的 Host，完整备份后，将下文每一处 `$HOME/.kivio-mobile-host` 换成已确认的目录。启动后原有定时任务和消息渠道也可能恢复运行。一个目录同一时间只能由一个实例使用。

在刚才的终端窗口 A 中启动 Host。

```sh
umask 077
"$HOST" up --data-dir "$HOME/.kivio-mobile-host" --port 3773
```

看到 `HTTP Endpoint` 为 `http://127.0.0.1:3773` 后保持窗口 A 开着。这个地址仅限 Mac 本机访问。按 ⌘T 开一个新标签页 B，在 B 中回到手机仓库根目录，再执行管理命令。

```sh
HOST=$(bash scripts/host.sh ../Kivio --check)
umask 077
"$HOST" status --data-dir "$HOME/.kivio-mobile-host"
```

确认 `Server Running` 为 `true`，记下 `Environment ID`，后面用它核对手机连到的环境。想先在 Mac 上查看工作区，可以运行以下命令，把输出的 `Pairing URL` 完整复制到这台 Mac 的浏览器中。这个链接包含一次性凭据，请勿转发。

```sh
"$HOST" pair --data-dir "$HOME/.kivio-mobile-host"
```

## 3. 选择一种手机连接方式

### 方式 A · Kivio Link

连接数据会经过 Link 服务。请只使用你信任的服务，无需将 Mac 的 3773 端口开放到公网。

1. 在 B 中登录。下面以 GitHub 为例，服务支持 Google 时也可以把 `github` 换成 `google`。按终端提示在浏览器里核对并完成这次登录。

   ```sh
   "$HOST" link login --data-dir "$HOME/.kivio-mobile-host" --provider github --require-approval true
   "$HOST" link status --data-dir "$HOME/.kivio-mobile-host"
   ```

2. 等待 `Linked` 和 `Tunnel Connected` 都变成 `true`，可重复运行上面的第二条命令。若使用[自托管 Link](link-service.md)，登录命令末尾需加 `--relay-url https://link.example.invalid`，把示例地址换成自己的服务地址。手机也要在登录页点击当前服务地址，填入同一个地址并选择“检查服务”。
3. 在手机选择“使用 Kivio Link”，用**同一服务的同一账号**完成手机自己的浏览器登录，返回 App 后选择“刷新设备”。打开刚才的电脑，查看等待批准时显示的验证码。
4. 在 B 中查看待批准的请求。只在自己的 Mac 上查看输出，避免分享整段内容。

   ```sh
   "$HOST" link status --data-dir "$HOME/.kivio-mobile-host" --json
   ```

5. 确认 `pendingDeviceApprovals` 中的 `verificationCode` 与自己手机上的验证码一致。把下一条命令中引号内的文字替换成该验证码，运行后在手机上点“重新连接”。浏览器登录码和设备验证码用途不同。

   ```sh
   "$HOST" link --data-dir "$HOME/.kivio-mobile-host" --approve-device '替换为手机上的验证码'
   ```

### 方式 B · 可信 HTTPS 直接配对

需要一个手机能访问且系统信任证书的 HTTPS 地址。只有本机地址或局域网 HTTP 时，建议使用方式 A。单独传入 `--url` 只会指定配对链接中的地址，不会配置证书或网络入口。

1. 确认 HTTPS 入口指向正在运行的 Host。以下命令中的 `https://host.example.invalid` 要换成你的真实入口。每台手机请单独生成配对码。

   ```sh
   "$HOST" pair --data-dir "$HOME/.kivio-mobile-host" --url 'https://host.example.invalid'
   ```

2. 手机点“直接配对”，在“电脑的 HTTPS 地址”填入同一个 HTTPS 地址，不带 `#pair=` 及后面的内容。点“核对电脑”，对照地址和第 2 步的 `Environment ID`。标识不一致就停止。
3. 在“配对码”填入终端的 `Pairing Code`，点“确认配对”。配对码 5 分钟内有效且仅能使用一次。过期或已被浏览器使用时，重新运行上面的命令。

**代理配置提示**　同一台 Mac 上的反向代理可转发到 `http://127.0.0.1:3773`。保留外部 Host 及端口、原始路径和查询参数，正确设置 `X-Forwarded-Proto` 为 `https`，透传 `Authorization` 和 `DPoP`。确保 `/api/v1/`、`/oauth/token` 可达，`/ws/v1` 支持 WebSocket 升级。不要记录凭据或带票据的请求地址。

## 4. 检查连接与日常使用

打开手机的设备详情，在“诊断”中核对环境标识和权限。看到“允许写入”且已有可用模型时，可在测试会话发送“请只回复收到，不调用任何工具”，在 Mac 端的同一会话核对消息和回复。模型调用可能产生费用。遇到超时，先看“交付记录”和原会话再决定是否重发。

停止时，在 A 中按 Control+C，等待进程退出。重启时进入程序目录，重复第 2 步的启动命令即可。关掉 Host 期间，手机不能让这台 Mac 执行新任务。

| 现象 | 先检查什么 |
| --- | --- |
| 找不到程序或 `No such file or directory` | 确认已进入程序文件夹。也可在终端输入 `cd` 和一个空格，再从访达拖入该文件夹并回车。 |
| 端口被占用 | 将启动命令中的 3773 换成空闲端口，例如 4773。若使用反向代理，同步修改其指向。 |
| 目录已被占用或退出码 75 | 检查桌面端和以前的 Host，正常退出原实例。不要手动删除锁文件。 |
| `Server Running` 为 `false` 或 `No running Kivio server owns` | 检查 A 中的启动输出，确认 A 和 B 指定了完全相同的数据目录。 |
| Link 列表为空或电脑离线 | 核对两端的服务地址、账号、Mac 唤醒状态和 `Tunnel Connected`。检查是否有待批准请求，再刷新设备。 |
| 直连能核对电脑，连接却失败 | 检查配对码是否已使用、手机和电脑时间、证书、代理转发的地址与 WebSocket 升级。 |
| 已连接却看不到项目，或只能查看 | 先核对环境标识、数据目录及权限，再检查可用模型。部分操作还要求兼容版本的 Host，旧版可能不支持按轮次停止等功能。 |

**移除与撤权**　手机仍在手边时，先处理待发消息和草稿，再从设备详情选择“撤销授权”。“从手机移除”只清理本机记录。若手机丢失，Link 用户可在 Mac 上按方式 A 第 4 步查找 `approvedDevices`，确认目标设备后，使用其完整 `thumbprint` 撤权。直接配对的会话需在对应电脑的“远程访问”中单独撤销。

```sh
"$HOST" link --data-dir "$HOME/.kivio-mobile-host" --revoke-device '替换为目标设备的完整 thumbprint'
```

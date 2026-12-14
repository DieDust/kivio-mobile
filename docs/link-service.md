# 自托管 Kivio Link 服务

这个可执行文件供自托管环境使用。构建和校验不会启动常驻进程，不会将服务暴露到公网。安装手机 App 不需要在手机上运行此文件。

## 本地构建

在 Mobile 仓库根目录运行以下命令。脚本直接在指定的桌面工作区通过 Cargo 锁文件构建联调服务，按 Cargo metadata 定位并输出可执行文件路径。可传入已构建的二进制路径。此构建不包含测试代理、临时根证书或模拟分发器。

```sh
link=$(bash scripts/link.sh ../Kivio)
shasum -a 256 "$link"
```

对已经有数据的实例先备份私有配置和数据库，确保同一时间只有一个进程写入。

## 部署配置

保持后端只监听本地回环，由自己的 HTTPS 反向代理提供可信的证书、原始 Host 和 WebSocket 升级。核对 `KIVIO_LINK_PUBLIC_URL` 中的外部路径前缀和端口，签名按这个地址校验。示例域名仅作占位。不要把令牌或密钥写入命令行或公共配置。

```sh
umask 077
export KIVIO_LINK_BIND=127.0.0.1:8795
export KIVIO_LINK_PUBLIC_URL=https://link.example.invalid/mobile
export KIVIO_LINK_DB_PATH="$HOME/.kivio-link/private/relay.sqlite"
export KIVIO_LINK_SIGNING_KEY_PATH="$HOME/.kivio-link/private/cloud-mint.json"
```

由运维管理进程使用上面 `$link` 指向的可执行文件启动服务。默认自托管密码注册关闭。只有在隔离且可控的实例需要开放密码注册和登录时才显式设置 `KIVIO_LINK_ALLOW_PASSWORD_AUTH=true`。既有服务可继续采用原来的设备授权与 OAuth 配置。

## 可选移动提醒

推送默认关闭。要启用相应通道，手机和宿主都必须连接此 Link，宿主具备 `nativePushRelay` 能力，运行中的授权允许完整环境访问，宿主启用通知，手机用户主动选择接收提醒。独立直连仍使用应用内收件箱。

* Android 需要兼容 UnifiedPush 和 Web Push VAPID 的分发服务。仅对可信的自托管服务配置 `KIVIO_LINK_UNIFIEDPUSH_PREFIX`，值为以斜线结尾的精确 HTTPS 前缀，例如 `https://push.example.invalid/notify/`。禁止使用通配符或从请求自动导入域名。采用 Link 集中注册时不用设置宿主侧 `KIVIO_UNIFIEDPUSH_PREFIX`。
* iOS 需要匹配签名和 App 的 APNs 权限，Link 侧显式设置 `KIVIO_LINK_APNS=1`，在 Link 签名文件同目录以 0600 权限放置 `mobile-apns.json`。文件字段为 `teamId`、`keyId`、`bundleId`、`environment`、`privateKeyPem`。后者是 Apple 颁发的 PKCS#8 签名私钥。环境使用 `development` 或 `production`，与客户端签名一致。服务未携带真实 Apple 密钥，尚未通过真实 APNs 投递验收。
* 未配置通道时保持应用内收件箱与回前台补读。构建中没有 Firebase SDK，也不会自动注册 FCM。

移动令牌和 VAPID 私钥由服务保存在签名文件同目录的 `mobile-push.json`，目录 0700、文件 0600。将此目录排除在自动同步、日志和一般备份之外。不要记录注册请求正文、端点、Authorization、DPoP 或 WebSocket 查询参数。宿主保留与收件箱事务一致的有界重试队列，Link 只接受带宿主短时签名、有效设备授权和未过期路由的投递请求。

启用时手机向 Link 查询可用性，以 Host 的 `mobilePushLeaseSeconds`、Link 的 `maxLeaseSeconds` 和 86400 秒三者的最小值申请提醒租约。即使服务返回同一条路由，手机仍会续订 Host，并通过 `device_push_key` 确认登记成功。显示的有效期取两端截止时间中较早者。旧端缺少上限字段时保留原来不超过一小时且不超过控制授权剩余时间的策略。

控制令牌过期后，仍在租期内的提醒只提供通用信息。点击后需要按原环境与授权核对最新状态。租期届满后，需重新连接电脑以恢复提醒。长期后台休眠没有持续收件保证。

撤销时优先在手机关闭推送并确认服务端注销，再解除宿主授权。无法在线确认时本机立即丢弃映射，服务端按授权到期和租约清理。需紧急停用时撤销服务配置并重启服务，停用期间请通过收件箱补读。

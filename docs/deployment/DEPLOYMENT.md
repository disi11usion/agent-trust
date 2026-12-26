# 部署与演练

这篇说明怎样在本机演练、准备新主机，以及备份和恢复。日常发布由[自动更新](AUTO_UPDATE.md)完成，已上线的版本和回退边界见[发布记录](RELEASES.md)。

本文的命令不授予远程发布或数据库升级权限。正式环境的停写、升级和恢复都要另行审批。

## 组成

||本机演练|生产|
|---|---|---|
|Pod|18 个|17 个|
|网络|35 个|32 个内部网络|
|数据库|`agent_trust_test`|`agent_trust_demo`|
|入口|容器内的边缘代理|宿主机 Caddy|
|业务端|https://localhost:8443|https://agenttrust.qifanwu.me|
|追溯台|https://trace.localhost:8443|https://agenttrust-trace.qifanwu.me|

只有平台能访问数据库和平台私钥。十个角色、编排、商户和日历分别挂载自己的身份。生产环境按路径摘要和专用标签认领资源。

生产流量按以下路径进入，套接字路径相对于 `/srv/agent-trust`：

|来源|去向|
|---|---|
|业务页面与 `/api/*`|Caddy → `run/business.sock` → 业务端，页面来自 `release/business/dist`|
|追溯台页面与 `/trace-api/*`|Caddy → `run-trace/trace.sock` → 追溯台，页面来自 `release/trace/dist`|
|两个应用的只读查询|平台容器内的 8080 端口|
|签名原件|平台容器内的 19100 采集端口|
|凭证转交 `/api/runs`|业务端 → 编排的 `run-inlet:19101`|

平台和编排的端口都不映射到宿主机，外部访问不到 Actuator、数据库和管理端口。`/run/*` 已关闭，付款、排期和恢复用演练脚本复验。环境只接受合成业务输入和本地模拟执行。

`AGENT_NETWORK=compose` 是 Rust 端已有的容器寻址取值，不会调用 Compose。

## 本机演练

需要 JDK 25、Bun、Rustup、Python 3.11+、OpenSSL 3+、sha256sum 和 Chrome。macOS 先启动 Podman Machine。

首次启动前，把 `deploy/host/prepare.sh` 复制到 `deploy/private/evid77` 并执行 `sh prepare.sh rehearsal`，再按[批准身份与契约](#批准身份与契约)手工配置 `private/rehearsal`。已有测试栈只有在身份完整时才能复用。CI 使用临时测试夹具，部署程序本身不写入批准件。

在仓库根目录运行：

```sh
./scripts/check.sh full
python3 -B deploy/local.py start --built
python3 -B deploy/pull/payload.py deploy/bundles/agent-trust-demo.tar.gz
# 核对 SHA256SUMS 后继续
python3 -B scripts/integration/evidence-edge-test.py
python3 -B deploy/rehearse.py all
(cd apps && node check-demo.mjs)
python3 -B deploy/local.py stop
```

还没有构建产物时，去掉 `--built`，由启动脚本构建。演练只使用 `agent_trust_test` 和 `deploy/private/evid77`，停止后保留测试卷。

运行包里有平台 JAR、三个 Linux 可执行文件，以及 `business` 和 `trace` 两个目录。每个目录的 `server.js` 是 Bun 服务端，`dist` 是浏览器文件，只挂载给对应应用。业务端另外挂载 `business.pk8` 和 `query/business`，追溯台只挂载 `query/trace`。`client` 目录只包含公钥。

独立的静态案例包仍可用 `python3 -B deploy/build.py` 打包，线上更新只取运行包。

## 批准身份与契约

部署脚本只创建身份和空的批准目录，每个身份都要由管理员独立核验。以 `private/demo` 为例：

1. 把审核后的原始字节复制为 `contracts/<身份>.json`，供角色读取。
2. 用相同字节的 SHA-256 小写十六进制命名，复制为 `agents/<身份>/contracts/<摘要>.json`。改动一个字节也要重新审核。
3. 公钥放在 `agents/<身份>/keys/<公钥摘要>.pub`。
4. 核对 `executors.json` 中每一项的 `agentId`、`host`、`port` 和 `tokenFile`。令牌在平台容器内只读挂载。
5. 重启平台，核对 `/api/agents` 返回的每个摘要。

编排方保留自己的 pins，平台只挂载 `agents`。旧契约和旧验证公钥要保留到引用它们的任务过期。

## Podman 环境

macOS 客户端与 Podman Machine、Ubuntu 24.04 amd64 运行器、悉尼 Lightsail 均使用 Rootless Podman 6.2.1。先检查 `podman version` 的 Client 和 Server，再用 `podman info` 确认 rootless、cgroup v2、Netavark 和 overlay。Linux 还需要 systemd 用户会话、uidmap、subuid/subgid 和 linger。不要启用公网 API。生产机器只运行已构建的产物。

### 在 Linux 上安装

取 [podman-static v6.2.1](https://github.com/mgoltzsche/podman-static/releases/tag/v6.2.1) 的 amd64 完整包，按 [CI 脚本](../../deploy/tests/install-ci.sh)核对 SHA-256 和发布者指纹 `0CCF102C4F95D89E583FF1D4F8B5AF50344BB503`。这是第三方构建，官方 remote 客户端不能单独运行容器。

- 主程序放在 `/usr/local/bin`，辅助程序放在 `/usr/local/lib/podman`，运行时使用包内的 runc、conmon、Netavark 和 Aardvark。
- Ubuntu 的 AppArmor 只为指定的 Podman 路径开放用户命名空间。
- 静态包要人工更新，apt 不会升级它。
- CI 安装脚本只用于一次性运行器，禁止在有业务数据的主机上执行。

### 已知差异

- 这个 Linux 构建不会自动创建健康检查定时器。启动、重建、状态和拉取预检会主动执行 `podman healthcheck run`，本轮成功且状态健康才算通过。两次检查之间没有持续监控。
- 静态 crun 缺少 systemd 支持，Ubuntu 自带的 crun 1.14.1 启动不了新版 OCI 容器，所以选用 runc 1.5.3、systemd 和文件锁。
- 旧的共享内存锁下，出现过 exec 输出后无法退出的问题。改变锁类型需要完整停机，在同一用户下运行 `podman system renumber`，之后验证 exec、stop、rm 和临时卷读写。

## 域名、代理与 Caddy

Cloudflare 为 `agenttrust.qifanwu.me` 保留代理 A 记录，在边缘提供 HTTPS，不使用 Tunnel。回源使用 Caddy 自动申请和续期的 Let’s Encrypt 证书。

- 当前区域设为 Full，它不验证源站证书。具备单域配置权限后，建议为这个域名启用 Full (strict)。
- 80 端口保留 HTTP-01 验证路径，其他 HTTP 请求由 Caddy 重定向到 HTTPS。
- 只信任 Cloudflare 的 IPv4 网段和本机健康检查。启用 IPv6 源站前，先更新匹配规则。

已有安装要增加追溯台时，在受保护的 `runtime.env` 追加 `DEMO_TRACE_HOST` 和 `DEMO_TRACE_ORIGIN`，值分别是追溯台主机名和不带路径的 HTTPS 来源。身份无需重新生成。两个应用从模板获得 `APP_ORIGIN` 和 `TRACE_ORIGIN`，Caddy 的来源配置必须与它们一致。交接页的 `strict-origin` 和 `no-store` 不得被缓存规则覆盖。

### 安装 Caddy

在 Ubuntu 24.04 专用主机上按 [Caddy 官方说明](https://caddyserver.com/docs/install#debian-ubuntu-raspbian)安装稳定软件包，已验证的版本是 2.11.9。先核对 [Cloudflare IP 列表](https://www.cloudflare.com/ips/)和 [Caddyfile](../../deploy/host/Caddyfile.origin)，再由管理员执行：

~~~sh
sudo install -d -o ubuntu -g caddy -m 0710 /srv/agent-trust
sudo install -d -o ubuntu -g ubuntu -m 0755 /srv/agent-trust/run /srv/agent-trust/run-trace
sudo install -m 0644 deploy/host/Caddyfile.origin /etc/caddy/Caddyfile
sudo -u caddy -H caddy validate --config /etc/caddy/Caddyfile
sudo systemctl enable caddy
sudo systemctl restart caddy
~~~

确认签发成功后，再按[自动更新](AUTO_UPDATE.md#新主机)安装应用。上线前核对两站的根路径和接口隔离。

Caddy 独立管理证书，数据保存在 `/var/lib/caddy`。管理 API 已禁用，修改配置后要先校验再重启。日常更新应用时不必重启 Caddy。证书和私钥不要放进工作台目录，Caddy 用户也不需要读取 ubuntu 的家目录。

## 备份

先按[自动更新](AUTO_UPDATE.md#新主机)准备接收方公钥和用户单元。手工备份运行：

```sh
systemctl --user start agent-trust-backup.service
```

备份写在 `private/demo/backups` 下，先写临时目录，完成后整体改名：

|文件|内容|
|---|---|
|`database.cms`|数据库|
|`signing.cms`|`runtime.env`，平台、业务端与角色身份，查询令牌，批准件，pins 和两份 reader|
|`merchant.cms`、`calendar.cms`|两个执行方的台账|
|`spent.cms`|已用运行凭证|
|`SHA256SUMS`|摘要|

备份与更新共用一把锁，停写期间网站短暂不可用。旧备份不会自动删除，要定期检查磁盘、异地保管和恢复密钥。源站 TLS 与 GitHub 凭据单独管理。

## 恢复

恢复只在可信的隔离环境中进行，所有文件和数据库必须来自同一组备份。演练通过后再切换，不要覆盖在用卷。

1. 核实备份来源，运行 `sha256sum -c SHA256SUMS`。
2. 解密数据库：`openssl cms -decrypt -binary -inform DER -in database.cms -recip recipient.crt -inkey recovery.key -out database.dump`。
3. 用同样的方法把其余四份解密为 tar，核对成员后还原到权限 0700 的新目录。
4. 按原角色创建空的 PostgreSQL 19 库，用 `pg_restore --exit-on-error --no-owner --no-acl` 恢复。
5. 核对 Flyway、事件数、签名、历史报告、执行回执、两个 `executions.jsonl` 和已用凭证目录。`signing.cms` 要整组比较文件与摘要。
6. 先启动平台，再启动商户和日历，最后启动编排和入口。

补报的原始回执按申请去重。两份执行台账不参与报价日志压缩。演练脚本是 `deploy/rehearsal/backup.py`。私钥丢失，或者只有同一台机器上的副本时，无法保证灾难恢复。

## 数据库升级

**升级必须人工批准，V22 和 V25 不可逆。** 不要把新版本直接接到原开发库或线上库。

1. 按[迁移说明](../architecture/DATABASE_DESIGN.md)清点旧任务，决定是否迁移。
2. 用旧版本完成全量备份，并在隔离环境验证恢复。
3. 回退时要连同数据库、旧程序、控制文件、密钥、独立日志和锚点一起恢复。禁止只回退 JAR。
4. 旧格式的执行方日志离线存档，新版本使用独立文件。

V24 之后的库可以用旧平台在禁用 Flyway 的只读模式下复验，但旧程序无法说明客户端签名。迁移失败不代表自动回退是安全的。如果迁移可能已经启动，保留 `pending`，先检查数据库和所有版本的证据。恢复后，签名材料、两套账本、运行标记和数据库必须一致。

从旧版单站升级时，新的控制文件启动不了旧网络和旧包，要保留全部旧文件。完整的 V23 安装可以用新版 `prepare.sh` 的 `--apps-only` 参数补齐缺少的应用身份，只要已有其中任何一部分，脚本就会拒绝执行。

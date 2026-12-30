# 部署与演练

本机按[演练步骤](#本机演练)操作。新主机先准备 [Podman](#podman-环境) 和 [Caddy](#域名代理与-caddy)，再配置[自动更新](AUTO_UPDATE.md)。正式停写、迁移和恢复需单独授权。

## 组成

||本机演练|生产|
|---|---|---|
|Pod|18 个|17 个|
|网络|35 个|32 个内部网络|
|数据库|`agent_trust_test`|`agent_trust_demo`|
|入口|容器内的边缘代理|宿主机 Caddy|
|业务端|https://localhost:8443|https://agenttrust.qifanwu.me|
|追溯台|https://trace.localhost:8443|https://agenttrust-trace.qifanwu.me|

各角色只挂载自己的身份，平台独占数据库和平台私钥。以下套接字路径相对于 `/srv/agent-trust`。

|来源|去向|
|---|---|
|业务页面与 `/api/*`|Caddy → `run/business.sock` → 业务端，页面来自 `release/business/dist`|
|追溯台页面与 `/trace-api/*`|Caddy → `run-trace/trace.sock` → 追溯台，页面来自 `release/trace/dist`|
|两个应用的只读查询|平台容器内的 8080 端口|
|签名原件|平台容器内的 19100 采集端口|
|凭证转交 `/api/runs`|业务端 → 编排的 `run-inlet:19101`|

平台和编排不映射宿主机端口，`/run/*` 已关闭。只用合成输入和模拟执行。`AGENT_NETWORK=compose` 是 Rust 容器寻址选项。

## 本机演练

准备 JDK 25、Bun、Rustup、Python 3.11+、OpenSSL 3+、sha256sum 和 Chrome。macOS 先启动 Podman Machine。首次将 `deploy/host/prepare.sh` 复制到 `deploy/private/evid77`，在该目录执行 `sh prepare.sh rehearsal`，再为 `private/rehearsal` [批准身份与契约](#批准身份与契约)。已有栈须确认身份完整。

回到仓库根目录执行以下命令。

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

没有构建产物时去掉 `--built`。停止后保留测试卷。运行包包含平台 JAR、三个 Linux 可执行文件和两站各自的 `server.js` 与 `dist`。业务端挂载 `business.pk8` 和 `query/business`，追溯台只挂载 `query/trace`，`client` 仅含公钥。`python3 -B deploy/build.py` 另打包静态案例。

## 批准身份与契约

部署脚本只创建身份和空的批准目录。管理员须逐份核验，以下路径相对于 `private/demo`。

1. 把审核后的原始字节复制为 `contracts/<身份>.json`，供角色读取。
2. 用相同字节的 SHA-256 小写十六进制命名，复制为 `agents/<身份>/contracts/<摘要>.json`。改动一个字节也要重新审核。
3. 公钥放在 `agents/<身份>/keys/<公钥摘要>.pub`。
4. 核对 `executors.json` 中每一项的 `agentId`、`host`、`port` 和 `tokenFile`。令牌在平台容器内只读挂载。
5. 重启平台，核对 `/api/agents` 返回的每个摘要。

编排方保留自己的 pins，平台只挂载 `agents`。旧契约和旧验证公钥要保留到引用它们的任务过期。

## Podman 环境

统一用 Rootless Podman 6.2.1。`podman version` 核对 Client 和 Server，`podman info` 核对 rootless、cgroup v2、Netavark 和 overlay。Linux 需要 systemd 用户会话、uidmap、subuid/subgid 和 linger。不要开放公网 API。生产只运行构建产物。

### 在 Linux 上安装

取 [podman-static v6.2.1](https://github.com/mgoltzsche/podman-static/releases/tag/v6.2.1) 的 amd64 完整包，按 [CI 脚本](../../deploy/tests/install-ci.sh)核对 SHA-256 和发布者指纹 `0CCF102C4F95D89E583FF1D4F8B5AF50344BB503`。这是第三方构建，官方 remote 客户端不能单独运行容器。

- 主程序放在 `/usr/local/bin`，辅助程序放在 `/usr/local/lib/podman`，运行时使用包内的 runc、conmon、Netavark 和 Aardvark。
- Ubuntu 的 AppArmor 只为指定的 Podman 路径开放用户命名空间。
- 静态包要人工更新，apt 不会升级它。
- CI 安装脚本只用于一次性运行器，禁止在有业务数据的主机上执行。

### 已知差异

- Linux 静态包无健康检查定时器。启动和预检主动运行 `podman healthcheck run`，两次检查之间没有持续监控。
- 使用 runc 1.5.3、systemd 和文件锁。静态 crun 缺少 systemd 支持，Ubuntu crun 1.14.1 与新版 OCI 容器不兼容。
- 共享内存锁曾导致 exec 无法退出。更改锁类型要完整停机，同一用户执行 `podman system renumber` 后验证容器操作和临时卷读写。

## 域名、代理与 Caddy

两站各用代理 A 记录。源站 Caddy 自动续签证书，80 端口仅保留 HTTP-01，其他请求重定向到 HTTPS。仅信任代理 IPv4 网段和本机健康检查，开启 IPv6 前更新规则。历史配置 Full 不验证源站证书，有权限时按域名切换到 Full (strict)。

增设追溯台时，在受保护的 `runtime.env` 填入 `DEMO_TRACE_HOST` 和无路径的 `DEMO_TRACE_ORIGIN`。Caddy 须与 `APP_ORIGIN`、`TRACE_ORIGIN` 一致，保留交接页的 `strict-origin` 和 `no-store`。

### 安装 Caddy

在 Ubuntu 24.04 专用主机上按 [Caddy 官方说明](https://caddyserver.com/docs/install#debian-ubuntu-raspbian)安装稳定软件包，已验证的版本是 2.11.9。先核对 [Cloudflare IP 列表](https://www.cloudflare.com/ips/)和 [Caddyfile](../../deploy/host/Caddyfile.origin)，再由管理员安装并校验配置。

~~~sh
sudo install -d -o ubuntu -g caddy -m 0710 /srv/agent-trust
sudo install -d -o ubuntu -g ubuntu -m 0755 /srv/agent-trust/run /srv/agent-trust/run-trace
sudo install -m 0644 deploy/host/Caddyfile.origin /etc/caddy/Caddyfile
sudo -u caddy -H caddy validate --config /etc/caddy/Caddyfile
sudo systemctl enable caddy
sudo systemctl restart caddy
~~~

证书保存在 `/var/lib/caddy`，不要放入应用目录。管理 API 已关闭，改配置须先校验再重启。证书签发后按[自动更新](AUTO_UPDATE.md#新主机)安装应用，核对两站根路径和接口隔离。

## 备份

先按[自动更新](AUTO_UPDATE.md#新主机)准备接收方公钥和用户单元。需要手工备份时，启动备份服务。

```sh
systemctl --user start agent-trust-backup.service
```

备份服务先写入 `private/demo/backups` 下的临时目录，完成后整体改名。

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
2. 用 `openssl cms -decrypt -binary -inform DER -in database.cms -recip recipient.crt -inkey recovery.key -out database.dump` 解密数据库。
3. 用同样的方法把其余四份解密为 tar，核对成员后还原到权限 0700 的新目录。
4. 按原角色创建空的 PostgreSQL 19 库，用 `pg_restore --exit-on-error --no-owner --no-acl` 恢复。
5. 核对 Flyway、事件数、签名、历史报告、执行回执、两个 `executions.jsonl` 和已用凭证目录。`signing.cms` 要整组比较文件与摘要。
6. 先启动平台，再启动商户和日历，最后启动编排和入口。

补报的原始回执按申请去重。两份执行台账不参与报价日志压缩。演练脚本是 `deploy/rehearsal/backup.py`。私钥丢失，或者只有同一台机器上的副本时，无法保证灾难恢复。

## 数据库升级

**V22 和 V25 不可逆。** 按[只读 SQL](../architecture/DATABASE_DESIGN.md#不可逆的迁移)清点旧任务。取得授权后用旧版完整备份，在隔离环境验证恢复，禁止直接将新版接到原开发库或线上库。

- 迁移可能已开始时保留 `pending`，核对数据库与两份台账。回退须同步恢复程序、控制配置、密钥、日志、运行标记和锚点，不能单换 JAR。旧格式日志离线保存。
- V24 升级演练中的旧平台只能禁用 Flyway 后只读，无法解释客户端签名。首次重复派单成交后另查[商户兼容性](../adr/0072-purchase-evidence-demos.md#回退限制)。
- 单站切换保留旧网络和全部旧文件。只有完整 V23 且所有新应用身份均缺失时，才用 `sh prepare.sh demo --apps-only` 补齐。部分缺失须恢复备份。

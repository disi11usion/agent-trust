# 部署与演练

## EVID-77 正式部署

2026-12-25（UTC），[发布流水线](https://github.com/disi11usion/agent-trust/actions/runs/51766104813) 生成的 `deploy@68a0860` 已在原服务器运行。[业务端](https://agenttrust.qifanwu.me/) 提交和确认需求，[追溯台](https://agenttrust-trace.qifanwu.me/) 只读。新浏览器请从业务端的申请或回执打开追溯台。

- **升级前**，线上版本为 `648c0c5`。旧更新器因控制文件清单不匹配而拒绝切换。暂停两个定时器后，使用原服务备份，再将五份加密归档下载到受限目录核验。数据库在本机仅监听私有套接字的临时 PostgreSQL 19 中还原至 agent_trust_test。切换时另做一组包含新增应用身份的停写快照，也已验证可恢复。
- **切换**，沿用原主机和数据库容器。通过现有更新器核对 GitHub 提交、产物、摘要、控制文件与 Flyway 历史。用 `--apps-only` 补齐先前不存在的应用身份，保留所有原密钥、批准契约、台账和已用凭证。预先签发新域名的源站证书。正式切换从 10:17:01 到 10:18:02 暂停写入，约 61 秒，不含前置备份的短暂停写。仅执行经授权的 V24，新增客户端消息表和索引。
- **验收**，17 个应用容器健康，32 个内部网络通过预检。切换前后 6 个任务的链头相同，240 条事件均有签名，5 张执行回执保留。新旧平台在只读、禁用迁移的模式下分别复验原任务。公网两站 HTTPS 返回 200，登记清单各有 13 个身份，互访对方接口返回 404。Chrome 完成一笔合成采购，付款前后分别通过表单交接并定位到对应申请、回执。两次报告的焦点和完整性通过核对。Cookie 主机、路径和安全属性及独立浏览器拒绝访问均通过。
- **收尾**，验收后共 7 个任务、287 条签名事件、7 张回执。自动更新和备份定时器已恢复。自动更新器重新运行并确认版本未变。临时 SSH 来源已撤销，防火墙规则与变更前相同。

## 回退边界

保留切换前控制文件、运行包、Caddy 配置、运行环境、版本号和两组加密快照。若出现问题，先停两个定时器并等在途操作结束，暂停写入并备份当前数据。核对实际 Flyway 版本、切换后新签名消息和独立执行台账，再决定恢复路径。

V24 已产生新写入。优先在 V24 上修复或切换到兼容版本。旧版只可禁用 Flyway 后只读复验。若必须恢复 V23，先将同一组完整快照恢复到隔离环境，核对新增证据和台账，确认没有数据丢失并单独取得授权。不得覆盖现库、仅回退 JAR 或直接恢复旧版写入。复核契约、历史链头、双站入口及 Mock 流程后再启用两个定时器。

## 环境准备与本机演练

业务端默认使用 agenttrust.qifanwu.me，追溯台使用 agenttrust-trace.qifanwu.me。上线前为新主机设置 DNS、代理访问策略与 TLS 证书，核对两站根路径和接口隔离。已有安装在受保护的 runtime.env 追加 DEMO_TRACE_HOST、DEMO_TRACE_ORIGIN，值分别为追溯台主机名和不带路径的 HTTPS 来源。两个应用从模板获得 APP_ORIGIN、TRACE_ORIGIN。无需重新生成身份。Caddy 的来源配置须与应用一致，交接页的 strict-origin 和 no-store 不得被缓存规则覆盖。

只在隔离环境运行。以下操作不授予远程发布或数据库升级权限。

1. 按下文准备空白的 deploy/private/evid77 测试目录、签名身份与 13 份契约批准件。已有测试栈仅在确认身份完整后复用。先在项目根执行 `./scripts/check.sh full`，再执行 `python3 -B deploy/local.py start --built`。
2. 运行 `python3 -B deploy/pull/payload.py deploy/bundles/agent-trust-demo.tar.gz`，核对 SHA256SUMS。运行 `python3 -B scripts/integration/evidence-edge-test.py`、`python3 -B deploy/rehearse.py all` 和 `(cd apps && node check-demo.mjs)`。本机业务端在 https://localhost:8443 ，追溯台在 https://trace.localhost:8443 。结束用 `python3 -B deploy/local.py stop`，保留测试卷。
3. 运行包内有平台 JAR、三个 Linux 可执行文件及 business、trace 两个独立目录。各自的 server.js 是 Bun 目标的服务端包，dist 是浏览器文件。只有对应应用挂载自己的目录。业务端挂载 business.pk8 和 query/business，追溯台仅挂载 query/trace。client 只包含公钥。备份 signing.cms 必须覆盖这三类材料。
4. 原部署工具会拒绝新路径。正式环境另行审批后须先停写、备份和验证恢复，人工更新控制文件、Caddy 规则与受保护套接字目录。完整的 V23 安装可在运行目录用新版 prepare.sh 的 `--apps-only` 参数追加缺少的应用身份，已有任何一部分时拒绝重建。旧版网络与旧包无法由新控制文件直接启动，首次切换需同时保留旧控制文件、旧包与旧网络配置。
5. V24 可用旧平台禁用 Flyway 的只读模式复验，旧程序无法说明客户端签名。禁止将迁移失败视为自动回退安全。若迁移可能已启动，保留 pending，先检查数据库和所有版本的证据。正式恢复须保持签名材料、两套账本、运行标记和数据库一致。

## 升级条件与批准件

**必须人工批准，V22 不可逆。** 不要把新版本直接接到原开发库或线上库。先清点旧任务，另行决定是否迁移。先用旧版本完成全量备份和隔离恢复验证，按整套数据库、旧程序、控制文件、密钥、独立日志与锚点回退。禁止仅回退 JAR。旧格式执行方日志离线存档，使用新格式的独立文件。

容器演练首次启动前，先在 deploy/private/evid77 中复制 prepare.sh 并执行 sh prepare.sh rehearsal，按下列相同规则手工配置 private/rehearsal。CI 的临时测试夹具独立造数，部署程序不写入批准件。

在 private/demo 下，prepare.sh 创建身份和空的批准目录，管理员需独立核验每个身份。将审核后的原始字节复制为 contracts/<身份>.json 供角色读取，再以相同字节的 SHA-256 小写十六进制命名，显式复制为 agents/<身份>/contracts/<摘要>.json。公钥放 agents/<身份>/keys/<公钥摘要>.pub。改一个字节也需要重新审核。编排方保留独立 pins，平台只挂载 agents。旧契约和验证公钥必须保留到引用任务过期。核对 executors.json 内每个 agentId、host、port、tokenFile，令牌在平台容器内只读挂载。重启平台后核对 /api/agents 和每个摘要。

signing.cms 包含 agents、contracts、executors.json、client、business.pk8 和 query，恢复时按整组解密，逐项比较文件和摘要，并检查回执、数据库及运行标记。演练见 deploy/rehearsal/backup.py。正式部署的恢复验证结果见上文。

## 运行环境

macOS 客户端与 Podman Machine、Ubuntu 24.04 amd64 运行器、悉尼 Lightsail 均使用 Rootless Podman 6.2.1。先检查 `podman version` 的 Client 和 Server、`podman info` 的 rootless、cgroup v2、Netavark 和 overlay。Linux 使用 systemd 用户会话、uidmap、subuid/subgid 和 linger。不要启用公网 API。生产机器仅运行已构建产物。

Linux 安装取 [podman-static v6.2.1](https://github.com/mgoltzsche/podman-static/releases/tag/v6.2.1) 的 amd64 完整包。它是第三方构建，官方 remote 客户端不能单独运行容器。核对 [CI 脚本](../../deploy/tests/install-ci.sh) 固定的 SHA-256 与发布者指纹 `0CCF102C4F95D89E583FF1D4F8B5AF50344BB503`。运行时使用包内 runc、conmon、Netavark 和 Aardvark，Ubuntu 的 AppArmor 仅为指定 Podman 路径开放用户命名空间。主程序位于 /usr/local/bin，辅助程序位于 /usr/local/lib/podman。静态包需人工更新，不能依靠 apt 升级。CI 安装脚本仅用于一次性运行器，禁止在有业务数据的主机执行。

实测该 Linux 构建未自动创建健康检查定时器。启动、重建、状态和拉取预检主动调用 podman healthcheck run，需要本轮成功且状态健康。两次检查之间没有持续健康监控。

静态 crun 缺少 systemd 支持，Ubuntu 随附的 crun 1.14.1 未能启动新版 OCI 容器。现场选用 runc 1.5.3、systemd、文件锁。旧共享内存锁下出现过 exec 输出后无法退出的问题。变更锁类型需要完整停机并在同一用户下运行 `podman system renumber`，之后验证 exec、stop、rm 和临时卷读写。

## 本机演练

安装 JDK 25、Bun、Rustup、Python 3.11+、OpenSSL 3+、sha256sum 和 Chrome。macOS 先启动 Podman Machine。仓库根运行：

```sh
python3 -B deploy/local.py start
python3 -B deploy/pull/payload.py deploy/bundles/agent-trust-demo.tar.gz
python3 -B deploy/rehearse.py all
(cd apps && node check-demo.mjs)
python3 -B deploy/local.py stop
```

本机业务端为 https://localhost:8443 ，追溯台为 https://trace.localhost:8443 。演练只使用 agent_trust_test 与 deploy/private/evid77，停止保留卷。18 个 Pod、35 个网络。生产按路径摘要和专用标签认领资源。AGENT_NETWORK=compose 是 Rust 已有的容器寻址协议值，不调用 Compose。平台单独持有数据库访问权限和签名私钥，十个角色、编排、商户和日历分别挂载各自身份。只有边缘代理发布端口。业务端凭证转交路径是 /api/runs，/run/* 已关闭，付款、排期和恢复用演练脚本复验。

## Cloudflare 代理与宿主机 Caddy

保留 agenttrust.qifanwu.me 的代理 A 记录。Cloudflare 在边缘提供 HTTPS，回源使用 Caddy 自动申请和续期的 Let’s Encrypt 证书。当前区域为 Full，未更改其他站点。Full 不验证源站证书，建议具备单域配置权限后为该域名启用 Full (strict)。不用 Tunnel。80 需要保留 HTTP-01 验证路径，其他 HTTP 请求由 Caddy 重定向到 HTTPS。仅信任 Cloudflare IPv4 网段和本机健康检查，启用 IPv6 源站前先更新匹配规则。

在 Ubuntu 24.04 专用主机上按 [Caddy 官方说明](https://caddyserver.com/docs/install#debian-ubuntu-raspbian)安装稳定软件包。版本 2.11.9 已验证。首次安装先准备目录，核对 [Cloudflare IP 列表](https://www.cloudflare.com/ips/)与 [Caddyfile](../../deploy/host/Caddyfile.origin)，由管理员执行：

~~~sh
sudo install -d -o ubuntu -g caddy -m 0710 /srv/agent-trust
sudo install -d -o ubuntu -g ubuntu -m 0755 /srv/agent-trust/run /srv/agent-trust/run-trace
sudo install -m 0644 deploy/host/Caddyfile.origin /etc/caddy/Caddyfile
sudo -u caddy -H caddy validate --config /etc/caddy/Caddyfile
sudo systemctl enable caddy
sudo systemctl restart caddy
~~~

确认签发成功再按[发布手册](PULL.md)安装应用。Caddy 独立管理证书，持久化目录在 /var/lib/caddy。禁用管理 API，配置更改需校验后重启。常规应用更新无需重启 Caddy。不要把证书或私钥放进工作台目录。Caddy 用户无需读取 ubuntu 家目录。

生产模板创建 17 个 Pod 和 32 个内部网络。宿主 Caddy 将业务页面与 /api/* 转给 run/business.sock，将追溯台页面与 /trace-api/* 转给 run-trace/trace.sock，两个路径均相对于 /srv/agent-trust。父目录权限 0710，两个套接字目录分别以 0755 挂载给各自应用。两端 Hono 分别从 release/business/dist 和 release/trace/dist 提供页面。平台在容器内监听 0.0.0.0 的 8080 查询端口和 19100 采集端口，编排通过 run-inlet:19101 接受业务端转交。均不映射到宿主。外部无法访问 Actuator、数据库和管理端口。只允许合成业务输入和本地模拟执行。

## 备份恢复

按[自动发布手册](PULL.md)准备接收方公钥和用户单元。手工备份运行 `systemctl --user start agent-trust-backup.service`。在 private/demo/backups 下先写临时目录，完成 database.cms、signing.cms（含 runtime.env、平台、业务端与角色身份、查询令牌、批准件、pins 和两份 reader）、merchant.cms、calendar.cms、spent.cms 以及 SHA256SUMS 后整体改名。备份与更新共用锁，停写时网站短暂不可用。备份未自动删除，检查磁盘、异地保管和恢复密钥。源站 TLS 与 GitHub 凭据单独管理。

恢复只在可信隔离环境进行。先核实来源，再运行 `sha256sum -c SHA256SUMS`。用 `openssl cms -decrypt -binary -inform DER -in database.cms -recip recipient.crt -inkey recovery.key -out database.dump` 解密。其余四份同法恢复为 tar，核对成员后还原到权限 0700 的新目录。按原角色创建空 PostgreSQL 19 库，使用 pg_restore --exit-on-error --no-owner --no-acl，核对 Flyway、事件数、签名、历史报告、settlement_executions、两个 executions.jsonl 和已用凭证目录。所有文件和库必须来自同一组备份。先恢复平台，再恢复商户和日历，最后启动编排和入口。原始回执补报按申请去重。两份执行文件不参与报价日志压缩。演练通过再切换，不覆盖在用卷。私钥丢失或只有同机副本时无法保证灾难恢复。

独立静态案例包仍可用 `python3 -B deploy/build.py` 打包，线上更新只取运行包。

# AgentTrust 公开演示运行手册

目标为悉尼一台 2 核 4 GB Linux 虚拟机，固定 IPv4，Docker Compose v2。运行包在本地或 CI 构建。只能使用合成输入，默认 Mock，不接外部支付、日历或模型。工作台访问自己的 `/api`，Cloudflare 提供 DNS 解析，独立静态案例包尚未发布。参见 [ADR 0019](../adr/0019-public-demo.md)。

## 在仓库中找部署文件

从仓库根运行命令。三个入口都支持 `--help`。

|入口|用途|
|---|---|
|[build.py](../../deploy/build.py)|编译 Linux 程序、准备 release、生成运行包和静态站点包。单独交叉编译用 `--linux amd64` 或 `--linux arm64`|
|[local.py](../../deploy/local.py)|构建并启动本地 Podman 栈、复用已有构建或停止演练|
|[rehearse.py](../../deploy/rehearse.py)|默认检查 HTTPS，支持单项验收和 `all`|

|目录|内容|
|---|---|
|[podman/](../../deploy/podman/)、[rehearsal/](../../deploy/rehearsal/)|本地 Pod 清单、资源归属检查、HTTP 和拓扑检查、故障与回退、加密恢复|
|[host/](../../deploy/host/)|运行主机使用的控制文件和初始化脚本，打包时放在运行包根目录|
|[pull/](../../deploy/pull/)|自动更新器、安装脚本、运行包校验与 systemd 单元。安装操作见[更新手册](PULL.md)|
|[site/](../../deploy/site/)|独立静态展示页模板及样式|
|[tests/](../../deploy/tests/)|部署单元测试及 CI 专用 PostgreSQL 客户端适配脚本|

本地运行数据仍在 `deploy/private/`。构建结果仍在 `deploy/release/` 和 `deploy/bundles/`。三者均不提交。仅运行离线测试用 `PYTHONPATH=deploy:deploy/pull python3 -B -m unittest discover -s deploy/tests -v`。

## 本机复现

本地使用 rootless Podman、Java 25、Rustup、Bun、Python 3.11+ 和 OpenSSL 3+。内存统计需要 Linux cgroup v2，浏览器验收需要 Chrome。macOS 先用 `podman machine list` 检查默认虚拟机，首次未创建时运行 `podman machine init`，已停止时运行 `podman machine start`。项目目录需在虚拟机共享路径内。脚本不负责创建或停止虚拟机。

从仓库根以普通用户执行。启动器将[五份原生 Pod 模板](../../deploy/podman/)经标准输入交给 `podman kube play`。本地无需 Docker 或 Compose 提供程序。

```sh
python3 -B deploy/local.py start
```

命令构建 Java 包、工作台和当前架构的 Linux Rust 程序，校验运行包，在 deploy/private/dist46-podman 中生成专用配置并启动 14 个 Pod，资源名以前缀 agent-trust-dist46 标识。已有演练会重建，保留数据卷。该入口只构建运行包，不替代单元测试。使用 `start --built` 时复用已构建的 JAR 和 dist-demo。原 Docker 演练目录、卷和开发证据密钥不会自动迁入。只在 127.0.0.1 发布 8088 和 8443。访问 https://localhost:8443，使用本地证书。不要将测试根证书安装到系统。

```sh
python3 -B deploy/rehearse.py all
(cd frontend && node check-demo.mjs)
python3 -B deploy/local.py stop
```

默认执行 `python3 -B deploy/rehearse.py` 只做 HTTPS 回归。加 `all` 按顺序执行 HTTPS、故障注入、版本回退和加密还原。也可以单独传入 `faults`、`rollback` 或 `backup`。浏览器检查需要另行运行上面的 Node 命令。

每个 Pod 各有一个应用容器和一个管理网络的基础容器。端口发布与断网检查针对基础容器。停止命令按本检出路径生成的标签识别 Pod 和网络，不删除数据库卷、密钥、证书和商户日志。保留整个演练目录并配套保留卷。演练会创建合成测试任务、改变指定测试任务的过期时间、断开私网、重启服务、替换和还原演练包。单独采样可运行 `python3 -B deploy/rehearse.py inspect`。若回退中断并留下 pending，先保留现场再检查，不要用重新初始化覆盖数据。详见[验收记录](../testing/TEST_STRATEGY.md#podman)。本次本地适配不改变下方的线上主机安装与更新约定。

## 打包和首次发布

以下仅为另行授权后的发布手册。DIST-46 未执行线上发布。先在与目标相同架构的构建机或 CI 完成完整测试，设置 DIST_ARCH=amd64 或 arm64 选择 Linux 目标，默认取构建机架构。CI 的运行包为 amd64。发布包带 app.jar、工作台及 release/bin/agent 和 release/bin/merchant，服务器无需编译器。运行前核对目标架构、服务端可用内存和演练记录。容器上限合计 3008 MiB，4 GiB 主机还须给 Docker、系统及其他进程留出余量。资源不足时停止发布并重新评估非搜索角色合并方案。

在本机设置 `WORKBENCH_URL=https://实际公网IPv4` 再运行 `python3 -B deploy/build.py`。缺省链接只回到 localhost。校验 deploy/bundles/SHA256SUMS，将 agent-trust-demo.tar.gz 单独交付运行主机。ZIP 只有静态介绍和三个案例入口。禁止上传仓库、private、访问密钥和测试数据。只有 deployment 分支 push 验收通过才上传工作台运行包，服务器主动拉取须先[安装定时器](PULL.md)。

在 AWS Settings 的 View all projects → Overview → Additional Info → Region 核对 ap-southeast-2，在 Billing 核对免费计划到期日、余额和开销。Lightsail 的 80、443 TCP 对访客开放，22 只允许受信任出口 /32。出口变更前先更新受信任地址。不要对公网发布 5432、8080、2018 或 2019。

支持分别运行 `python3 -B deploy/build.py --stage-only` 准备 release 和 `python3 -B deploy/build.py --bundle-only` 打包现有 release。仓库中的主机文件位于 [deploy/host](../../deploy/host/)，运行包内仍位于根目录。

在运行主机上将验证过摘要的包解到普通部署用户的 ~/agent-trust。以下命令在该目录执行。仅首次运行 prepare.sh，之后保留 private/demo 和数据库卷。

```sh
sh prepare.sh demo
python3 public-ip.py "$PUBLIC_IPV4"
sudo docker compose --env-file private/demo/runtime.env -p agent-trust-demo -f compose.yaml config --quiet
sudo docker compose --env-file private/demo/runtime.env -p agent-trust-demo -f compose.yaml up -d --wait --wait-timeout 150
```

public-ip.py 从模板生成带 default_sni 和 ACME shortlived 的专用 Caddyfile，支持无 SNI 的 IP 浏览器。HTTP 重定向至 HTTPS。签发时需要 80 和 443 可达。Caddy 负责续期，证书保存在 private/demo/edge。健康检查覆盖全部 14 个容器，须另从外网检查可信证书、首页与空会话，不使用跳过证书校验的选项。

```sh
curl -fsSL -o /dev/null -w '%{http_code}\n' "http://$PUBLIC_IPV4/"
curl -fsS "https://$PUBLIC_IPV4/api/tasks"
openssl s_client -connect "$PUBLIC_IPV4:443" -verify_ip "$PUBLIC_IPV4" -verify_return_error </dev/null 2>/dev/null | openssl x509 -noout -dates -checkend 86400
```

## 旧三容器布局的首次升级

这次涉及 Compose、身份目录、备份和更新器，需人工切换，旧定时器不能直接应用新包。另行授权后先暂停定时器，按原版流程备份并保留原运行目录、签名密钥、配置、PostgreSQL 卷和 certificates 卷。确认备份可恢复，再停止旧栈，不能删除卷。

在原目录审查和替换控制文件与完整发布包，保留原 private/demo。用原部署用户执行一次 `sh prepare.sh demo extend`，创建独立角色密钥、公钥、读取凭据和日志目录。原平台密钥不变。将原 certificates 卷的 Caddy 数据完整复制到 private/demo/edge，保持相对路径并把所有者设为 runtime.env 中的非 root UID/GID，保留原卷用于回退。确认 PostgreSQL 19 数据目录可由容器 UID 999 读写。运行包内的角色和平台必须同版本，不能覆盖单个二进制。核对域名配置后按下方流程验证，首次切换成功后再更新拉取程序。若已执行不兼容迁移，按隔离恢复流程处理。

## 运维、回退与数据保留

在服务器目录定义简写，避免重复输入路径。不要输出含密码的完整 compose config。

```sh
demo_compose() {
  sudo docker compose --env-file private/demo/runtime.env -p agent-trust-demo -f compose.yaml "$@"
}
demo_compose ps
demo_compose logs --tail 30 api
df -h /
```

- API 与数据库在内部网络，只有 Caddy 注入客户端地址。每 IP 每 UTC 分钟 60 次 API、5 次新建，每 UTC 日 30 次新建，超限返回 429。计数保存在单 JVM。每 60 秒取至多 100 条创建已满 24 小时的任务，跳过被锁的行。停机或积压会延迟清理。容器标准输出日志轮转上限每服务 3 个 10 MB 文件。平台的任务清理不会删除独立商户的追加日志。商户启动时将日志读入内存，需监测文件大小与内存。每个角色进程缓存最多 16384 个尝试，满后拒绝新尝试，重启会丢失本进程的查回能力。
- 持续 5xx、证书临近过期、容器反复重启或磁盘超过 80% 时优先排查。若发现访客隔离异常，先用 `demo_compose stop edge` 隔离入口。容器重启策略只在退出时生效。站外告警与异地备份需另行配置，自动发布见 [OPS-35](PULL.md)。
- 正式备份前，离线生成并保管接收方私钥。只把可信接收方公钥证书交给服务器。在具备 Docker 权限的受信任环境中运行 `bash backup.sh demo /绝对路径/recipient.crt`。若 Ubuntu 用户需 sudo，使用 `sudo bash backup.sh demo /绝对路径/recipient.crt`。脚本短暂停止代理、平台和商户写入，将数据库、平台和角色身份材料、商户日志分别加密至 private/demo/backups，生成后应转移到离线受控存储。不要向第三方上传内部材料。备份不随在线任务自动过期，演示数据应另设短期销毁策略。
- 恢复到隔离的新环境，先验证来源与完整性。用 `openssl cms -decrypt -binary -inform DER -in database.cms -recip recipient.crt -inkey recovery.key -out database.dump` 恢复归档。对 signing.cms 同样解密为 tar，核对清单后还原 keys、roles、pins 和 reader 文件及权限。用相同接收方密钥解密 merchant.cms，恢复 journal 目录及配套商户密钥。另行保留 runtime.env、边缘证书及主机配置。新库由 init-db.sh 初始化角色，先只启动 postgres，在空库以 demo_app 运行 `pg_restore --exit-on-error --no-owner --no-acl`，确认原密钥、公钥归档和历史报告后再切流。不要把生产材料带回测试库。
- 每次升级前保留上一套运行包和配套加密备份，核对 Flyway 版本。备份完成后更换发布文件，按当前入口重新生成代理配置，使用 `demo_compose up -d --force-recreate --wait`。若迁移兼容，可重新展开旧包并重建容器。若不兼容，恢复到隔离环境再切换，不原地降级或删除数据卷。

## OPS-33 · 从已上线的固定 IP 切换到域名

当前工作台为 [agenttrust.qifanwu.me](https://agenttrust.qifanwu.me/)，域名在 Namecheap 注册，Cloudflare 的 A 记录使用 DNS Only 直连悉尼 Lightsail。根域名、www 和邮件记录独立维护。域名与旧 IP 不共享持有者 Cookie。若有需要保留的演示，请在切换前使用原始浏览器核对。

在已有 IP 部署目录运行以下命令。首先核对当前权威 DNS 与至少两个公共递归 DNS 的 A 记录均为本机固定公网地址，排除冲突的 AAAA。先运行 validate，再运行 stage，只在证书验证通过后执行 activate。

```sh
HOST=agenttrust.qifanwu.me
python3 domain.py validate "$PUBLIC_IPV4" "$HOST"
python3 domain.py stage "$PUBLIC_IPV4" "$HOST"
curl -fsS "https://$HOST/domain-ready"
python3 domain.py activate "$PUBLIC_IPV4" "$HOST"
curl -fsSI "https://$HOST/"
curl -sSI "https://$PUBLIC_IPV4/"
```

stage 使用临时 Compose 覆盖文件，原 IP 继续提供工作台，域名只提供证书验证标记。activate 检查证书后重建 api 和 edge，保留 PostgreSQL 卷与证书目录。域名 HTTP 跳转 HTTPS，旧 IP 的页面请求临时跳转到域名。旧 IP 的 HTTPS 写请求拒绝。不要把临时 IP 配置覆盖回运行环境。域名模式重发版本时保留 private/demo，包括 Caddyfile.domain，核对模板变更后再重建。回退命令为 `python3 domain.py rollback "$PUBLIC_IPV4" "$HOST"`，它会重新启用切换前的环境配置。备份包含敏感字段，只能保留在受保护的服务器目录。

静态展示页单独运行 `WORKBENCH_URL=https://agenttrust.qifanwu.me python3 -B deploy/build.py`。只向静态托管交付 agent-trust-site.zip 的内容。展示页与工作台分开发布，工作台保持 DNS Only，API 不缓存。

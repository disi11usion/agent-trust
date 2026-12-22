# AgentTrust 公开演示运行手册

目标为悉尼一台 2 核 4 GB Linux 虚拟机，固定 IPv4，Docker Compose v2。运行包在本地或 CI 构建。只能使用合成输入，默认 Mock，不接外部支付、日历或模型。工作台访问自己的 `/api`，Cloudflare 提供 DNS 解析，独立静态案例包尚未发布。参见 [ADR 0019](../adr/0019-public-demo.md)。

## 本机复现

在仓库根使用普通用户、Java 25、Bun、Chrome、Python 3.11+、OpenSSL 3+、Docker 和 Compose。确认 Docker 上下文是本机。测试脚本会重启固定名为 agent-trust-rehearsal 的演练服务，只能使用专用测试库。首次运行准备密钥，之后沿用原目录。不要复制开发用的 .env 或 .local。

```sh
./scripts/local-db.sh start
(cd backend && ./mvnw spotless:apply verify)
python3 scripts/restart-test.py
(cd frontend && bun install --frozen-lockfile && bun run build && bun run test && bun run test:e2e && bun run build:demo)
test -d deploy/private/rehearsal || sh deploy/prepare.sh rehearsal
sh deploy/package.sh
docker compose --env-file deploy/private/rehearsal/runtime.env -p agent-trust-rehearsal -f deploy/compose.yaml up -d --force-recreate --wait --wait-timeout 120
python3 deploy/rehearse.py
bash deploy/check-backup.sh
(cd frontend && node check-demo.mjs)
python3 deploy/bundle.py
docker compose --env-file deploy/private/rehearsal/runtime.env -p agent-trust-rehearsal -f deploy/compose.yaml down
```

本机默认仅监听 127.0.0.1 的 8088 和 8443。Python 演练只信任这个隔离栈的 Caddy 本地根证书，Chrome 脚本使用专用临时上下文。不要将测试根证书装进系统。工作台入口和公开案例分别位于 deploy/release/workbench 和 deploy/release/site。重复运行之前重建 api，避免前次请求占用演练限额。检查脚本会写合成案例和临时恢复容器。

## 打包和首次发布

在本机设置 `WORKBENCH_URL=https://实际公网IPv4` 再运行 `sh deploy/package.sh` 和 `python3 deploy/bundle.py`。缺省链接只回到 localhost。校验 deploy/bundles/SHA256SUMS，将 agent-trust-demo.tar.gz 单独交付运行主机。ZIP 只有静态介绍和三个案例入口。禁止上传仓库、private、访问密钥和测试数据。只有 deployment 分支 push 验收通过才上传工作台运行包，服务器主动拉取须先[安装定时器](PULL.md)。

在 AWS Settings 的 View all projects → Overview → Additional Info → Region 核对 ap-southeast-2，在 Billing 核对免费计划到期日、余额和开销。Lightsail 的 80、443 TCP 对访客开放，22 只允许受信任出口 /32。出口变更前先更新受信任地址。不要对公网发布 5432、8080、2018 或 2019。

在运行主机上将验证过摘要的包解到普通部署用户的 ~/agent-trust。以下命令在该目录执行。仅首次运行 prepare.sh，之后保留 private/demo、数据库和证书卷。

```sh
sh prepare.sh demo
python3 public-ip.py "$PUBLIC_IPV4"
sudo docker compose --env-file private/demo/runtime.env -p agent-trust-demo -f compose.yaml config --quiet
sudo docker compose --env-file private/demo/runtime.env -p agent-trust-demo -f compose.yaml up -d --wait --wait-timeout 150
```

public-ip.py 从模板生成带 default_sni 和 ACME shortlived 的专用 Caddyfile，支持无 SNI 的 IP 浏览器。HTTP 重定向至 HTTPS。签发时需要 80 和 443 可达。Caddy 负责续期，证书在 certificates 卷中。健康检查只覆盖应用和数据库，须另从外网检查可信证书、首页与空会话，不使用跳过证书校验的选项。

```sh
curl -fsSL -o /dev/null -w '%{http_code}\n' "http://$PUBLIC_IPV4/"
curl -fsS "https://$PUBLIC_IPV4/api/tasks"
openssl s_client -connect "$PUBLIC_IPV4:443" -verify_ip "$PUBLIC_IPV4" -verify_return_error </dev/null 2>/dev/null | openssl x509 -noout -dates -checkend 86400
```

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

- API 与数据库在内部网络，只有 Caddy 注入客户端地址。每 IP 每 UTC 分钟 60 次 API、5 次新建，每 UTC 日 30 次新建，超限返回 429。计数保存在单 JVM。每 60 秒取至多 100 条创建已满 24 小时的任务，跳过被锁的行。停机或积压会延迟清理。日志轮转上限每服务 3 个 10 MB 文件。
- 持续 5xx、证书临近过期、容器反复重启或磁盘超过 80% 时优先排查。若发现访客隔离异常，先用 `demo_compose stop edge` 隔离入口。容器重启策略只在退出时生效。站外告警与异地备份需另行配置，自动发布见 [OPS-35](PULL.md)。
- 正式备份前，离线生成并保管接收方私钥。只把可信接收方公钥证书交给服务器。在具备 Docker 权限的受信任环境中运行 `bash backup.sh demo /绝对路径/recipient.crt`。若 Ubuntu 用户需 sudo，使用 `sudo bash backup.sh demo /绝对路径/recipient.crt`。脚本把数据库与签名目录分开加密至 private/demo/backups，生成后应转移到离线受控存储。不要向第三方上传内部材料。备份不随在线任务自动过期，演示数据应另设短期销毁策略。
- 恢复到隔离的新环境，先验证来源与完整性。用 `openssl cms -decrypt -binary -inform DER -in database.cms -recip recipient.crt -inkey recovery.key -out database.dump` 恢复归档。对 signing.cms 同样解密为 tar，核对清单后还原 keys 目录及权限。新库由 init-db.sh 初始化角色，先只启动 postgres，在空库以 demo_app 运行 `pg_restore --exit-on-error --no-owner --no-acl`，确认原密钥、公钥归档和历史报告后再切流。不要把生产材料带回测试库。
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

stage 使用临时 Compose 覆盖文件，原 IP 继续提供工作台，域名只提供证书验证标记。activate 检查证书后重建 api 和 edge，保留 PostgreSQL 和证书卷。域名 HTTP 跳转 HTTPS，旧 IP 的页面请求临时跳转到域名。旧 IP 的 HTTPS 写请求拒绝。不要把临时 IP 配置覆盖回运行环境。域名模式重发版本时保留 private/demo，包括 Caddyfile.domain，核对模板变更后再重建。回退命令为 `python3 domain.py rollback "$PUBLIC_IPV4" "$HOST"`，它会重新启用切换前的环境配置。备份包含敏感字段，只能保留在受保护的服务器目录。

静态展示页单独运行 `WORKBENCH_URL=https://agenttrust.qifanwu.me sh deploy/package.sh` 以及 `python3 deploy/bundle.py`。只向静态托管交付 agent-trust-site.zip 的内容。展示页与工作台分开发布，工作台保持 DNS Only，API 不缓存。

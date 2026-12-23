# AgentTrust 单机演练与上线

## DIST-47、48 · 运行环境

macOS 客户端与 Podman Machine、Ubuntu 24.04 amd64 运行器、悉尼 Lightsail 均使用 Rootless Podman 6.2.1。先检查 `podman version` 的 Client 和 Server、`podman info` 的 rootless、cgroup v2、Netavark 和 overlay。Linux 使用 systemd 用户会话、uidmap、subuid/subgid 和 linger。不要启用公网 API。生产机器仅运行已构建产物。

Linux 安装取 [podman-static v6.2.1](https://github.com/mgoltzsche/podman-static/releases/tag/v6.2.1) 的 amd64 完整包。它是第三方构建，官方 remote 客户端不能单独运行容器。核对 [CI 脚本](../../deploy/tests/install-ci.sh) 固定的 SHA-256 与发布者指纹 `0CCF102C4F95D89E583FF1D4F8B5AF50344BB503`。运行时使用包内 runc、conmon、Netavark 和 Aardvark，Ubuntu 的 AppArmor 仅为指定 Podman 路径开放用户命名空间。主程序位于 /usr/local/bin，辅助程序位于 /usr/local/lib/podman。静态包需人工更新，不能依靠 apt 升级。CI 安装脚本仅用于一次性运行器，禁止在有业务数据的主机执行。

实测该 Linux 构建未自动创建健康检查定时器。启动、重建、状态和拉取预检主动调用 podman healthcheck run，需要本轮成功且状态健康。两次检查之间没有持续健康监控。

静态 crun 缺少 systemd 支持，Ubuntu 随附的 crun 1.14.1 未能启动新版 OCI 容器。现场选用 runc 1.5.3、systemd、文件锁。旧共享内存锁下出现过 exec 输出后无法退出的问题。变更锁类型需要完整停机并在同一用户下运行 `podman system renumber`，之后验证 exec、stop、rm 和临时卷读写。

## 本地复现

安装 JDK 25、Bun、Rustup、Python 3.11+、OpenSSL 3+、sha256sum 和 Chrome。macOS 先启动 Podman Machine。仓库根运行：

```sh
python3 -B deploy/local.py start
python3 -B deploy/pull/payload.py deploy/bundles/agent-trust-demo.tar.gz
python3 -B deploy/rehearse.py all
(cd frontend && node check-demo.mjs)
python3 -B deploy/local.py stop
```

访问 https://localhost:8443 。演练只使用 agent_trust_test 与 deploy/private/dist46-podman，停止保留卷。5 份模板生成 14 个单进程业务 Pod、17 个网络。只有本地允许经历史项目名和卷名双重核对的演练卷。生产按路径摘要和专用标签认领资源。AGENT_NETWORK=compose 是 Rust 已有的容器寻址协议值，不调用 Compose。平台单独持有数据库访问权限和签名私钥，十个角色与商户分别挂载各自身份。

## DIST-54 · Cloudflare 代理与宿主机 Caddy

保留 agenttrust.qifanwu.me 的代理 A 记录。Cloudflare 在边缘提供 HTTPS，回源使用 Caddy 自动申请和续期的 Let’s Encrypt 证书。当前区域为 Full，未更改其他站点。Full 不验证源站证书，建议具备单域配置权限后为该域名启用 Full (strict)。不用 Tunnel。80 需要保留 HTTP-01 验证路径，其他 HTTP 请求由 Caddy 重定向到 HTTPS。仅信任 Cloudflare IPv4 网段和本机健康检查，启用 IPv6 源站前先更新匹配规则。

在 Ubuntu 24.04 专用主机上按 [Caddy 官方说明](https://caddyserver.com/docs/install#debian-ubuntu-raspbian)安装稳定软件包。版本 2.11.9 已验证。首次安装先准备目录，核对 [Cloudflare IP 列表](https://www.cloudflare.com/ips/)与 [Caddyfile](../../deploy/host/Caddyfile.origin)，由管理员执行：

~~~sh
sudo install -d -o ubuntu -g caddy -m 0710 /srv/agent-trust
sudo install -d -o ubuntu -g ubuntu -m 0755 /srv/agent-trust/run /srv/agent-trust/sites
sudo install -m 0644 deploy/host/Caddyfile.origin /etc/caddy/Caddyfile
sudo -u caddy -H caddy validate --config /etc/caddy/Caddyfile
sudo systemctl enable caddy
sudo systemctl restart caddy
~~~

确认签发成功再按[发布手册](PULL.md)安装应用。Caddy 独立管理证书，持久化目录在 /var/lib/caddy。禁用管理 API，配置更改需校验后重启。常规应用更新无需重启 Caddy。不要把证书或私钥放进工作台目录。Caddy 用户无需读取 ubuntu 家目录。

生产只创建 13 个 Pod 和 15 个内部网络。平台的 TCP 监听限于容器自己的 127.0.0.1，独立 Unix 套接字 /gateway/api.sock 对应主机 /srv/agent-trust/run/api.sock。父目录 0710 限制访问，禁止改成全员可遍历或加入无关用户。静态站点只复制已验证的 release/workbench，current 链接原子替换。外部无法访问 Actuator、数据库和管理端口。只允许合成业务输入和本地模拟执行。

### 从双代理配置切换

先停止两个定时器并等服务结束，校验新产物、原数据库卷和身份，执行加密备份。利用旧入口把 HTTP-01 请求临时转发给仅在回环高端口运行的新 Caddy，核验证书和站点。保留原控制目录、发布包、运行配置和版本号，停旧栈时不得删除卷。换入与目标提交匹配的 control 和 release，从原 runtime.env 只去掉 DEMO_BIND、DEMO_HTTP，保留数据库和密钥。切换 80、443 后启动新栈并复验。若失败且迁移资源相同，用旧控制文件、应用、运行配置和入口恢复。确认新栈、备份和公网均正常后再移除 Nginx 与 Certbot，启用定时器。整个过程不得重跑 prepare.sh。

## DIST-50 · 备份恢复

按[自动发布手册](PULL.md)准备接收方公钥和用户单元。手工备份运行 `systemctl --user start agent-trust-backup.service`。在 private/demo/backups 下先写临时目录，完成 database.cms、signing.cms（含 runtime.env、平台与角色身份、pins 和 reader）、merchant.cms 以及 SHA256SUMS 后整体改名。备份与更新共用锁，停写时网站短暂不可用。备份未自动删除，检查磁盘、异地保管和恢复密钥。源站 TLS 与 GitHub 凭据单独管理。

恢复只在可信隔离环境进行。先核实来源，再运行 `sha256sum -c SHA256SUMS`。用 `openssl cms -decrypt -binary -inform DER -in database.cms -recip recipient.crt -inkey recovery.key -out database.dump` 解密。其余两份同法恢复为 tar，核对成员后还原到权限 0700 的新目录。按原角色创建空 PostgreSQL 19 库，使用 pg_restore --exit-on-error --no-owner --no-acl，核对 Flyway、事件数、签名、历史报告及商户日志。演练通过再切换，不覆盖在用卷。私钥丢失或只有同机副本时无法保证灾难恢复。

独立静态案例包仍可用 `python3 -B deploy/build.py` 打包，线上更新只取运行包。

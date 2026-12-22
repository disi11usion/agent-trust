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

## DIST-49 · Cloudflare 代理与源站 TLS

保留 agenttrust.qifanwu.me 已代理的 A 记录。浏览器到 Cloudflare 用边缘证书，Cloudflare 到主机 Nginx 用 Let’s Encrypt 公共证书。当前区域为 Full。仅该子域的 Full (strict) 配置需要 Cloudflare 配置规则写权限，首次上线连接器无此权限，未改变全域模式。Full 不验证源站证书，生产建议单独启用严格验证。

仅在专用空主机安装 Ubuntu nginx 和 certbot。禁用默认站点，首次签发时仅让 80 的 /.well-known/acme-challenge/ 映射到 /var/www/agenttrust-acme，其他请求返回 404。先放置临时标记从域名检查回源，移除标记后执行：

~~~sh
sudo certbot certonly --webroot -w /var/www/agenttrust-acme -d agenttrust.qifanwu.me --cert-name agenttrust.qifanwu.me
sudo install -d -m 700 /etc/agent-trust
sudo ln -s /etc/letsencrypt/live/agenttrust.qifanwu.me/fullchain.pem /etc/agent-trust/origin.crt
sudo ln -s /etc/letsencrypt/live/agenttrust.qifanwu.me/privkey.pem /etc/agent-trust/origin.key
~~~

部署[源站配置](../../deploy/host/agent-trust.conf)到 sites-available/agent-trust 并链接至 sites-enabled。核对 Cloudflare 官方 /ips 的 IPv4 列表，执行 sudo nginx -t 再重载。仅配置 A 记录。80 保留验证路径，其余请求转到 HTTPS。443 仅接受 Cloudflare 网段。Certbot 的 renewal-hooks/deploy/agent-trust 仅在 RENEWED_LINEAGE 对应该站点时执行 nginx -t 和 systemctl reload nginx。用 sudo certbot renew --cert-name agenttrust.qifanwu.me --dry-run --run-deploy-hooks 验证。检查 certbot.timer 与到期日，签发时可登记通知邮箱。

Nginx 覆盖代理头并转到 127.0.0.1:8088，Caddy 再写入 X-Demo-Client。主机上的本地用户属于信任边界。API 禁止缓存，保留 Origin、Secure Cookie、限流和访客隔离。数据库、API、控制端口不发布。仅使用合成数据和模拟执行。

## DIST-50 · 备份恢复

按[自动发布手册](PULL.md)准备接收方公钥和用户单元。手工备份运行 `systemctl --user start agent-trust-backup.service`。在 private/demo/backups 下先写临时目录，完成 database.cms、signing.cms（含 runtime.env、平台与角色身份、pins 和 reader）、merchant.cms 以及 SHA256SUMS 后整体改名。备份与更新共用锁，停写时网站短暂不可用。备份未自动删除，检查磁盘、异地保管和恢复密钥。源站 TLS 与 GitHub 凭据单独管理。

恢复只在可信隔离环境进行。先核实来源，再运行 `sha256sum -c SHA256SUMS`。用 `openssl cms -decrypt -binary -inform DER -in database.cms -recip recipient.crt -inkey recovery.key -out database.dump` 解密。其余两份同法恢复为 tar，核对成员后还原到权限 0700 的新目录。按原角色创建空 PostgreSQL 19 库，使用 pg_restore --exit-on-error --no-owner --no-acl，核对 Flyway、事件数、签名、历史报告及商户日志。演练通过再切换，不覆盖在用卷。私钥丢失或只有同机副本时无法保证灾难恢复。

独立静态案例包仍可用 `python3 -B deploy/build.py` 打包，线上更新只取运行包。

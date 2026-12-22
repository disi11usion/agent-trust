# OPS-35 · 从 GitHub Actions 拉取工作台版本

首次发布需将变更合入 `deployment` 并在主机上安装一次定时器。2026-12-22，`deployment` 提交 0585736 的 CI 通过并上传运行包，外部检查确认线上页面已更新。服务器上的定时器与 `current` 记录未在本次核对，可用下文命令确认。设计取舍见 [ADR 0020](../adr/0020-pull-deployment.md)。

## DIST-46 升级前提

线上操作需要另行授权。首次从旧布局升级须先按[运行手册](DEMO.md#旧三容器布局的首次升级)人工确认控制文件、旧证书、独立身份和数据。更新器检查当前架构的 Linux ELF、全部 14 个容器的 Compose 服务标签、运行与健康状态，要求每种预期服务恰有一个实例，并读取各自 cgroup v2 的 memory.current。合计达到 3072 MiB 时拒绝激活。运行包仅含构建产物和允许的运维文件，脚本不会从下载包自动安装到主机。CI 仅在 deployment 的成功 push 上上传。

## 首次启用

1. 限制 `deployment` 的写入者并保护工作流文件。能改动该分支的人能控制线上应用。确认目标为现有 Ubuntu 域名主机，用户 `ubuntu`，工作目录 `/home/ubuntu/agent-trust`，有 Python 3.10+、systemd、OpenSSL 3+、curl、flock、Docker Compose v2 和所需的免交互 sudo 权限。保留原有 SSH 白名单与已核验的主机密钥。
2. 将本次代码纳入 `deployment` 的一次推送。在 [Actions](https://github.com/disi11usion/agent-trust/actions/workflows/ci.yml) 确认该提交的 push 测试成功且有 `agent-trust-demo-<提交 SHA>-<尝试次数>`。只上传运行包，保留 7 天。若已过期，重新运行原 push，手动创建的 workflow_dispatch 不发布。
3. 在 [GitHub](https://github.com/settings/personal-access-tokens/new) 创建仅限 `disi11usion/agent-trust` 的细粒度令牌，赋予 Actions 和 Contents 只读权限，记录到期日。准备已有的 RSA 备份接收方公钥证书。若尚未创建，可在受控离线目录执行下方命令，设置私钥口令，分别妥善保存私钥、口令和证书。不要把私钥传给服务器。
4. 从仓库根目录执行安装命令，使用已验证的固定 IPv4 和公钥证书路径。仅在远程终端隐藏提示下输入令牌。脚本依赖本机既有的 `deploy/private/access/lightsail` 与 `known_hosts`。脚本会安装并启用定时器，**可能立即部署当前分支版本**。替换令牌或证书时重新执行。安装失败须检查定时器状态。

生成新的备份凭据时在仓库外的空目录中执行，已有可用凭据则跳过。

```sh
umask 077
openssl req -x509 -newkey rsa:3072 -days 365 -subj /CN=AgentTrustBackup \
  -keyout recovery.key -out recipient.crt
```

本机安装命令如下。

```sh
bash deploy/pull/bootstrap.sh "$PUBLIC_IPV4" /绝对路径/recipient.crt
```

## 验证与暂停

在服务器上运行下列命令。`--check` 仅检查当前候选版本，不备份、不重启。GitHub 绿色只代表构建成功，线上实际版本以 `current`、运行日志和外部 HTTPS 检查为准。

```sh
cd ~/agent-trust
python3 -B private/pull/update.py --check
systemctl list-timers agent-trust-pull.timer
sudo journalctl -u agent-trust-pull.service -n 40 --no-pager
cat private/pull/current
```

从外网检查 `curl -fsS https://agenttrust.qifanwu.me/api/tasks`，预期空会话返回 `[]`。用 `sudo systemctl disable --now agent-trust-pull.timer` 暂停，等待正在运行的 service 完成，再做人工操作。用 `sudo systemctl enable --now agent-trust-pull.timer` 恢复。

## 发布和故障处理

- 服务器开机约 5 分钟后首次检查，此后每轮结束约 5 分钟后再检查。只处理当前分支头的成功 push，重复 SHA 跳过，失败或尚未完成的构建不会触发旧版本补发。下载时校验 GitHub ZIP 摘要，限制大小和解包路径。服务器保留本机脚本、Compose、数据库、密钥和域名配置。若 Compose、Caddy 模板、备份脚本或初始化 SQL 脚本发生变化，先人工审查并同步主机对应文件。更新拉取程序本身需重新安装。
- 更新前验证当前站点，运行服务器已有的 `backup.sh demo`，再次核对分支与产物。备份保存在 `private/demo/backups`，不自动删除，需定期离线转存并按保留期清理。低于 1 GiB 可用空间则停止更新。备份期间短暂停止代理、平台和商户，保留密钥与日志的一致副本。切换时先停止入口、平台及工作进程，按商户、十个角色、平台和代理的顺序重建，数据库容器不重建。单机会中断服务。
- `private/pull/previous` 保存上一版应用。启动或 HTTPS 检查失败且 Flyway 资源未变化时尝试恢复上一版整个 release 目录并重新创建全部 13 个应用容器，验证成功后用 `failed` 隔离该 SHA。优先推送修复提交。若确认是暂时故障，可在暂停并确认旧版本健康后移走 `failed` 再恢复定时器。
- `pending` 表示切换未完成，可能已执行迁移。先暂停，核对日志、当前目录、上一版和 Flyway 历史，按[恢复手册](DEMO.md#运维回退与数据保留)处理。恢复后核对实际版本，修正 `current`，把失败 SHA 留在 `failed` 并移走 `pending`，再恢复定时器。禁止直接降级数据库或删除卷。令牌到期、备份失败和服务异常需检查 journal，尚无外部告警。

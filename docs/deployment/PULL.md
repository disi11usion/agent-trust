# DIST-51、52 · 用户级自动发布

## 安装边界

发布分支已从 `deployment` 改名为 `deploy`。已有主机须先审查并同步控制目录和已安装的更新器，旧版仍查询旧分支。

本机和 CI 只构建、演练。受保护的 deploy 分支成功 push 后生成 agent-trust-demo-提交SHA-尝试次数，保留七天。PR 和手动运行不发布。主机每五分钟读取当前提交和最新成功尝试，验证仓库、工作流、摘要、归档白名单、ELF、控制文件清单和迁移历史。运行包仅携带 manifest.json 与 release。模板、更新器、用户单元或主机配置发生变化会拒绝切换，需人工审查并同步控制目录与已安装文件。GitHub 令牌仅需本仓库 Actions、Contents 只读权限。

## 已有主机首次升级双站

旧单站控制器不接受双站归档。遇到 `Manual infrastructure update required for manifest.json` 时，不能通过重复拉取或跳过摘要校验解决。按[双站部署记录](DEMO.md#evid-77-正式部署)保留原配置和备份，先在隔离环境核对可恢复性，再让部署控制文件、环境、入口和运行包配套切换。切换后的常规发布继续使用下方定时器。不得对已有主机重新运行首次安装脚本。

## 新主机

先按[运行手册](DEMO.md)准备 Podman、源站配置及 TLS。使用 ubuntu 登录，目录为 ~/agent-trust。private/pull/token 仅所有者可读，权限 0600。用离线 RSA 3072 位以上密钥生成接收方证书，私钥单独保管。确保部署分支的成功产物与本地受信任控制文件一致。以下操作会启动应用。

```sh
bash deploy/pull/bootstrap.sh "$PUBLIC_IPV4" /absolute/path/to/recipient.crt
```

安装器仅支持首次安装，通过固定 known_hosts 与本机私钥传输控制文件和公钥证书。新建数据库凭据、平台与各角色密钥、业务端签名身份、两份查询令牌和日志目录，保留已有部署令牌。若中断，检查 control、private/demo、release、private/pull/initial 和 pending，不能重复生成身份。切勿打印 runtime.env 或完整容器 inspect。

在主机验证入口、访客隔离和健康后启用定时器：

```sh
cd ~/agent-trust
python3 -B control/manage.py status
python3 -B control/manage.py check
systemctl --user enable --now agent-trust-pull.timer agent-trust-backup.timer
systemctl --user list-timers 'agent-trust*'
cat private/pull/current
```

check 不切换版本。手动拉取用 `systemctl --user start agent-trust-pull.service`。每天 03:17 UTC 加随机延迟执行备份。单机服务通过 linger 与用户 default.target 启动。主服务用 oneshot 和 RemainAfterExit 管理，运行状态还要核对 Pod 健康。停止更新先 disable --now 对应 timer，等待 service 结束，再停止主服务。恢复时启动主服务、核验，再启用定时器。禁止并行操作同一栈。

## 更新、回退和故障

生产校验 17 个 Pod、32 个内部网络、角色身份、应用与基础容器内存合计低于 3072 MiB、可用磁盘至少 1 GiB 和备份证书。先停业务端与追溯台，再停编排、两个执行方、平台。数据库保持运行，备份后按相反顺序恢复。Caddy 保持运行，应用停止期间页面和接口均短时不可用。切换前重查提交及产物 ID。

切换 release 后重建 16 个非数据库 Pod。宿主 Caddy 经 run/business.sock 和 run-trace/trace.sock 分别访问两个 Hono 服务，各自提供包内 dist。用 --resolve 将域名指向本机 443，分别检查业务端和追溯台的证书、根路径页面字节及空会话任务列表。还须通过 /api/agents 与 /trace-api/agents 确认两个应用各自能查询平台并取得登记列表。检查通过才写入 current。回退时切回旧 release 并重建服务。外部 HTTPS 另行复核。

同一迁移集的失败候选恢复 previous 并隔离失败 SHA。若迁移可能已执行、回退失败或切换中断，保留 pending 并阻止后续自动启动和切换。此时停定时器，检查数据库版本、商户和日历的台账、已用运行凭证、备份与 release 与 private/pull/previous 的实际对应关系，先在隔离环境恢复。确认一致后人工解除阻断。禁止自动降级数据库。诊断使用 journalctl --user -u agent-trust-pull.service，勿对外传输日志或密钥。

## 用户服务的退出边界

静态 Podman 的 conmon 可能留在启动它的用户服务控制组内。备份和拉取都是 oneshot，默认退出信号会波及恢复后的应用。因此仅这两个单元采用 KillMode=process。代价是超时时子进程可能继续存在。不要直接删除锁或 pending，先查 systemctl --user status、运行中的 Pod 与备份目录。主服务仍通过 ExecStop 管理整组 Pod。

升级控制文件时先停止两个定时器，确认没有备份或切换正在运行。审核后同步 control 下对应模板和单元、用户单元目录及生效的主机配置，执行 systemctl --user daemon-reload。核对两项服务的 KillMode、宿主机 Caddy 的证书与配置、清单与备份恢复，最后重新启用定时器。验证不能只看到备份成功，还要在单元结束后复查 17 个 Pod 和宿主机 Caddy、首页和新会话。

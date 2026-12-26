# 自动更新

生产主机每五分钟检查一次 `deploy` 分支，发现新的成功构建就备份、切换并核对，失败时退回上一版。本机和 CI 只构建和演练，不会直接发布。主机环境的准备见[部署与演练](DEPLOYMENT.md)。

## 发布包从哪里来

受保护的 `deploy` 分支成功 push 后，流水线生成 `agent-trust-demo-<提交SHA>-<尝试次数>`，保留七天。PR 和手动运行不会发布。

主机读取当前提交和最新一次成功尝试，然后验证：

- 仓库和工作流来源
- 产物摘要与归档白名单
- ELF 文件
- 控制文件清单
- 数据库迁移历史

运行包只包含 `manifest.json` 和 `release`。模板、更新器、用户单元或主机配置有变化时，更新器会拒绝切换，由人工审查后同步控制目录和已安装文件。GitHub 令牌只需要本仓库 Actions 和 Contents 的只读权限。

## 新主机

先准备好 Podman、源站配置和 TLS，并确认部署分支的成功产物与本地受信任的控制文件一致。使用 ubuntu 用户登录，安装目录是 `~/agent-trust`。

- `private/pull/token` 只允许所有者读取，权限 0600。
- 用离线的 RSA 密钥（3072 位以上）生成备份接收方证书，私钥单独保管。

以下命令会启动应用：

```sh
bash deploy/pull/bootstrap.sh "$PUBLIC_IPV4" /absolute/path/to/recipient.crt
```

安装器只支持首次安装，不得在已有主机上重新运行。它通过固定的 known_hosts 和本机私钥传输控制文件与公钥证书，并新建：

- 数据库凭据和日志目录
- 平台与各角色的密钥
- 业务端签名身份和两份查询令牌

已有的部署令牌会保留。如果中途中断，检查 `control`、`private/demo`、`release`、`private/pull/initial` 和 `pending`，不要重复生成身份。切勿打印 `runtime.env` 或完整的容器 inspect。

在主机上验证入口、访客隔离和健康状态后，再启用定时器：

```sh
cd ~/agent-trust
python3 -B control/manage.py status
python3 -B control/manage.py check
systemctl --user enable --now agent-trust-pull.timer agent-trust-backup.timer
systemctl --user list-timers 'agent-trust*'
cat private/pull/current
```

`check` 不会切换版本。手动拉取用 `systemctl --user start agent-trust-pull.service`。备份在每天 03:17 UTC 加一段随机延迟后执行。

服务通过 linger 和用户 `default.target` 随主机启动。主服务由 oneshot 和 RemainAfterExit 管理，所以判断是否正常运行还要看 Pod 的健康状态。

## 一次更新怎样进行

1. 核对 17 个 Pod、32 个内部网络、角色身份和备份证书。应用与基础容器的内存合计要低于 3072 MiB，可用磁盘至少 1 GiB。
2. 重新查询提交和产物 ID，确认没有变化。
3. 先停业务端与追溯台，再停编排和两个执行方，最后停平台。数据库和 Caddy 保持运行，页面和接口短时不可用。
4. 备份，切换 `release`，重建 16 个非数据库 Pod，按相反顺序启动。
5. 用 `--resolve` 把域名指向本机 443，分别检查两站的证书、根路径页面字节和空会话任务列表。再请求 `/api/agents` 与 `/trace-api/agents`，确认两个应用都能查询平台。
6. 全部通过后写入 `current`。外部 HTTPS 另行复核。

## 失败与回退

**商户台账也有版本限制。** “重复派单”首次成交后，旧商户无法重放询价智能体登记的接单票据。更新器的迁移检查不覆盖此差异。保留台账和平台历史，使用兼容版本向前修复，见 [ADR 0072](../adr/0072-purchase-evidence-demos.md#回退限制)。

迁移没有变化时，候选版本失败会自动恢复 `previous`，切回旧 `release` 并重建服务，失败的 SHA 被隔离。

如果迁移可能已执行、回退失败或切换中断，更新器保留 `pending`，阻止后续自动启动和切换。此时按以下步骤处理，**禁止自动降级数据库**：

1. 停止两个定时器。
2. 检查数据库版本、商户和日历的台账、已用运行凭证和备份，确认 `release` 与 `private/pull/previous` 的实际对应关系。
3. 先在隔离环境恢复。
4. 确认一致后，人工解除阻断。

诊断日志用 `journalctl --user -u agent-trust-pull.service` 查看，不要把日志或密钥传到外部。

## 停机与恢复

先对相应的 timer 执行 `disable --now`，等 service 结束，再停止主服务。恢复时启动主服务并核验，最后启用定时器。不要并行操作同一套服务。

静态 Podman 的 conmon 可能留在启动它的用户服务控制组内。备份和拉取都是 oneshot，默认退出信号会波及刚恢复的应用，所以只有这两个单元使用 `KillMode=process`。代价是超时后子进程可能继续存在。遇到这种情况，先看 `systemctl --user status`、运行中的 Pod 和备份目录，不要直接删除锁或 `pending`。主服务仍通过 ExecStop 管理整组 Pod。

## 升级控制文件

1. 停止两个定时器，确认没有备份或切换正在运行。
2. 审核后同步 `control` 下的模板和单元、用户单元目录，以及生效的主机配置，执行 `systemctl --user daemon-reload`。
3. 核对两项服务的 `KillMode`、宿主机 Caddy 的证书与配置，以及清单和备份恢复。
4. 重新启用定时器。备份单元结束后，再复查 17 个 Pod、宿主机 Caddy、首页和新会话。只看到备份成功还不够。

### 从旧版单站升级

旧控制器不接受双站归档，会报 `Manual infrastructure update required for manifest.json`。重复拉取或跳过摘要校验都不能解决。先保留原配置和备份，在隔离环境核对可恢复性，再让控制文件、环境、入口和运行包配套切换，过程可参考[双站上线记录](RELEASES.md)。

发布分支已从 `deployment` 改名为 `deploy`，旧更新器仍查询旧分支。已有主机要先同步控制目录和更新器。

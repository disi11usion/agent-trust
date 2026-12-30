# 自动更新

主机每五分钟检查 `deploy` 的最新成功构建。只有该分支的 push 会发布 `agent-trust-demo-<提交SHA>-<尝试次数>`，保留七天。PR、手动运行和直接推送 `main` 都不会发布。

主机核对仓库和工作流、提交与尝试次数、产物摘要、归档白名单、ELF、控制清单和迁移历史。包内只有 `manifest.json` 和 `release`。控制文件变更需[人工同步](#升级控制文件)。

## 新主机

先准备好 Podman、源站配置和 TLS，并确认部署分支的成功产物与本地受信任的控制文件一致。使用 ubuntu 用户登录，安装目录是 `~/agent-trust`。

- GitHub 令牌只授予本仓库 Actions 和 Contents 只读权限，`private/pull/token` 权限 0600。
- 用离线 RSA 密钥（至少 3072 位）生成备份接收证书，私钥另存。

**只在首次安装运行。** 安装器使用固定的 known_hosts 和本机私钥传送控制文件与公钥证书，生成数据库凭据、签名身份和两份查询令牌，随后启动应用。

```sh
bash deploy/pull/bootstrap.sh "$PUBLIC_IPV4" /absolute/path/to/recipient.crt
```

已有的部署令牌会保留。如果中途中断，检查 `control`、`private/demo`、`release`、`private/pull/initial` 和 `pending`，不要重复生成身份。切勿打印 `runtime.env` 或完整的容器 inspect。

先在主机验证两站入口、访客隔离与健康状态，通过后再启用定时器。

```sh
cd ~/agent-trust
python3 -B control/manage.py status
python3 -B control/manage.py check
systemctl --user enable --now agent-trust-pull.timer agent-trust-backup.timer
systemctl --user list-timers 'agent-trust*'
cat private/pull/current
```

`check` 不会切换版本。手动拉取用 `systemctl --user start agent-trust-pull.service`。备份在每天 03:17 UTC 加一段随机延迟后执行。

用户服务随 linger 和 `default.target` 启动。主服务是 oneshot，`RemainAfterExit` 不能代替 Pod 健康检查。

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

如果迁移可能已执行、回退失败或切换中断，更新器保留 `pending`，阻止后续自动启动和切换。**禁止自动降级数据库。**

1. 停止两个定时器。
2. 检查数据库版本、商户和日历的台账、已用运行凭证和备份，确认 `release` 与 `private/pull/previous` 的实际对应关系。
3. 先在隔离环境恢复。
4. 确认一致后，人工解除阻断。

诊断日志用 `journalctl --user -u agent-trust-pull.service` 查看，不要把日志或密钥传到外部。

## 停机与恢复

先对相应的 timer 执行 `disable --now`，等 service 结束，再停止主服务。恢复时启动主服务并核验，最后启用定时器。不要并行操作同一套服务。

备份与拉取单元使用 `KillMode=process`，避免结束服务时连带停止 conmon 管理的容器。超时后可能仍有子进程。先查 `systemctl --user status`、Pod 和备份目录，禁止直接删除锁或 `pending`。主服务仍通过 ExecStop 停止整组 Pod。

## 升级控制文件

1. 停止两个定时器，确认没有备份或切换正在运行。
2. 审核后同步 `control` 下的模板和单元、用户单元目录，以及生效的主机配置，执行 `systemctl --user daemon-reload`。
3. 核对两项服务的 `KillMode`、宿主机 Caddy 的证书与配置，以及清单和备份恢复。
4. 重新启用定时器。备份单元结束后，再复查 17 个 Pod、宿主机 Caddy、首页和新会话。只看到备份成功还不够。

### 从旧版单站升级

旧控制器遇到双站归档会报 `Manual infrastructure update required for manifest.json`，部分版本仍查询旧分支 `deployment`。保留原配置，验证备份后配套切换更新器、环境、入口与运行包。禁止跳过摘要校验。见[首次双站发布](RELEASES.md)。

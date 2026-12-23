# 32 · 怎样确认容器真的隔离，回退真的生效

在已启动 rootless Podman 的本机执行 `python3 -B deploy/local.py start`，测试只使用本次演练的合成数据。脚本只使用本机引擎。

1. 读 [Pod 模板](../../deploy/podman/) 和 [运行检查](../../deploy/rehearsal/probes.py)。从代理到平台，再到 PostgreSQL 逐条核对网络成员。容器内服务能监听端口与宿主机发布端口是两件事。同一个 Pod 的网络归基础容器管理。先用 podman pod inspect 找到 InfraContainerID，再检查它的端口映射和网络。只看应用容器会漏掉发布到宿主机的端口。检查挂载目标和读写标记即可，不要打印密钥或完整环境。
2. 运行 `python3 -B deploy/rehearse.py faults`。停止比价、停止商户和断开 B 的派工网络会产生不同的失败事件。对照实际订单及付款表，再验证恢复后原订单可以重放。检查商户日志能否在进程重启后继续对账。
3. 观察 cgroup v2 的 memory.current 和 memory.peak。前者是这一轮采样读到的用量，后者记录单个容器的历史峰值。求和时不能把不同时间出现的峰值之和当成整机瞬时峰值。另用 podman stats 采样基础容器开销。操作系统和虚拟机自身的开销还需另计。
4. 运行 `python3 -B deploy/rehearse.py rollback`。候选版本来自实际运行包，测试将候选首页替换成失败标记。看两次切换前后十三个应用容器的 ID 和数据库 ID。比对原报告、商户对账和台账，确认没有重复购买。自动回退不包含数据库降级。
5. 用 `python3 -B deploy/rehearse.py backup` 核对加密还原，再执行 `python3 -B deploy/local.py stop`。卷和签名材料会保留。单机演练没有覆盖整机丢失，不能据此推断可跨机接管。

[运行前提](../deployment/DEMO.md) · [决策](../adr/0035-podman-rehearsal.md) · [测试记录](../testing/TEST_STRATEGY.md#podman)

### 为什么部署演练要重新打包

[CI 工作流](../../.github/workflows/ci.yml)中，每个任务使用独立的运行器。即使 verify 等到了 backend 成功，也拿不到它的 target 目录。这里选择在各自的运行器上重新打包，代价是重复编译。排查时先看 backend 的完整 Maven 验证，再看 verify 的演示包构建和容器日志。只有前者执行后端全量测试。

## DIST-47 至 DIST-52 · 为什么三个地方都要查版本

运行 podman version，分别观察客户端和虚拟机内的服务端。再核对 podman info 的 OCI runtime、网络、cgroup 与存储。相同 Podman 版本也可能因 crun 编译选项而无法限内存。用一次性容器读取 memory.max 后检查命令退出码。只有输出却未退出仍属失败。

对照 [控制清单](../../deploy/pull/payload.py) 与[更新流程](../../deploy/pull/update.py)。修改临时样本中的控制文件会在停写前拒绝升级。再在隔离测试中改变迁移文件，比较 failed 和 pending 的区别。前者拒绝特定版本，后者阻止所有后续切换。发布路径见 [ADR 0036](../adr/0036-podman-release.md)。

## DIST-54 · 静态发布为何要单独验收

生产入口见 [ADR 0037](../adr/0037-host-caddy.md)。依次检查 Pod 内回环健康、宿主机套接字、直连源站的 HTTPS 和公网代理。上一层通过不代表下一层已就绪。删除旧容器不会更新宿主机静态文件，所以发布和回退都要比较实际首页与当前包。对照 test_gateway.py，观察失败候选为什么不能覆盖正在使用的站点。

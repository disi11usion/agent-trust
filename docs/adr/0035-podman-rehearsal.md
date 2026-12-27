# 0035 · 本机使用 Podman 原生清单

2026-12-23 采纳，用于本机演练和 CI。生产部署见 [0036](0036-podman-release.md)。

一个 Pod 内的进程共享网络，无法单独断开某个角色的派工链路。每个业务进程因此独占 Pod，[启动器](../../deploy/local.py) 按依赖顺序启动，用命名网络连接允许通信的角色。[清单](../../deploy/podman/) 固定镜像摘要和权限，渲染后从标准输入传给 Podman，避免口令出现在命令行。

macOS 只连接本机 rootless Machine。用 keep-id 保留私有文件权限，数据库独占卷。停止时按检出标签移除本项目的 Pod 和网络，保留卷和身份。

[拓扑检查](../../deploy/rehearsal/probes.py) 分开统计应用和基础容器内存。单机采样不能推算线上容量。当前规模和复现步骤见[部署与演练](../deployment/DEPLOYMENT.md)。

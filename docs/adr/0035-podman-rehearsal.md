# ADR 0035 · 本机使用 Podman 原生清单

2026-12-23，延续 [ADR 0032](0032-single-host-compose.md) 的角色、证据和单机隔离边界。范围限于本地演练及调用这些脚本的 CI 步骤，保留线上控制文件。

## 编排与隔离

- [Pod 清单](../../deploy/podman/) 声明应用命令、固定镜像摘要、健康探测、非 root 用户、只读根文件系统、内存、端口和挂载。十个独立角色按身份和端口复用 agent.yaml。Podman 通过标准输入接收渲染结果，避免把口令放进命令行或生成可分发的明文清单。模板依赖本地 hostPath 和 Podman 网络选项。
- [启动器](../../deploy/podman_run.py) 按依赖顺序创建 14 个 Pod。每个 Pod 只运行一个业务进程。合为一个 Pod 会共享网络命名空间，无法验证角色间隔离或单独断开 B 的派工网络。17 个命名网络和别名由 Podman CLI 传入。AGENT_NETWORK=compose 保留原协议的容器寻址含义。
- macOS 只连接当前用户的本机 rootless Machine 套接字。keep-id 映射保留宿主机私有文件权限。PostgreSQL 使用 999:999 的独立卷，使用镜像原有的套接字目录。额外挂载空目录会遮住该目录并导致启动时无权写入。
- 私有演练目录为 deploy/private/dist46-podman。Pod、私网和新卷标记本检出身份。停止时只删除本检出的 Pod 与网络，保留数据库卷与身份材料。对预先存在的同名 Podman 演练卷保留项目标签兼容检查。虚拟机生命周期由使用者管理。

## 验收和适用边界

[拓扑检查](../../deploy/inspect_stack.py) 分开验证应用容器和承载网络的基础容器。应用内存读 cgroup v2，基础容器使用 Podman stats 单独计入。不能把单机采样当成容量承诺。

回退沿用更新器的候选切换、隔离失败版本和恢复逻辑，本地将重启步骤替换为重建 13 个非数据库 Pod。备份演练在停写后分别加密转储、身份和商户日志，核对文件并在无网络的临时 PostgreSQL 中恢复。实测只覆盖本地 Podman，不代表线上部署或跨机恢复。线上 Compose 与 Podman 模板分开维护，测试检查固定镜像摘要和角色集合，今后更改挂载或启动参数也需同步核对。

[运行手册](../deployment/DEMO.md#本机复现) · [实测](../testing/TEST_STRATEGY.md#podman)

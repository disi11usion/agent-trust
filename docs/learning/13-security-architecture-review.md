# 13 · 从请求到写入的安全评审

## 按证据走查一次付款

从 [架构与时序图](../architecture/SYSTEM_ARCHITECTURE.md) 开始。历史 ALLOW 之后用户仍能撤销。由 CriticalGateway.enter 在任务锁内再从 PostgreSQL 加载请求，检查最新状态和授权。EvidenceVerifier.verify 验每条 Ed25519 检查点，重新计算依赖摘要与历史前缀。TraceService.assess 核原文、授权快照与版本。命令来自服务端，订单、付款与回执在本地事务中绑定。

一次重建使用 ID 索引、邻接表与 BFS，存储 O(V+E)，另有逐点签名验证和依赖摘要排序。命令写入受唯一约束保护。单纯先查再写有竞争窗口。按任务行串行排队让不同任务仍可并发。替代方案是乐观版本更新和冲突重试，需额外设计重放语义。

## 如何验收

在 backend 执行 `./mvnw '-Dtest=Trace*IntegrationTest,PaymentConcurrencyIntegrationTest,AuthorizationIntegrationTest,ApprovalIntegrationTest,Evidence*IntegrationTest' test`。taskLockSerializesPaymentAndRevocation 用八个不同的 PostgreSQL 后端进程，先锁任务再让其余请求等待，观察真实阻塞关系。撤销先提交时一笔拒绝，其余冲突，付款为零。付款先提交时撤销冲突，同命令重放返回同一回执。只看 HTTP 状态会遗漏回滚和重复写入。

ExecutionCheck.verify 核对已签请求、裁决、执行结果与台账。DELEGATE 的有效权限证明来自签名快照。未配对写入只表明证据和台账不一致，不能直接推断责任。suffixDamageIsVisibleButDoesNotRewriteHistory 分别修改后续签名、内容、摘要、来源或边，观察旧报告不变和全任务核验失败。

平台能见证自己采集的字节，公钥验证无法判断运行时是否绕过了包装器。完整有效的旧库快照缺少外部对照，只靠本机摘要也无法察觉整体回滚。当前实现没有独立 Agent 密钥、外部锚点或对恶意插件的隔离。

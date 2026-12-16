# 13 · 从请求到写入的安全评审

## 按证据走查一次付款

从 [架构与时序图](../architecture/TRAJECTORY_ANALYSIS.md) 开始。历史 ALLOW 之后用户仍能撤销。由 CriticalGateway.enter 在任务锁内再从 PostgreSQL 加载请求，检查最新状态和授权。EvidenceVerifier.verify 验每条 Ed25519 检查点，重新计算依赖摘要与历史前缀。TraceService.assess 核原文、授权快照与版本。命令来自服务端，订单、付款与回执在本地事务中绑定。

一次重建使用 ID 索引、邻接表与 BFS，存储 O(V+E)，另有逐点签名验证和依赖摘要排序。命令写入受唯一约束保护。单纯先查再写有竞争窗口。按任务行串行排队让不同任务仍可并发。替代方案是乐观版本更新和冲突重试，需额外设计重放语义。

## 如何验收

在 backend 执行 `./mvnw -Dtest=TraceIntegrationTest,AuthorizationIntegrationTest,DiagnosticIntegrationTest test`。taskLockSerializesPaymentAndRevocation 用八个不同的 PostgreSQL 后端进程，先锁任务再让其余请求等待，观察真实阻塞关系。撤销先提交时一笔拒绝，其余冲突，付款为零。付款先提交时撤销冲突，同命令重放返回同一回执。只看 HTTP 状态会遗漏回滚和重复写入。

[研究映射](../architecture/RESEARCH_MAPPING.md) 中前缀测量解释过程，副作用评估验证写入，假设验证定位原因，成功轨迹只辅助找差异。四类诊断都不能签发授权。现有验签只承诺平台对已采集内容的见证。日志审计不是独立防篡改存储。未来可用外部锚点检测整体回滚。

**面试追问**　为什么签名全真仍要拒绝？平台能够如实签下“只拿 A 和 C 比价”。若授权要求 A、B、C，必须从完整图重新核对必要输入。签名保障事实可核验，业务规则决定是否满足用户要求。

# ADR 0008 · 网关执行与授权表领域中立

2026-12-17 采纳，完成 [ADR 0007](0007-action-domain.md) 留下的两项。

- **执行路径插件化。** CriticalGateway 只保留生命周期：重建、评估、过期与撤销、授权锁、裁决、签名、状态迁移和重放。副作用写入、领域锁检查和后续请求交给 ActionDomain.executor()。原先以"场景是否为空"区分下单与付款，现在由 Executor.Stage 声明 INLINE 或 FOLLOW_UP。
- **授权表通用化。** V4 把意图与授权的采购列折叠进字符串值 jsonb `limits`，采购原有约束改写为只对 `procurement-v1` 行生效的 CHECK。tasks 记录 domain_id，意图和授权用组合外键继承。现有行按原值回填，旧 AUTHORIZE 快照重算后仍相等。
- **多领域。** DomainRegistry 按任务选领域，EvidenceVerifier 按任务标识验签，不再提供全局 EvidenceProfile Bean。
- **第二个领域。** 会议排期 `scheduling-v1` 通过 V5 增加自己的约束与台账，核心表未改。它没有金额和后续请求，覆盖了 INLINE 直接完成任务的路径。

取舍：

- 选择 jsonb 而不是每个领域一张意图表，是为了让核心仓储与外键保持一份；代价是领域约束写成 CHECK 表达式，可读性不如列约束。若某个领域的 limits 需要被大量检索，再为它单独建表。
- 字段名 `paymentRequestId`、`receipt` 为兼容现有 HTTP 调用方保留，含义改为"后续请求"和"台账资源"。
- 网关的 FOLLOW_UP 前置核对沿用 `UNVERIFIED_ORDER` 原因码，避免改变已有拒绝码。
- 会议排期最初只由集成测试驱动，随后接入 HTTP（按任务领域路由 confirm / approve）和工作台。

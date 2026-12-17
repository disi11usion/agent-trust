# ADR 0007 · 通过 ActionDomain 接入业务领域

2026-12-17 采纳。

核心代码原先在重建、评估、执行核对和签名里直接写采购规则，换一种智能体动作就要改核心。现在核心通过 [ActionDomain](../architecture/ACTION_DOMAIN.md) 获取领域规则，采购是第一个实现。

- evidence 包只接收 EvidenceProfile（域标识和受理规则），不依赖任何业务包。采购域标识保持 procurement-v1，已有签名不受影响。
- 重建、评估和执行核对走接口；ExecutionCheck 只保留裁决、结果配对和阶段判断，台账配对交给领域的 Ledger。
- 并行调用拆成通用的 TracedInvocations 和采购的 ProcurementAgents。超时、异常和空结果由核心记录，结果校验由领域负责。
- 模拟场景移到 procurement.demo，接口字段名 inputs 不变，前端无需修改。
- 暂不处理：执行网关的下单与付款路径，以及意图和授权表的采购字段。它们涉及数据库结构，计划与 Flyway V4 一起做。

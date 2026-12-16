# 从可信采集到独立重建

```mermaid
flowchart TD
    U[持有者与原始请求] --> S[ProcurementService 任务锁与事务]
    S --> R[ProcurementRuntime 模拟选择]
    R --> B[TracedInvocations 调用与上下文]
    B --> W[EvidenceRecorder 摘要与签名]
    W --> DB[(PostgreSQL)]
    S --> G[CriticalGateway]
    G --> T[TraceService.snapshot]
    Q[只读查询] --> T
    DB --> T
    T --> V[EvidenceGraph 和 EvidenceVerifier]
    V --> P[目标前缀与反向 BFS]
    P --> C[采购证据检查与参数血缘]
    C --> H[TraceReport]
    H --> A[授权复核与 Assessment]
    A --> G
    G --> W
    G --> DB
    V --> X[ExecutionCheck 后续核对]
    DB --> X
    H --> UI[工作台]
    A --> UI
    X --> UI
    B -.运行跨度.-> O[可选 Telemetry]
```

读写入口共享重建核心。Review 组合历史报告、历史判断和明确隔离的后续结果。CriticalGateway.enter 持有任务锁，按同一申请重新验证。ALLOW 才能生成不可变 Command，订单、付款、决策和证明在同一事务提交。重放只返回已配对回执。状态不合法返回冲突。

- [采集时序](EVENT_MODEL.md) · [线程边界](TRACE_CONTEXT.md) · [平台签名](CRYPTOGRAPHIC_EVIDENCE.md)
- [类型边](EVIDENCE_GRAPH.md) · [重建流程](TRACE_RECONSTRUCTION.md) · [血缘](PARAMETER_LINEAGE.md) · [历史接口](TRACE_REPORT.md)
- [意图与网关](INTENT_VERIFICATION.md) · [信任模型](TRUST_MODEL.md) · [测试](../testing/TEST_STRATEGY.md)

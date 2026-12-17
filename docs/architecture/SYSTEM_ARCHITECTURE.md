# 从可信采集到独立重建

```mermaid
flowchart TD
    U[持有者与原始请求] --> S[ProcurementService 任务锁与事务]
    S --> R[ScenarioRuntime 模拟选择]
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

## 包结构

后端按功能分包，同属一个模块化单体。核心（evidence、trace、gateway、runtime）不认识任何具体业务，业务规则通过 [ActionDomain](ACTION_DOMAIN.md) 接口接入，采购是第一个实现。

| 包 | 职责 | 主要类 |
|---|---|---|
| evidence | 证据格式、规范编码、签名、持久化、建图与验签。不依赖其他业务包 | Evidence, EvidenceProfile, Canonical, PlatformKeys, EvidenceRecorder, EvidenceRepository, EvidenceGraph, EvidenceVerifier, AgentTraceContext |
| trace | 按目标申请重建前缀、通用血缘路径与报告，只读 | TraceService, TraceReconstructor, ParameterLineage, TraceReport |
| gateway | 历史判断、执行网关、裁决落库与通用执行核对 | CriticalGateway, Assessment, ExecutionCheck, Verdict, Decision, DecisionRepository |
| domain | 领域插件接口与装配 | ActionDomain, DomainConfiguration |
| runtime | 通用的受追踪并行调用：超时、异常、重试 | TracedInvocations |
| authorization | 意图、授权版本与首次确认摘要 | Intent, Grant, Proposal, AuthorizationRepository |
| task | 任务行与状态 | Task, TaskStatus, TaskRepository |
| procurement | 采购领域实现：智能体、证据规则、血缘规则、请求策略、订单与付款台账 | ProcurementDomain, ProcurementAgents, ProcurementEvidenceChecks, ProcurementLineage, ProcurementLedger, ProcurementService, LedgerRepository |
| procurement.demo | 本地确定性模拟与故障场景 | Scenario, ScenarioRuntime |
| web | HTTP 协议转换与本地持有者 Cookie | TaskController, TraceController, OwnerCookie |
| shared | 异常映射、冲突守卫与可选遥测 | ApiExceptionHandler, Preconditions, Telemetry |

仍未插件化的部分：CriticalGateway 的执行路径（下单、付款、锁单核对和下单后发起付款提议）直接使用采购台账；authorization 中的 Intent 与 Grant 以及 user_intents、authorizations 表仍写死采购字段。两者计划随数据库泛化一起处理。

前端同样按功能组织：app 为外壳与工作台编排，lib 为 API 客户端与视图模型，features/setup 为任务配置表单，features/trace 为调用图、时间线和检查器。

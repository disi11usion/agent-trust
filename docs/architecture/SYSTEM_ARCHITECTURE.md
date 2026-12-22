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

后端按功能分包，同属一个模块化单体。核心（evidence、trace、gateway、runtime）不认识任何具体业务，业务规则通过 [ActionDomain](ACTION_DOMAIN.md) 接口接入，每个任务记录自己的领域。现有采购和会议排期两个实现。

| 包 | 职责 | 主要类 |
|---|---|---|
| evidence | 证据格式、规范编码、签名、持久化、建图与验签。不依赖其他业务包 | Evidence, EvidenceProfile, Canonical, PlatformKeys, EvidenceRecorder, EvidenceChain, CallJournal, EvidenceRepository, EvidenceGraph, GraphValidation, EvidenceVerifier, AgentTraceContext |
| trace | 按目标申请重建前缀、通用血缘路径与报告，只读 | TraceService, HistoricalAssessment, CallHistory, TraceReconstructor, ParameterLineage, TraceReport |
| gateway | 历史判断、执行网关、裁决落库、领域执行器接口与通用执行核对 | CriticalGateway, Executor, Assessment, ExecutionCheck, Verdict, Decision, DecisionRepository |
| workflow | 各领域共用的提交、首次确认、执行与撤销；领域工作流接口 | TaskWorkflow, DomainService |
| domain | 领域插件接口与按任务选择 | ActionDomain, DomainRegistry |
| runtime | 通用的受追踪并行调用：超时、异常、重试 | TracedInvocations |
| authorization | 领域中立的意图、授权版本（limits 为 jsonb）与首次确认摘要 | Intent, Grant, Proposal, AuthorizationRepository |
| task | 任务行与状态 | Task, TaskStatus, TaskRepository |
| procurement | 采购领域实现：意图解析、智能体、证据规则、血缘规则、请求策略、执行器、订单与付款台账 | ProcurementDomain, PurchaseIntent, ProcurementAgents, ProcurementEvidenceChecks, QuoteComparison, ProcurementLineage, ProcurementExecutor, ProcurementLedger, ProcurementService, LedgerRepository |
| procurement.demo | 本地确定性模拟与故障场景 | Scenario, ScenarioRuntime |
| scheduling | 第二个示例领域：会议排期 | SchedulingDomain, SchedulingAgents, SchedulingEvidence, SchedulingInputs, SchedulingLineage, SchedulingExecutor, SchedulingLedger, SchedulingService, BookingRepository |
| web | HTTP 协议转换与本地持有者 Cookie | TaskController, TraceController, OwnerCookie |
| shared | 异常映射、冲突守卫与可选遥测 | ApiExceptionHandler, Preconditions, Telemetry |

执行路径与授权表已在 [ADR 0008](../adr/0008-domain-neutral-gateway.md) 中领域中立化。仍偏向采购的地方：Outcome 的字段名和历史列表的“已付款”标记沿用采购含义。

前端 app 中的 useWorkbench 负责查询和命令，useTraceSelection 负责报告匹配和定位。lib/graph.ts 投影事件并布局，features/setup 管理表单，features/trace 展示调用图、时间线及证据核对。见[模块边界](../adr/0012-module-boundaries.md)。

## RECOVERY-21 确认恢复

[ConfirmationRecovery](../../backend/src/main/java/com/agenttrust/workflow/ConfirmationRecovery.java) 在首次授权之前锁定任务并核对已签输入。HTTP 持有者可重发原确认，或向 `POST /api/tasks/{id}/recover` 发送同一份 `{"version":1,"inputs":"STANDARD"}`。后者要求已存在确认记录，锁竞争立即返回 409 IN_FLIGHT。普通确认会等待任务锁。只读 calls 的 INCOMPLETE 语义保持不变。成功重放返回原 eventId、后续请求或预订回执及 replay=true。授权过期不能借恢复继续执行。见 [ADR 0013](../adr/0013-confirmation-recovery.md)。

## PERF-22 重建成本

[实测矩阵](../testing/TEST_STRATEGY.md#perf-22)区分目标前缀和完整历史。锁内全历史验签会放大同任务排队时间。暂保留完整验证，见 [ADR 0014](../adr/0014-reconstruction-cost.md)。

## 独立核验和分析

[TRUST-23](TRUST_MODEL.md#trust-23--可选历史下界) 由 HistoryWitness 在启动时核对独立清单，EvidenceVerifier 在重建时检查历史下界。可选[分析模块](AI_INTEGRATION.md)只依赖完成后的只读报告，单独保存建议。核心模块和网关不依赖分析模块。

## Phase 6

[增量验签](TRACE_RECONSTRUCTION.md#verify-25-增量验签)仅在 EvidenceVerifier 内复用成功的签名校验，TraceReport 和网关仍读取本次数据库快照。[锚点维护](ANCHOR_PUBLISHER.md)使用同一 JAR 的非 Web 启动方式。AnchorPublisher 取得文件锁后调用 HistoryWitness.inspect，事务内全量验签，事务结束后 AnchorJournal 发布。服务进程不写锚点。

## Phase 8 · 查询与执行分工

两领域通过 TracedInvocations 调度只读 Mock，EvidenceRecorder 保存受理与返回。受理前拒绝从 CallJournal 独立落库。CallHistory 只读复核两种记录，ConfirmationRecovery 仍只消费受理历史。TraceReconstructor 只在可信申请前缀上计算风险，Assessment 只读既有规则。网关仍以任务锁、授权与不可变命令控制模拟副作用。[报告与审计接口](TRACE_REPORT.md)

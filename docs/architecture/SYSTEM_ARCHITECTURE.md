# 系统架构

2026-12-17 的[完整结构、实际服务时序与异常传播图](TRAJECTORY_ANALYSIS.md)覆盖任务级只读诊断和可选遥测。以下保留首期方案。

截至 2026-12-16，首条可运行路径支持用户确认、并行本地报价、签名、下单前验证、付款前验证、重启回查和 React 工作台。核心目标是通过 EXEC_REQ 恢复其形成过程。单个 trace 功能包内以类划分采集、重建、验证与执行，未实现的通用任务状态和业务扩展仍作为目标。

```mermaid
flowchart LR
    UI[React 追溯工作台] --> T[TraceController]
    T --> S[ProcurementService]
    S --> O[ProcurementRuntime]
    O --> W[EvidenceRecorder]
    W --> K[PlatformKeys]
    W --> DB[(PostgreSQL)]
    S --> G[CriticalGateway]
    G --> R[TraceService]
    T -->|只读重建| R
    DB --> R
    R --> E[EvidenceGraph / EvidenceVerifier]
    E --> L[TraceReconstructor / ParameterLineage]
    L --> P[TraceReport]
    P --> V[Assessment]
    V --> G
    G -->|不可变 Command| X[本地订单与台账]
    X --> DB
```

[事件](EVENT_MODEL.md) · [上下文](TRACE_CONTEXT.md) · [图](EVIDENCE_GRAPH.md) · [密码学](CRYPTOGRAPHIC_EVIDENCE.md) · [重建算法](TRACE_RECONSTRUCTION.md) · [血缘](PARAMETER_LINEAGE.md) · [报告](TRACE_REPORT.md)

## 一次采购与单次审批

```mermaid
flowchart TD
    R[保存原始请求] --> C[生成候选意图]
    C --> Q{用户明确确认范围}
    H[等待补充授权] -->|核对候选并确认 v2| O
    H -->|撤销| Z[取消]
    Q -->|确认| O[计划 → 搜索 → 比较]
    O --> D{尝试下单}
    D -->|仅查询且正常结束| F[完成]
    D -->|提交候选订单| G{网关验证下单}
    G -->|拒绝| X[记录拒绝并终止]
    G -->|待确认| H
    G -->|允许| B[锁定订单]
    B --> P{网关验证付款}
    P -->|拒绝| X
    P -->|允许| L[提交模拟台账与回执]
    L --> F
```

```mermaid
sequenceDiagram
    actor U as 用户
    participant S as TaskService
    participant O as Orchestrator
    participant A as Agents
    participant G as Gateway
    participant V as Verifier
    participant D as PostgreSQL
    U->>S: 提交请求，查看候选后确认版本
    S->>D: 原文、意图快照与确认授权
    S->>O: 启动 attempt
    loop 按注册顺序运行
        O->>A: 受限上下文
        A-->>O: 候选输出
        O->>D: 写入委托与尝试事件
        opt 下单或付款
            O->>G: taskId + eventId
            G->>D: 开事务，锁任务并读取授权、订单、证据
            G->>V: 不可变快照
            V-->>G: 决策与每条规则的结果
            alt 首次允许
                G->>D: 写决策、订单或付款及状态，同事务提交
            else 拒绝或待确认
                G->>D: 写决策与状态并提交，停止后续调度
            end
            G-->>O: 已提交的结果
        end
    end
    U->>S: 查询任务和时间线
```

重复付款及撤销竞争详见[验证设计](INTENT_VERIFICATION.md)。主流程同步 HTTP 拉取，后续 SSE 只改变展示方式。

## 任务状态（目标）

```mermaid
stateDiagram-v2
    [*] --> CREATED
    CREATED --> PENDING_CONFIRMATION
    PENDING_CONFIRMATION --> AUTHORIZED
    PENDING_CONFIRMATION --> WAITING_APPROVAL
    AUTHORIZED --> RUNNING
    RUNNING --> WAITING_APPROVAL
    WAITING_APPROVAL --> PENDING_CONFIRMATION: 新版本
    RUNNING --> COMPLETED
    RUNNING --> DENIED
    RUNNING --> FAILED: 超时或技术失败
    FAILED --> AUTHORIZED: 可重试且无已提交副作用，重新校验
    PENDING_CONFIRMATION --> CANCELLED
    AUTHORIZED --> CANCELLED
    WAITING_APPROVAL --> CANCELLED
    RUNNING --> CANCELLED: 取消先提交
    COMPLETED --> [*]
    DENIED --> [*]
    CANCELLED --> [*]
```

V1 的 CHECK 只限制状态集合。Service 后续按旧状态条件更新并检查受影响行数，关键路径先锁任务。失败恢复先查回执，再确定重试点并生成新 attemptId。撤销针对授权版本，运行中下一次关键操作写拒绝。主动取消针对任务，阻止继续调度。重跑终结任务生成新 taskId。

## 编排约束

PlannerAgent 拆步骤，ProductSearchAgent 查本地目录，ComparisonAgent 选择满足约束的候选，OrderAgent 与 PaymentAgent 只能提议。上下文含 taskId、attemptId、父事件、授权版本、角色、可执行及可委托权限、截止时间、深度和剩余步数。运行时按注册表校验返回类型和资源上限。异常写失败事件，不用错误输出伪造成功步骤。

当前提交任务在 PENDING_CONFIRMATION。仅查询正常结束进入 COMPLETED，越权下单进入 DENIED。未明确购买的合规候选进入 WAITING_APPROVAL，撤销进入 CANCELLED，确认后换版并重跑。直接购买或换版后的下单申请验证失败进入 DENIED，成功进入 RUNNING 等待独立付款请求。付款后转 COMPLETED 或 DENIED。撤销后原请求仍可提交以验证拒绝。确认事务内仅执行本地、确定性、无外部网络的并行查询。真实外部工具必须拆成提交任务、异步采集、重新锁定校验三段。当前的 FAILURE 为已观察到的模拟工具失败，数据库异常回滚后的独立失败审计仍待实现。

## 实际重建时序

```mermaid
sequenceDiagram
    actor User as 用户
    participant API as TraceController
    participant S as TraceService
    participant DB as PostgreSQL
    participant R as TraceReconstructor
    participant V as EvidenceVerifier
    User->>API: 重建历史 EXEC_REQ
    API->>S: eventId 与 Cookie 摘要
    S->>DB: 一致快照内查归属、历史前缀与边
    S->>R: 节点、边和当前事件 ID
    R->>R: 反向 BFS 与全图结构校验
    R->>V: 全图摘要、历史前缀和平台签名
    R->>R: 旁支、必要报价与参数血缘
    R-->>S: TraceReport
    S->>DB: 授权现状与已签决策核对
    S-->>API: 历史评价、原决策与当前授权
    API-->>User: 可切换的证据视图
```

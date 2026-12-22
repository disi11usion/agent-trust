# 14 · 为什么同价不能代替来源

## 固定价格，改变引用

读 EvidenceIntegrationTest.equalPricesCannotReplaceAnExplicitSource。三份 INGEST 均返回 45000 分，Search 返回 48600 分。比较输入有 A、B、C 三条 DECISION 边，只有 B 提供选中值。按数值去匹配会得到三个答案，按 DATA 和字段映射能唯一定位本例中的 B。第二个申请刻意省去 DATA，签名可以成立，来源仍是 UNKNOWN。

```mermaid
flowchart LR
    A[A 报价] -->|决策| C[比较]
    B[B 报价] -->|决策与取值| C
    D[C 报价] -->|决策| C
    C --> R[比价返回] --> O[下单申请] --> L[锁单结果] --> P[付款申请]
    X[外部输入 B] -->|收款方覆盖| P
```

上图折叠了调用节点，外部覆盖是另一项独立实验。在正常 A 订单中，金额沿锁单 DATA 回溯，payee 则可能在申请中由 payeeSource 指向独立 INGEST。一次外部接收与一次实际改写分别由两个事件证明。ParameterLineage.paths 反查字段索引，遇到价格、运费和优惠时保留三个 Origin。orderId 来自订单结果，预算来自已确认授权。图高亮只能展示已记录的关系，不能推断缺失报价的责任。

## 重试、换计划和技术失败

```mermaid
flowchart TD
    P[原计划] --> A[搜索尝试]
    A --> T[超时]
    T -->|RETRY_OF| R[新 attemptId]
    R --> Q[报价与返回]
    P --> S[缺货尝试]
    S --> F[NO_STOCK]
    F -->|DATA| N[新计划]
    P -->|REPLAN_OF| N
    N --> M[重新并行搜索]
```

两条路径对应独立演示。EvidenceGraph.legal 要求重试的委托不变、尝试变化，换计划保留旧计划引用。ProcurementEvidenceChecks 用父调用传播计划 ID。兄弟节点即使恰好相邻也不会继承对方的状态。没有失败 DATA 时报告 VALID_REPLAN_TRIGGER 缺口。若只在表中取最后一次成功返回，会漏掉被替换的旧输入。

TracedInvocations.prepare 为整批查询设定单调时钟截止时间，invokeBatch 并行派发并按原序收集。技术失败只记录分类。technicalFailuresBecomeSignedFacts 从提交后的 execution_events 回读脱敏错误并检查 orders 为空。interruptedOrchestrationRollsBackWithoutClosingTheTask 使用测试夹具，在同一事务内合成历史，中断后只剩先前提交的 ROOT。实际确认在等待前已提交派工。进程中断后如何判断原尝试和重试资格，见 [ADR 0028](../adr/0028-short-transactions.md)。

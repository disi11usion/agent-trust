# 10 · 先验证异常，再定位来源（历史实验）

> 以下方法、类名、命令和指标记录 5fa9218 当时的实验，已由 [ADR 0006](../adr/0006-trace-first.md) 取代。当前实现见[学习路线](../learning/README.md)。

## 为何不能看最后一个失败的角色

A 为 486 元，B 为 459 元。OrderAgent 可以忠实转发错误选择。网关拒绝只表示该请求被拦截。[VerifyMAS 图 2](https://arxiv.org/pdf/2605.17467) 将轨迹层的假设验证与角色定位分离，使用专用验证器。这里用可复验的采购事实约束候选。

## 实现路线

TraceReconstructor.compare 检查必要目录、已签 INGEST 与 DECISION 输入集合。Assessment 给出预期值、实际值和事件。Attribution.verify 再结合 SideEffectAudit.Action 中核验过的裁决，区分 SUPPORTED、REFUTED、INSUFFICIENT_EVIDENCE。Attribution.path 从申请向上游做 BFS，用 ArrayDeque 维护队列，HashMap 保存返回指针，恢复一条最短传播路径。下图的旁支不在这条路径里。

```mermaid
flowchart LR
    B[旁支 B] -.支持遗漏假设.-> H[遗漏已有报价]
    C[比价决策] --> R[返回] --> Q[下单申请] --> G[网关拒绝]
    C -.输入集合.-> H
```

H 个定位候选最坏 O(H(V+E))，每次搜索额外空间 O(V)。若需要大量归因，可按申请共享最短路径树。直接把最后节点当作源头更便宜，却无法区分传播和产生。平台只能核对已采集的事实，无法证明某人的动机。

**实验**　在 backend 运行 `./mvnw -Dtest=DiagnosticIntegrationTest#attributionUsesBothBranches test`。比较遗漏报价与确实缺少报价。前者能指向 ComparisonAgent，后者可以排除“已取得但未采用”，不能归责于比价者。

**面试追问**　外部收款方从哪里进入？先看外部 INGEST 的 sourceType，再沿 DATA 找到实际变参的付款申请，最后看拒绝裁决和付款行数。外部值的接收角色不能代表外部来源的真实身份。

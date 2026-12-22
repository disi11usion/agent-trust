# 12 · 虚拟线程里的两个上下文

## 观测为什么独立

业务证据包含已签引用，但缺少耗时。技术追踪可以采样，无法承担必须完整的业务证明。依据 [GenAI 工作流和工具语义](../architecture/OPENTELEMETRY.md)，Java 控制采购，目录由本地适配器执行，不涉及模型提供方。本节依据工程规范，不把可观测性当作论文中的归因方法。

## 由父操作到并行查询

```mermaid
flowchart TD
    W[invoke_workflow procurement] --> P[agenttrust.parallel_search]
    P --> A[execute_tool catalog_search A]
    P --> B[execute_tool catalog_search B]
    W --> R[agenttrust.trace.reconstruct]
    W --> G[agenttrust.gateway.evaluate]
```

图中 A、B 用于区分兄弟调用，两个 Span 名相同。TracedInvocations.invokeBatch 在事务外用虚拟线程执行查询。Telemetry.tool 在提交点抓 Context，子线程建立作用域，Telemetry.observe 创建 Span 并在 finally 结束。AgentTraceContext 单独随 Quote.query 返回并核对。Scope 恢复失败也不能重做业务。若有 N 次调用，包裹开销按调用线性增长，后台队列最多 1024 个 Span。同步导出可能阻塞持锁线程，自动探针还可能重复采集。这里只开本机批量导出。

**实验**　在 backend 运行 `./mvnw -Dtest=ObservabilityIsolationTest test`，检查每次工作流的三个查询具有同一父跨度和不同 ID。回到根目录运行 `python3 scripts/restart-test.py`，对比开启、关闭和零采样的独立进程。无原文、付款字段或私钥属性。

**面试追问**　Span 树如何表达多个报价同时影响一项决策？父子关系描述调用嵌套，诊断上可以另加 Links。可信依据是数据库中的多条 DECISION 和 DATA 边。即使追踪全部丢失，仍能重算。

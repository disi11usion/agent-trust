# 26 · 如何提高工具调用的可信采集覆盖能力

Complete Mediation 要求每次受控访问都经过检查。过去用普通函数调用日历，同名参会人可能复用另一个任务的响应。现在要回答两件事，调用前有没有资格，返回后能否和原尝试配对。

```mermaid
sequenceDiagram
    participant A as 领域编排
    participant W as EvidenceRecorder
    participant T as TracedInvocations
    participant M as 虚拟线程 Mock
    A->>W: acceptTool 校验作用域
    W->>W: 写主链和独立开始记录
    W-->>A: 提供本次开始对象
    A->>T: 不可变查询和开始对象
    T->>W: claimTool 消耗派发资格
    T->>M: invoke
    M-->>T: 结果或异常
    T->>W: 编排线程记录返回或失败
```

## 代码阅读

1. [ToolScope](../../backend/src/main/java/com/agenttrust/evidence/ToolScope.java) 检查工具名、角色前缀、授权主体集合和固定参数。请求摘要绑定动作和规范参数。摘要相同的重试仍有独立 attemptId。AgentTraceContext 以开始事件哈希绑定这些参数。
2. [TracedInvocations.parallel](../../backend/src/main/java/com/agenttrust/runtime/TracedInvocations.java) 在派发整个批次前逐个检查。只有本次 writer 写完开始记录并返回的对象能调度一次。

```java
calls = List.copyOf(calls);
for (var call : calls) {
    var q = call.query();
    writer.claimTool(call.start(), q.context(), q.tool(), q.arguments());
}
```

3. 每个虚拟线程执行一次 QueryTool.invoke，独立计算截止时间。工具不接收 JdbcClient、签名器或业务服务。可选遥测只传播诊断上下文。编排线程按提交顺序收集，迟到结果按超时处理，shutdownNow 尝试取消但不能强制结束任意代码。
4. ProcurementAgents.recordQuote 和 SchedulingAgents.record 校验原查询及业务数据。成功写 INGEST、RETURN，失败写 FAILURE。重试由编排器针对 A 的超时明确启动一次，保留旧失败。外层事务仍持有任务锁，工具等待会延长锁占用。
5. [ToolCoverage](../../backend/src/main/java/com/agenttrust/trace/ToolCoverage.java) 对照独立开始记录、摘要、返回来源和终态。即使只剩已签 CallStart，也只能报告受理和 UNKNOWN。

## 运行实验

```sh
./scripts/local-db.sh start
(cd backend && ./mvnw -Dtest=ToolArchitectureTest,ToolCoverageIntegrationTest,EvidenceCollectionIntegrationTest,CalendarFailureIntegrationTest test)
```

在三商户采购中选择「搜索失败后重试」。展开任务工具调用记录，核对 A 的两个尝试、B 和 C 各一次。A 首次由 Mock 抛出 TimedOut，另有测试让真实截止时间到期。再开排期任务，查看 calendar_freebusy。下列只读查询在 agent_trust_test 中对照物理行，签名仍须由后端核实。

```sql
SELECT s.task_id,s.agent_id,s.attempt_id,s.start_kind,e.event_type
FROM call_starts s LEFT JOIN execution_events e
  ON e.task_id=s.task_id AND e.attempt_id=s.attempt_id
 AND e.event_type IN ('RETURN','FAILURE')
WHERE s.action IN ('SEARCH','LOOKUP')
ORDER BY s.started_at DESC LIMIT 12;
```

ToolCoverageIntegrationTest 的测试工具在独立队列记录实际进入的上下文，核对集合、唯一性、事务隔离和跨任务响应拒绝。ToolArchitectureTest 使用 Java 25 ClassFile 检查产物的接口、引用和调用指令。前者观察具体实验，后者防止常规代码越界。

## 面试追问

**受理能证明实际执行吗？** 不能。可能刚写完开始记录就中断。返回也只是平台观察，没有工具侧独立回执。

**如何发现完全绕过边界的调用？** 单 JVM 无法普遍做到。后续可让独立工具服务校验调用身份和参数摘要、持久化幂等回执，再由另一读者对照请求集合。即使超时，也先核查未知结果，不能推断副作用不存在。

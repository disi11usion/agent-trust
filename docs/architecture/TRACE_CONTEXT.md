# 业务上下文

> 历史记录。版本 60 已取代本文中的旧协议、业务裁决、历史兼容和启动要求。请按[当前说明](../SELF_DESCRIPTION.md)操作。旧命令与旧实测仅供对照。

可信入口把匿名演示主体、任务、原始请求和已签 ROOT 关联。授权前没有委托。之后由领域编排调用 EvidenceRecorder 写 DELEGATE、ACCEPT，AgentTraceContext.from 从已记录事件生成不可变 Record，包含 taskId、rootEventId、currentEventId、attemptId、delegationId、authorizationId、authorizationVersion、agentId、chainHeadHash。链头指当前分支事件摘要。父引用与额外依赖在持久化边中，不要求把整张图传给 Agent。

```mermaid
sequenceDiagram
    participant R as 可信运行时
    participant W as 证据写入器
    participant A as 搜索线程 A
    participant B as 搜索线程 B
    participant C as 比价
    R->>W: 分别写入两组 DELEGATE / ACCEPT
    R->>R: 提交授权和派工，释放连接
    par 事务外显式传值
      R->>A: 上下文 A
      A-->>R: 上下文 A 和报价
    and
      R->>B: 上下文 B
      B-->>R: 上下文 B 和报价
    end
    R->>R: 重新加锁、验签、核对租约和派工
    R->>R: 检查返回上下文，按派发顺序收集
    R->>W: INGEST / RETURN
    R->>C: 多个返回事件
    C-->>W: DECISION 和选中来源
```

Java 25 虚拟线程不共享 JDBC 事务。工作线程执行本地查询或向配置的角色地址发送已签派工，主线程写证据，未使用 ThreadLocal 承载授权。RETRY 分配新 attemptId，RETRY_OF 指向失败。采购首次确认和补充确认的 Batch 都只能消费一次。进程中断后按已签场景和历史恢复。远程接管先在锁内取得租约，再到事务外按尝试编号查询。已完成的原结果可按签名完成时间核实，仍未知时记录 RESULT_UNKNOWN，再决定是否创建新尝试。

traceId、spanId 和 parentSpanId 仍可为空，技术遥测关闭不影响取证。未来可通过 HTTP、MCP 或 A2A 传递自定义提示 `Intent-Chain: root=T001,head=sha256:...,version=1`。它不是 W3C 标准。接收端仍要从可信存储解析归属、加载版本并验签。

## Phase 8 · 受理与派发

AgentTraceContext.from(start) 绑定任务、ROOT、开始事件、attemptId、委托、授权及版本、角色、事件摘要。后者含动作、工具和参数摘要。ToolScope 对照授权中的主体集合及固定字段。claimTool 消耗当前 writer 的一次性资格。日历同名不能取代上下文。编排线程按提交顺序采集，显式重试开启新尝试。[ADR 0023](../adr/0023-query-boundary.md)

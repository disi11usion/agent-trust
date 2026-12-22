# 24 · 为什么被拒绝的调用也需要可信证据

用户说「比较三家商户，仅查询同款机械键盘价格」。PaymentAgent 尝试 PAY。如果只看订单和付款表，安静地结束查询与平台拦截了越权尝试看起来完全一样。两者对责任定位的意义不同。

## 从受理位置开始

```mermaid
sequenceDiagram
    participant W as 确认事务
    participant R as EvidenceRecorder
    participant J as CallJournal
    participant P as PostgreSQL
    W->>P: 锁定已提交的任务
    W->>R: 使用当前授权尝试 PAY
    R->>J: 提交已签拒绝观察
    J->>P: 独立连接写入并提交
    P-->>J: 已提交
    J-->>R: 完成
    R-->>W: Denied
    W->>P: 回滚或仅提交合法查询
```

1. 在 [EvidenceRecorder.admit](../../backend/src/main/java/com/agenttrust/evidence/EvidenceRecorder.java) 打断点。当前 caller 必须是 writer 认识的事件，且与授权一致。先核角色，再看动作是否在授权、规划豁免或仅提议范围内。PAY 不属于后两种。此时尚无 DELEGATE、ACCEPT 和 CallStart。
2. EvidenceChain.reject 把已知父事件交给 RejectedAttempt.sign。未知父事件留空。请求通过 Canonical.hash 规范编码，只存摘要。平台把根历史、领域、任务、尝试、授权摘要、角色、阶段、原因、时间一起签名。
3. [CallJournal.record](../../backend/src/main/java/com/agenttrust/evidence/CallJournal.java) 使用以下分支。

```java
if (TransactionSynchronizationManager.hasResource(new PendingRoot(rejection.rootEventId()))) {
    local.append(rejection);
    return;
}
transaction.executeWithoutResult(_ -> independent.append(rejection));
```

PostgreSQL 不允许另一事务看到尚未提交的授权。外层已对 tasks 行执行 FOR UPDATE，独立事务再以外键检查同一任务行，可能要等外层结束，而外层还在等独立写入。V11 仅引用已提交 ROOT 的组合键。短事务从专用的两连接池取连接，有五秒超时。若连 ROOT 都在同一事务中创建，拒绝只能随 ROOT 提交或消失。写失败时抛 AuditFailure 并停止调用。

## 两次复验

在项目根执行以下命令。数据库脚本初始化本地环境，测试连接 agent_trust_test。

```sh
./scripts/local-db.sh start
(cd backend && ./mvnw -Dtest=RejectionIntegrationTest,CallJournalIntegrationTest test)
```

先看 rollbackPreservesOnlyTheObservation。原始提交已落库，确认回滚后 execution_events 只有 ROOT，rejected_attempts 留一行，主链中确认、委托和受理均不存在。授权和父事件显示 UNKNOWN。再看 queryResultAndRejectionCanCoexist。工作台选「仅查询和比价」→「尝试越权付款」→「确认授权并运行」。业务层只捕获预期越权，合法查询提交，两个上游状态均可核实，订单和付款仍为零。

用原浏览器任务 ID 请求 GET /api/tasks/{id}/rejected-attempts。CallHistory.rejections 先查持有者，在只读可重复读快照里核验主图和根，再验每行独立签名，按父 ID 和授权 ID 比对摘要。直接查看数据库只能说明行存在。只读 SQL 可在测试库执行。

```sql
SELECT task_id, attempt_id, action, reason_code, authorization_version
FROM rejected_attempts ORDER BY occurred_at DESC LIMIT 5;
```

## 面试追问

**为什么不用 FAILURE？** 它要求存在受理或重试父事件，补造会改变调用历史与恢复条件。查询提议下单是另一条路径，允许进入网关并产生 DENY。

**签名能证明什么？** 在信任平台密钥与采集代码的前提下，能核实平台记录的尝试及原因。不能从摘要还原回滚原文，也不能证明整个表未被删行。下一步可独立维护拒绝观察的完整性下界。当前锚点只保护主历史。

# 进程消失后，付款发生了吗？

在项目根目录按[测试策略](../testing/TEST_STRATEGY.md#recovery-19)单独运行六项实验。先只看 `BEFORE_COMMIT` 和 `AFTER_COMMIT`。两次调用都没有把回执交给调用者，重试时为什么一次是 `replay=false`，另一次是 `true`？

## 先看写入

跟进 [CriticalGateway.rule](../../backend/src/main/java/com/agenttrust/gateway/CriticalGateway.java)。它先记录裁决，再由领域执行器写入付款，最后写入签名结果并更新任务状态。这里的 `executor.commit` 是领域方法，数据库事务要等到 [TaskWorkflow.execute](../../backend/src/main/java/com/agenttrust/workflow/TaskWorkflow.java) 的事务拦截器提交。

[CrashPoint](../../backend/src/test/java/com/agenttrust/recovery/CrashPoint.java) 在提交前从当前事务读取付款行，核对它与签名结果中的回执一致。此时进程退出，另一个连接只能读到原有订单和待执行的付款申请。提交后回调再退出，同一申请已能查到一笔付款。

## 再看重建

[RecoveryInspection](../../backend/src/test/java/com/agenttrust/recovery/RecoveryInspection.java) 在独立只读进程对照三个值。

|检查项|提交前退出|提交后退出|
|---|---|---|
|历史判断 historicalAssessment|ALLOW|ALLOW|
|原裁决 recordedDecisionStatus|ABSENT|VERIFIED|
|执行核对 execution.status|PROPOSED|COMMITTED|

按同一事件 ID 重试，前者仍需经过网关复核，后者由 [CriticalGateway.replay](../../backend/src/main/java/com/agenttrust/gateway/CriticalGateway.java) 核对原回执并返回。两者最终都只有一笔模拟付款。重试前后付款申请的报告相等，后续的执行状态单独展示。

## 反推采集缺口

把退出点依次提前到两份报价返回、工具线程内部、授权记录写入。三次恢复后的事件序列都只有 ROOT。实验知道在哪里终止，因为父进程检查了退出码。仅凭 PostgreSQL 里的这条 ROOT，审计者无法判断是否调用过工具，也不能补签失败或归责给某个智能体。这是下一步设计持久化调用开始记录的依据。

# 为什么有三条开始记录，却只有一个主链事件？

在项目根目录执行以下命令，先看输出中的 `RECOVERY-20`，再对比 `RECOVERY-19`。

```sh
./scripts/local-db.sh start
(cd backend && ./mvnw -Dtest=CrashRecoveryTest,CallJournalIntegrationTest test)
```

## 读一次查询中断

1. [EvidenceRecorder](../../backend/src/main/java/com/agenttrust/evidence/EvidenceRecorder.java) 在 ACCEPT 时创建角色与动作对应的调用键，RETRY 沿用原键。主链事件正常签名后，[CallStart](../../backend/src/main/java/com/agenttrust/evidence/CallStart.java) 以另一签名域记录受理事实。
2. [CallJournal](../../backend/src/main/java/com/agenttrust/evidence/CallJournal.java) 用单独的连接提交开始记录。规划器和商户 A、B 在查询线程启动前都已受理。模拟工具内部终止 JVM，确认事务失去连接，主链回退到已提交的 ROOT。三个开始事实仍在。
3. [CallHistory](../../backend/src/main/java/com/agenttrust/trace/CallHistory.java) 只读核验根、主链和开始签名。找不到相应尝试的已提交终结事件时，返回 INCOMPLETE。即使实验进程知道规划已经结束，读者也没有已提交的规划结果可以引用。
4. 将退出点换成 QUOTES_RETURNED。数据库中三条开始记录仍然没有终结证据。仅凭这些记录，无法区分工具尚未执行、正在运行、已返回后事务回滚。也不能给智能体补记一次失败。

## 自测

- 为什么不能把 call_key 当作完成条件？查看 [连续两轮回滚用例](../../backend/src/test/java/com/agenttrust/recovery/CallJournalIntegrationTest.java)。第三轮成功后产生 6 组逻辑调用、18 次尝试，前两轮共 12 次仍未完成。按逻辑键匹配会错误地关闭旧尝试。
- 为什么付款智能体的调用已完成，却仍没有付款？智能体的输出是 EXEC_REQ。执行要另外查看 TraceService.review 的 execution、原裁决以及台账。提交前退出的实验中付款调用完成，申请仍为 PROPOSED。
- 怎样观察活跃事务？运行 externalReaderSeesOnlyAcceptedCallsWhileTheTaskIsLocked。两个日历回调等待期间，读者看到两条未完成受理和一条 ROOT。放行回调后，同一任务的四个智能体调用均完成。

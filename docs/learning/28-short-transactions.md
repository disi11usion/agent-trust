# 28 · 搜索还没结束，撤销为什么能先提交

先看一笔两商户采购。旧流程在同一事务内锁任务、搜索和下单。即使两个工具都用虚拟线程，等待它们的编排线程仍拿着连接。主池只有十条连接时，后面的读取也得排队。

## 在三个位置观察

1. 在 SearchRound.publish 后等到工具入口。此时 ROOT、授权、规划和两组委托与受理共九个事件已提交，任务为 AUTHORIZED。独立的 CallStart 有三条，规划完成，两个搜索还没有终态。用 SlowSearchTest 对照 pg_stat_activity、pg_locks、连接池计数和 FOR UPDATE NOWAIT。只观察工具线程的事务标记无法证明编排线程释放了连接。
2. 在 PurchaseConfirmation.advance 看第二次加锁。先验证已签认领和数据库历史，再对照派工和授权。撤销先提交时，等待中的尝试已经取消，只能记录迟到摘要。下单先提交时，网关保留订单，原付款申请会因 REVOKED 被拒绝。RevocationRaceTest 用独立阻塞者让两种顺序都出现。
3. 在 LeaseTest.unknownTwiceStops 看连续中断。每次接管都先为上一轮写 FAILURE。第一次用新 attemptId 重试，第二次结束为 FAILED。查看 calls 中的 toolStatus 和 terminalKind，区分没有终态、明确记录结果未知和重试成功。旧执行者即使拿着正确报价，也不能再提交。

从项目根启动本地 PostgreSQL 后执行下列命令。只使用测试库。跨进程测试会强制结束专用测试 JVM。

```sh
(cd backend && ./mvnw -Dtest=SlowSearchTest,RevocationRaceTest,LeaseTest,CrashRecoveryTest,SearchLoadTest test)
```

思考一个反例。若在更新派工为 COMPLETED 后单独提交，进程在下一轮派工前退出，任务就会处于 AUTHORIZED 却没有等待项。实现把这两步放入同一事务，最终一轮连同裁决、台账和完成签名一起提交。独立开始日志仍可能多于已提交受理，不能用它单独发起行动。参见 [ADR 0028](../adr/0028-short-transactions.md)。

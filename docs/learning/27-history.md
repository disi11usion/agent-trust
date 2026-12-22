# 复验历史与观察并发

## 已提交结果重放

先读 RuleReplayTest。把新规则固定为 NEW_RULE 后，报告可以拒绝，原回执仍应相同。再删除付款行，两个重放入口都应返回 409。FrozenEvidenceTest 在回滚事务中载入旧行，用公钥和全量验签对照，避免新采集器和新读取器犯同一种错。

## POLICY-39 · 规则版本与裁决明细

对照 PolicyUpgradeTest 的两个进程，分别找出已签 ALLOW、重算 DENY 与实际 COMMITTED 的来源。再跑 PolicyIntegrityTest，直接改 JSONB 内一个字段，观察图仍可信，但明细变成 MISMATCH。若改 ROOT，整个证明失效。

## RECON-40 · 外部输入正向溯源

在工作台选择同价比价与外部文本，打开外部输入，查询来源，分别跳到下单和付款。对照两份 riskSignals。切换无关旁支时关联数为零，外部收款方案例只在付款申请中出现 payee 违规。接触不能证明选择由文本导致。

## 本地慢速搜索与并发撤销

运行 SlowSearchTest，按 attemptId 将 TIMEOUT 与 RETRY_OF 两端对齐。旧工具线程仍存活时先读三份报价和订单，再允许它返回低价，对照两次证据、调用和台账。DIST-42 后用 pg_stat_activity、pg_locks 和 NOWAIT 检查等待期间是否占锁，再用 RevocationRaceTest 的 pg_blocking_pids 观察两种提交顺序。见[短事务实验](28-short-transactions.md)。

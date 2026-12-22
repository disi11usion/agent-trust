# 复验历史与观察并发

## 已提交结果重放

先读 RuleReplayTest。把新规则固定为 NEW_RULE 后，报告可以拒绝，原回执仍应相同。再删除付款行，两个重放入口都应返回 409。FrozenEvidenceTest 在回滚事务中载入旧行，用公钥和全量验签对照，避免新采集器和新读取器犯同一种错。

## POLICY-39 · 规则版本与裁决明细

对照 PolicyUpgradeTest 的两个进程，分别找出已签 ALLOW、重算 DENY 与实际 COMMITTED 的来源。再跑 PolicyIntegrityTest，直接改 JSONB 内一个字段，观察图仍可信，但明细变成 MISMATCH。若改 ROOT，整个证明失效。

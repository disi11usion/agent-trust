# 36 · 从一笔预订回溯到日程

从根目录运行 `python3 -B scripts/scheduling-test.py`，构建前提见[验收记录](../testing/TEST_STRATEGY.md#evid-59)。脚本会使用测试库的临时 schema、独立密钥和真实台账。

## 为什么是 12 点

模拟日程中，ann 在 09:00 到 10:00 有安排，bob 忙到 11:00，cai 在 11:00 到 12:00 有安排。09:00 至 18:00 的窗口内，最早能让三人同时参会的半小时从 12:00 开始。

1. 在 [meeting.rs](../../mock-agents/orchestrator/src/meeting.rs) 中找到并行查询。授权顺序决定传参顺序，网络到达顺序不改变人员集合。
2. 在 [MeetingEvidence](../../backend/src/main/java/com/agenttrust/remote/MeetingEvidence.java) 中沿登记、结果、决策输入边追踪日程。角色签名表明谁声明了忙时。平台还要独立重算参会人、空闲时段和时间长度。
3. 在 [SchedulingInputs](../../backend/src/main/java/com/agenttrust/scheduling/SchedulingInputs.java) 中查看所有返回与被采用的返回之间的差集。OMIT_LAST_ATTENDEE 仍查过 cai，却没有把这份日程交给排期角色。声明 COMPLETED 的任务仍会被拒绝。
4. 对照 [预订台账](../../mock-agents/merchant/src/settlement/ledger.rs) 与 [平台收据](../../backend/src/main/java/com/agenttrust/remote/SettlementService.java)。一份 TRUSTED 结论有效期很短。只有实际同步台账并上报的签名回执才能让报告显示已执行。

再运行 `python3 -B scripts/history-test.py`。历史预订从原表读取，任务不能重新确认。对比图和报告时，旧事件与签名都应保持原样。

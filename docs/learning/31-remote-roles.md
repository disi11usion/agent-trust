# 31 · 智能体只能提议，平台何时执行

先按[运行指南](../../mock-agents/README.md)构建，再运行 `python3 -B scripts/roles-test.py`。脚本使用独立测试 schema 和临时密钥，只停止自己创建的进程。

1. 阅读 ProcurementRoles.compare。把候选编号与 quoteIds、DECISION 边及被选中的 DATA 边对齐。尝试未知编号时，签名可验证但编号不属于候选集，所以只产生 UNKNOWN_QUOTE。错选高价时编号有效，网关仍会根据完整报价集合拒绝。
2. 跟踪 PaymentProposal.order。订单被允许后才有可以用于付款的订单编号。此时先提交订单与付款派工，事务外等待角色返回。停止 PaymentAgent，查询原下单报告和实际台账。应看到一笔有裁决的订单、零付款，重放不再创建订单。
3. 阅读 MeetingConfirmation 与 MeetingRound。先提交所有日历受理，再按人员并发查询。用 MeetingRoundTest 验证等待期间连接已归还。用 OMIT_LAST_ATTENDEE 对比实际收到的日历与交给排期角色的集合，观察网关为何能定位遗漏。
4. 停止全部角色，在仅有公钥的 JVM 打开原报告。将临时库中比价或日历的原始签名信封末尾追加空格，即使 JSON 含义没变，缓存预热后的复验也会失败。脚本不会更改冻结证据。

本轮的关键区别是受理、提议、裁决和执行结果由不同事实证明。检查副作用时要同时核对订单、付款或预订行与对应的签名裁决，不能只看确认接口返回成功。

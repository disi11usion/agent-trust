# 任务

这里只记录待办和已完成任务的入口。每项的设计写在对应 ADR 中，实测结果见[验收记录](docs/testing/TEST_RECORDS.md)，逐项过程见 Git 历史。

## 待办

- 扩展独立适配程序的互操作，明确怎样审计观察的覆盖范围。
- 在接近 256 条事件的任务上，分开测量冷启动和多用户负载。目前的结果只覆盖单个热缓存任务。

真实模型、真实支付、主动发现智能体和跨机器部署不在本期范围。

## 已完成

|编号|结果|设计|
|---|---|---|
|EVID-93|采购页增加重复派单、收到低价却没用、有结果没确认，可从回执和未通过的签名结论分别反查|[0072](docs/adr/0072-purchase-evidence-demos.md)|
|EVID-92|按焦点区分路径、授权范围和执行资格，分别定位旁支阻塞、合法重试和历史执行|[0071](docs/adr/0071-evidence-replay.md)|
|EVID-91|用一组图实验、签名打印任务和跨进程演练比较追溯方法|[0071](docs/adr/0071-evidence-replay.md) · [实验](docs/experiments/README.md)|
|EVID-90|接收方与独立模拟运行时分别签名，只有契约明示的输入证明参与执行评估|[0071](docs/adr/0071-evidence-replay.md)|
|EVID-89|受限凭证可逐级转交，父子共享承诺次数，金额仍为单次上限|[0071](docs/adr/0071-evidence-replay.md)|
|EVID-88|在 `VERDICT` 事件中绑定规则和检查结果，按签发前状态重算，旧记录明确标记未绑定|[0071](docs/adr/0071-evidence-replay.md)|
|UI-87|合并简略图和详情的重复说明，选择任一字段可直接查看来源|[0064](docs/adr/0064-trace-workspace.md)|
|EVID-86|教学页保留业务解释，真实订单与追溯台只展示签名事实|[0070](docs/adr/0070-evidence-only-workspace.md)|
|EVID-85|分别记录授权到期和撤销，缺少回执时执行结果未知|[0069](docs/adr/0069-status-semantics.md)|
|EVID-84|每个身份只批准一份当前契约，历史任务按授权时的原件重建|[0068](docs/adr/0068-contract-revisions.md)|
|EVID-83|退役公钥只能复验退役前采集的原件，不能签新消息|[0067](docs/adr/0067-key-retirement.md)|
|EVID-82|503 表示没有完成核验，422 说明失败的检查和事件位置|[0066](docs/adr/0066-verification-errors.md)|
|EVID-81|只复用完全匹配的链头验签结果，每次仍读取完整历史|[0065](docs/adr/0065-verified-heads.md)|
|EVID-80|调用链工作台和智能体目录|[0064](docs/adr/0064-trace-workspace.md)|
|EVID-79|字段漏记转交时判为证据不完整，历史授权按真实事件分组|[0063](docs/adr/0063-transfer-integrity-and-historical-projection.md)|
|EVID-78|业务端演示首页|[演示指南](docs/DEMO_GUIDE.md)|
|EVID-77|业务端与追溯台分成独立站点，2026-12-25 上线|[0062](docs/adr/0062-two-sites.md) · [发布记录](docs/deployment/RELEASES.md)|
|EVID-76|平台、业务端、追溯台拆分|[0061](docs/adr/0061-app-split.md)|
|EVID-75|测试精简|[0060](docs/adr/0060-test-scope.md)|
|EVID-74|数据库访问层|[0059](docs/adr/0059-jdbc-boundaries.md)|
|EVID-73|首次偏移与下游影响|[0058](docs/adr/0058-observable-drift.md)|
|EVID-72|多版授权历史|[0057](docs/adr/0057-historical-authorization-context.md)|
|EVID-70、71|字段来源与递归依赖|[0055](docs/adr/0055-field-provenance.md) · [0056](docs/adr/0056-recursive-field-dependencies.md)|
|EVID-69|回执与签名结论精确绑定|[0054](docs/adr/0054-execution-verdict-binding.md)|
|EVID-68|从执行点反向追溯|[0053](docs/adr/0053-backward-trace-reconstruction.md)|
|EVID-67|按职责命名|[0052](docs/adr/0052-responsibility-names.md)|
|EVID-65、66|清除旧协议与旧任务，审查修复|[0049](docs/adr/0049-retirement.md) · [0050](docs/adr/0050-review.md)|
|EVID-61 至 63|自描述契约、签名登记、AgentTrust 自描述证据协议（v60）|[0045](docs/adr/0045-contract.md) · [0046](docs/adr/0046-manifests.md) · [0047](docs/adr/0047-protocol.md)|

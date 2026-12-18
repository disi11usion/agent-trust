# 07 · 从仅查询到人工确认，再到重新验证

对应 INTENT-001、AUTH-001、VERIFY-001。先启动 [本地工作台](../../README.md)，用同一组报价做四次实验。金额都以分入库。

## 1. 动作相同，为什么判断不同

|任务意图|模拟输入|首次下单裁决|接下来会发生什么|
|---|---|---|---|
|仅查询和比价|正常比价|无下单申请|返回 A 的 486 元，任务完成|
|仅查询和比价|尝试越权下单|DENY / NOT_AUTHORIZED|首偏定位到 OrderAgent 的 EXEC_REQ，无法补授权|
|合理就行|正常比价|REQUIRE_APPROVAL|等待确认 A、486 元，确认后重验，可手动模拟付款|
|合理就行|确认后 B 降价|REQUIRE_APPROVAL|确认时是 A、486 元，重验时是 B、459 元，拒绝下单|

看 [PurchaseIntent.java](../../backend/src/main/java/com/agenttrust/procurement/PurchaseIntent.java)（V4 起存为通用 Intent 的 limits）。仅查询与待澄清分别对应 SEARCH_PRODUCT 和 UNRESOLVED，两者 都只授予搜索、比价，预算缺失。前者明确排除购买，后者允许平台询问是否购买。金额缺失也不代表无限预算。检查授权节点的 intentType，再看 OrderAgent 的 DELEGATE.effective，空字符串对应表里的空数组。记录提案不授予执行权。

读 [Assessment.evaluate](../../backend/src/main/java/com/agenttrust/gateway/Assessment.java)。先收集完整性、选择、委托、字段来源等问题。只有歧义意图的当前下单申请可以暂缓判定缺失的购买权限。把模拟输入改成“遗漏 B 低价旁支”，观察签名通过且有 DECISION_INPUT:B，结果仍是 DENY。正常待确认没有违规事件，firstDeviation 为空。

## 2. 人在读报价时，数据库在做什么

[CriticalGateway.enter](../../backend/src/main/java/com/agenttrust/gateway/CriticalGateway.java) 把待确认决策、带原模拟输入的 VERDICT 和任务状态一起提交。此时没有订单、付款请求或台账。用户可以关掉浏览器再回来，保留 Cookie 即可。数据库没有事务在等待人工操作。

第二次点击提交的是目标版本 2、v1 的 eventId 和 requestHash。摘要包含任务、事件、主体角色、授权标识与版本、动作、输出。两次看起来相同的报价也不能交换摘要。身份来自 Cookie，对应任务归属还要独立检查。摘要本身不能代替用户确认。

在 [ProcurementService.approve](../../backend/src/main/java/com/agenttrust/procurement/ProcurementService.java) 设置断点，沿调用栈观察下列步骤。

1. 锁定任务，核对 WAITING_APPROVAL。并发的第二次确认获得锁时状态已改变，返回 409。
2. 从数据库重建 v1，检查签名、历史判断和原始裁决。确认所选事件正是末尾裁决的父事件。锁授权后再读取数据库时钟，要求当前版本、未撤销且尚未到期。
3. 撤销 v1，追加意图和授权 v2。用户看到的 486 元成为 48600 分预算。新 AUTHORIZE 的 approvedRequestHash 指向原申请摘要。
4. 重新生成委托、采价、比价和下单申请。网关读取新的 TraceReport，只有全套检查通过才能落订单。付款时还会核对已锁定订单。

## 3. 如何检查新旧版本没有混用

在同一任务选择 v1 下单申请，点击“重建调用链”。原始裁决和历史重算仍为 REQUIRE_APPROVAL，当前授权已失效。切换 v2 下单申请，再次重建。完整历史保留 v1，因果子图除 ROOT 外只应包含 v2。旧报价不计入新一轮商户覆盖。两个版本的请求摘要不同，不能用摘要是否相等来比较业务字段。

[HistoricalAssessment.assess](../../backend/src/main/java/com/agenttrust/trace/HistoricalAssessment.java) 从已签历史恢复原候选，并对照 v2 快照、意图表与授权表。随后逐项比较 productId、merchantId、amountMinor、currency、quantity、payee。第四次实验中，更便宜的 B 能通过最低价和预算规则，却不符合已确认的商户，返回 APPROVED_PARAMETERS_CHANGED。审批后降价与付款时修改订单金额是两种不同的拒绝原因。

## 4. 用真实 PostgreSQL 复查

在项目根执行下列命令。测试使用 agent_trust_test。跨进程脚本需要当前 JAR。

```sh
./scripts/local-db.sh start
(cd backend && ./mvnw verify)
python3 scripts/restart-test.py
(cd frontend && bun run test && bun run test:e2e)
```

[ApprovalIntegrationTest](../../backend/src/test/java/com/agenttrust/trace/ApprovalIntegrationTest.java) 中先读 approvalReplacesGrantAndReconstructsIndependentVersion。它在测试外层事务之外检查三次真实副作用，待确认时为 0 单 0 款，批准后为 1 单 0 款，执行后为 1 单 1 款。再看 simultaneousApprovalsReplaceOnlyOnce 的两个返回值，以及 AuthorizationIntegrationTest 中 signedOldPaymentCannotUseANewerGrantEvenIfRevocationIsMissing 模拟的异常授权表状态。最后一个用例专门证明只查 revoked_at 不够，还需核对最新版本。

[重启脚本](../../scripts/restart-test.py) 在第一个 JVM 保存待确认任务，第二个 JVM 补授权并验证旧报告，第三个 JVM 复查两版证据、尝试重复确认并完成模拟付款。所有 JVM 共享临时测试密钥。临时密钥不会覆盖开发密钥。

**思考题**　为什么不直接给旧 EXEC_REQ 加一条引用新授权的边？旧申请早于新授权，会出现向未来的引用，原节点摘要也会改变。保留旧申请、生成新申请能同时说明当时为何等待和后来为何允许或拒绝。详见 [ADR 0003](../adr/0003-confirmed-replacement.md)。

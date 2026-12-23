# 领域插件 ActionDomain

> 历史记录。版本 60 已取代本文中的旧协议、业务裁决、历史兼容和启动要求。请按[当前说明](../SELF_DESCRIPTION.md)操作。旧命令与旧实测仅供对照。

平台负责采集、签名、验签、重建和签发结论。一次重建出的调用链有什么业务含义，由领域插件说明。目前有两个实现：

- [ProcurementDomain](../../backend/src/main/java/com/agenttrust/procurement/ProcurementDomain.java)（`procurement-v1`）：比价、下单、付款，工作台演示的就是它。
- [SchedulingDomain](../../backend/src/main/java/com/agenttrust/scheduling/SchedulingDomain.java)（`scheduling-v1`）：查询每位参会人的日程，选最早的共同空闲时段并预订。它没有金额、没有后续请求、也没有补充确认，用来证明抽象不依赖采购。工作台可在新建任务时选择它。

## 按任务选择领域

任务创建时在 tasks.domain_id 记录领域标识。[DomainRegistry](../../backend/src/main/java/com/agenttrust/domain/DomainRegistry.java) 收集所有 ActionDomain Bean，按标识查找。验签、重建、评估、执行核对和网关都按任务取领域，不再假设全局只有一个。

领域标识签入每个检查点。EvidenceVerifier 按任务行上的标识验签，所以一条 `scheduling-v1` 证据拿 `procurement-v1` 去验会失败，改 tasks.domain_id 也不能把证据挪到另一套规则下。采购保持 `procurement-v1`，重构前的签名不受影响。

## 接口

[ActionDomain](../../backend/src/main/java/com/agenttrust/domain/ActionDomain.java) 的方法分三组。

|方法|用在哪里|采购|会议排期|
|---|---|---|---|
|reviewRules(root)|external 复验，旧任务仍按原版本解释|procurement-rules-6|scheduling-rules-3|
|recordedIntent(authorization)|按签名授权的既有字段映射核对存储，重放不再重新解析原文|类别、币种、数量、预算与意图类型|参会人、时长与时间窗|
|intent(request)|提交时解析原文，确认和重建时再解析比对|模板匹配出商户、预算|模板匹配出参会人、时长|
|approvedIntent(request, candidate)|REQUIRE_APPROVAL 之后的替换授权|"合理就行"下单后以到手价为预算|不支持，返回空|
|authorizationScope(...)|AUTHORIZE 签入的快照，重建时重算比对|与 V1～V3 逐字段一致|平台字段加 limits|
|evidenceProfile()|签名域标识、免授权动作|PLAN 免授权，CREATE_ORDER 可先提议|无|
|sideEffectActions()|评估时哪些申请必须过网关|CREATE_ORDER、PAY|BOOK_MEETING|
|roleAction(agentId)|核对委托|PlannerAgent→PLAN 等|CalendarAgent-*→LOOKUP 等|
|requestFields()|审批后复核、报告预览|productId、merchantId、amountMinor 等 6 项|attendees、durationMinutes、start、end|
|checkEvidence(...)|重建时的领域完整性|报价来源、遗漏报价、非最低价|日程来源、遗漏参会人、时段冲突、非最早|
|lineage(...)|字段来源|金额 = 价格 + 运费 − 优惠|start 须在所有输入中空闲，end = start + 时长|
|checkRequest(...)|逐个因果申请的策略|商品、币种、数量、收款方、预算|参会人、时长、时间窗|
|approvalReason(...)|合法但需确认|无预算的下单|无|
|ledger(taskId)|ExecutionCheck 只读对账|订单与模拟付款逐条配对|预订行配对|

## 执行路径

[ConclusionIssuer](../../backend/src/main/java/com/agenttrust/remote/ConclusionIssuer.java) 复用领域重建和评估。采购申请映射到 Merchant 的 EXEC_ORDER 或 EXEC_PAY，预订申请映射到 Calendar 的 EXEC_BOOK。执行方自行决定是否写入独立文件。[SettlementProofs](../../backend/src/main/java/com/agenttrust/remote/SettlementProofs.java) 在只读核验时重新打开原始签名消息。

## 领域证据与对账

[ADR 0009](../adr/0009-causal-evidence.md) 约定了解释输入和返回值的规则。通用图检查角色、动作、委托、尝试的连续性，具体角色权限在 Assessment 中按领域检查。领域还需从授权枚举必要输入，核对被采用的集合以及遗漏的旁支。

- 采购沿激活计划核对 quoteIds、选中报价和各商户原价。存在两份同一商户的已采用报价时报告 DUPLICATE_QUOTE。失败后重试得到一份有效报价仍然合法。
- 排期从预订委托的真实调用者找到 SCHEDULE RETURN，要求 DATA 唯一指向调用父决策。lookupIds 按含重复次数的集合比对，每份 Calendar RETURN 必须取自自身父 INGEST。业务无解时签发引用日程返回的 FAILURE。领域检查可收到失败目标，不能假定必有执行命令。
- DomainRegistry.reconcile 核对历史业务表，外部任务不应出现任何本地业务行。新领域需给独立角色和执行方分配身份，明确授权字段、登记输入、结果投影、执行绑定及旧版兼容。见 [ADR 0042](../adr/0042-external-scheduling.md)。

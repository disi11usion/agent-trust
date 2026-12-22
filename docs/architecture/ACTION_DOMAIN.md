# 领域插件 ActionDomain

核心只负责采集、签名、验签、重建和网关裁决，不认识"商品""会议""付款"。一次重建出的调用链有什么业务含义，由领域插件说明。目前有两个实现：

- [ProcurementDomain](../../backend/src/main/java/com/agenttrust/procurement/ProcurementDomain.java)（`procurement-v1`）：比价、下单、付款，工作台演示的就是它。
- [SchedulingDomain](../../backend/src/main/java/com/agenttrust/scheduling/SchedulingDomain.java)（`scheduling-v1`）：查询每位参会人的日程，选最早的共同空闲时段并预订。它没有金额、没有后续请求、也没有补充确认，用来证明抽象不依赖采购。工作台可在新建任务时选择它。

## 按任务选择领域

任务创建时在 tasks.domain_id 记录领域标识。[DomainRegistry](../../backend/src/main/java/com/agenttrust/domain/DomainRegistry.java) 收集所有 ActionDomain Bean，按标识查找。验签、重建、评估、执行核对和网关都按任务取领域，不再假设全局只有一个。

领域标识签入每个检查点。EvidenceVerifier 按任务行上的标识验签，所以一条 `scheduling-v1` 证据拿 `procurement-v1` 去验会失败，改 tasks.domain_id 也不能把证据挪到另一套规则下。采购保持 `procurement-v1`，重构前的签名不受影响。

## 接口

[ActionDomain](../../backend/src/main/java/com/agenttrust/domain/ActionDomain.java) 的方法分三组。

|方法|用在哪里|采购|会议排期|
|---|---|---|---|
|rulesVersion()|新 ROOT 签入服务端规则版本|procurement-rules-2|scheduling-rules-1|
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
|executor()|网关放行后写副作用|见下|见下|
|ledger(taskId)|ExecutionCheck 只读对账|订单与模拟付款逐条配对|预订行配对|

## 执行路径

[CriticalGateway](../../backend/src/main/java/com/agenttrust/gateway/CriticalGateway.java) 负责与业务无关的部分：从签名证据重建请求、评估、过期与撤销、授权锁、写裁决和签名 VERDICT、事务内状态迁移和已完成请求的重放。真正写什么交给领域的 [Executor](../../backend/src/main/java/com/agenttrust/gateway/Executor.java)：

|方法|采购|会议排期|
|---|---|---|
|stage(action)|CREATE_ORDER 为 INLINE，PAY 为 FOLLOW_UP|BOOK_MEETING 为 INLINE|
|precondition(request)|PAY 的锁定订单仍须与请求一致，否则 LOCK_MISMATCH|无|
|commit(...)|写订单或模拟付款|写预订|
|resourceField(action)|orderId / receipt|bookingId|
|next(...)|下单后提议付款|无，任务直接完成|

INLINE 请求在确认流程内提议并立即裁决；FOLLOW_UP 请求留给用户触发（`/api/events/{id}/execute`），提交后任务完成，重复触发从台账重放。通用步骤（提交、首次确认、执行、撤销）在 [TaskWorkflow](../../backend/src/main/java/com/agenttrust/workflow/TaskWorkflow.java)，领域服务只负责在确认与网关之间运行自己的 Agent。

## 领域证据与对账

[ADR 0009](../adr/0009-causal-evidence.md) 约定了解释输入和返回值的规则。通用图检查角色、动作、委托、尝试的连续性，具体角色权限在 Assessment 中按领域检查。领域还需从授权枚举必要输入，核对被采用的集合以及遗漏的旁支。

- 采购沿激活计划核对 quoteIds、选中报价和各商户原价。存在两份同一商户的已采用报价时报告 DUPLICATE_QUOTE。失败后重试得到一份有效报价仍然合法。
- 排期从预订委托的真实调用者找到 SCHEDULE RETURN，要求 DATA 唯一指向调用父决策。lookupIds 按含重复次数的集合比对，每份 Calendar RETURN 必须取自自身父 INGEST。业务无解时签发引用日程返回的 FAILURE。领域检查可收到失败目标，不能假定必有执行命令。
- DomainRegistry.reconcile 对当前领域调用 Ledger.confirm，其他已注册领域的同任务行全部按未配对处理。对账对象只在一次检查中消费。两个执行阶段放行前都要求请求仍处于 PROPOSED，已完成的付款重放要求 COMMITTED。当前实现增加了按任务读取其他台账的成本。

## 新增一个领域

1. 实现 ActionDomain 并注册为 Spring Bean，选一个永不更改的领域标识。同一台账只注册一次。业务规则单独维护 rulesVersion，共享图、授权或重建规则升级时同步评估所有领域。
2. 写一个追加迁移：为该标识加按领域生效的 CHECK（参照 V5），以及自己的台账表，台账用外键绑定 `policy_decisions(task_id, id, action, decision)`。
3. 用 runtime 包的 TracedInvocations 记录并行工具调用，参照 ProcurementAgents、SchedulingAgents。
4. 写一个领域服务并实现 [DomainService](../../backend/src/main/java/com/agenttrust/workflow/DomainService.java)：`workflow.confirm` → 运行 Agent → `gateway.enter`。TaskController 按任务的 domain_id 把 confirm / approve 路由到它，`POST /api/tasks` 用请求体里的 `domain` 选择领域（缺省为采购）。
5. 工作台：表单位于 `features/setup/Setup.tsx`，请求模板和场景说明分别在同目录的 `draft.ts` 和 `Authorization.tsx`。字段名和角色短名见 `features/trace/fieldNames.ts` 和 `Canvas.tsx`。

已知限制：Outcome 的 `paymentRequestId`、`receipt` 字段名沿用采购命名，实际含义是"后续请求"和"台账资源"；历史列表的"已付款"标记仍直接查 mock_payments；工作台里各领域的表单和文案是硬编码的。

# 领域插件 ActionDomain

核心只负责采集、签名、验签、重建和网关裁决，不认识"商品""商户""付款"。一次重建出的调用链有什么业务含义，由领域插件说明。采购是第一个实现，见 [ProcurementDomain](../../backend/src/main/java/com/agenttrust/procurement/ProcurementDomain.java)。

## 接口

[ActionDomain](../../backend/src/main/java/com/agenttrust/domain/ActionDomain.java) 的每个方法对应核心里原先写死采购逻辑的一处。

| 方法 | 用在哪里 | 采购的实现 |
|---|---|---|
| evidenceProfile() | 签名检查点中的域标识；哪些动作无需授权即可受理 | 标识 procurement-v1；PLAN 不需授权；CREATE_ORDER 可先提议、再由网关裁决 |
| sideEffectActions() | 评估时判断哪些执行申请需要授权 | CREATE_ORDER、PAY |
| roleAction(agentId) | 评估时核对委托：角色只能拿到自己的动作 | PlannerAgent 对 PLAN，SearchAgent-X 对 SEARCH，依此类推 |
| requestFields() | 审批后复核：已批准的申请字段不能变 | productId、merchantId、amountMinor、currency、quantity、payee |
| checkEvidence(...) | 重建时的领域完整性规则 | 报价来源、有效计划、比价输入、遗漏报价、非最低价 |
| lineage(...) | 重建时恢复字段来源 | 复制字段、金额 = 价格 + 运费 − 优惠、外部收款方来源 |
| checkRequest(...) | 评估每个因果链上的执行申请 | 商品、币种、数量与授权一致；收款方等于商户；金额不超预算 |
| approvalReason(...) | 合法但仍需用户确认的申请 | "合理就行"类请求的下单需要确认 |
| ledger(taskId) | 只读核对副作用台账，供 ExecutionCheck 判断是否已提交 | 订单表与模拟付款表逐条配对 |

## 兼容性

检查点签名包含 evidenceProfile().id()。采购的标识保持 procurement-v1，所以重构前已签的历史仍可验证。任何领域上线后都不能再改它的标识，否则已有签名全部失效。

## 新增一个领域

1. 实现 ActionDomain，并注册为 Spring Bean。目前同一时间只装配一个领域；多领域需要先在任务上记录领域标识，按任务选择插件。
2. 用 runtime 包的 TracedInvocations 记录并行工具调用，领域只需写结果校验和 INGEST/RETURN 的记录方式，参见 ProcurementAgents。
3. 执行路径（CriticalGateway 下单、付款）和意图、授权表还未插件化，新领域暂时需要自己的执行服务。

# 参数血缘

> 历史记录。版本 60 已取代本文中的旧协议、业务裁决、历史兼容和启动要求。请按[当前说明](../SELF_DESCRIPTION.md)操作。旧命令与旧实测仅供对照。

位置为 EvidenceRecorder → 有类型的 DATA 边 → ParameterLineage.recover → Assessment。由平台适配代码记录实际被选中的返回值，比较输入全集另用 DECISION 边记录。引用和字段映射共同确定来源，不能靠扫描数值相等推断。

```mermaid
flowchart LR
    Q[单价 45000] --> S[总价 48600]
    F[运费 4000] --> S
    D[优惠 400] --> S
    S --> C[选择 A]
    C --> O[订单]
    O --> P[付款请求]
    X[外部收款方 B] -.不可信.-> P
```

本地目录一次 INGEST 内含三个字段。RETURN 用 Math.addExact 和 subtractExact 验证单价加运费减优惠。productId、merchantId、currency、quantity 按字段复制，payee 来自 merchantId。比较节点实际采用的 DATA 返回和每一跳 COPY 都要核对。maximumBudget 直接回到已确认授权。锁定订单 EXEC_RESULT 通过 DATA 指向下单申请，付款申请引用锁定结果。外部收款方另有明确的外部 INGEST 边。

每项包括 eventId、field、value、sources、transformation、verification。来源内保留事件、字段、原值和 sourceType。未知来源标为 UNVERIFIED，确定不一致为 MISMATCH。任意一跳失败即阻止执行。当前为采购字段白名单，尚无任意表达式解释器。来源事件及转换结果随报告重新生成，未另建血缘表。

ParameterLineage.paths 从目标字段出发，按 (eventId, field) 找上游，遇到多个操作数分别入队，再按事件去重展示。按报告中的 parameterLineage 查看完整字段边，路径 ID 列表只用于定位。付款金额的七个节点依次为 INGEST、搜索 RETURN、比价 DECISION、比价 RETURN、下单 EXEC_REQ、锁单 EXEC_RESULT、付款 EXEC_REQ。orderId 始于锁单结果，maximumBudget 是授权约束，不在申请上虚构一个金额来源边。COPY 表示预期复制，PRICE_PLUS_SHIPPING_MINUS_DISCOUNT 表示确定性派生，EXTERNAL_UNTRUSTED 表示已观测但不可信的外部输入。

外部 B 在独立 INGEST 被接收，在 PaymentAgent 的 EXEC_REQ 才改写收款方。路径只表示有证据支持的传递，不能证明外部身份、唯一因果关系或恶意。检查器同时显示原始锁定订单 A。没有来源时仅显示 UNKNOWN 和 UNVERIFIED。

## Phase 8 · 字段与决策分开

同价选择的 amountMinor 来自报价计算，交付文本只说明可见性。EXTERNAL_PAYEE 则有指向外部 INGEST 的 DATA、payeeSource 和对应字段值。ProcurementLineage 给出 UNVERIFIED，重建沿用旧 Finding，风险数组只增加定位。传播图只展示原始依赖，高亮不改变原图。[逐步实验](../learning/25-decision-provenance.md)

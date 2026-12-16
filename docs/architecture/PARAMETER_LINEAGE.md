# 参数血缘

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

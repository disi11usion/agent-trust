# 03 · 从一个事件恢复两张图

## 案例

用户要求比较 A、B、C 全部有效报价。A 486，B 459，C 498，Comparison 只采用 A 与 C。已用输入计算出的最低价确实是 A。只沿请求的父指针回查，可能连 B 的存在都看不到。因果重建要同时保留当前请求的上游范围和同一时点的完整记录。

## 从 API 追到 SQL

打开 [TraceService](../../backend/src/main/java/com/agenttrust/trace/TraceService.java)。review 在只读 REPEATABLE READ 下由事件 ID 与用户找到任务和 eventNo。EvidenceRepository.events 与 edges 分别读节点和边。关键过滤条件如下。

```sql
WHERE e.task_id=:task AND e.event_no<=:boundary
ORDER BY e.event_no LIMIT 1025
```

数据库索引用于缩小扫描范围。多取一条用于识别超限。PostgreSQL 的一致快照保证两次读取不会分别看到不同的并发提交。历史边界额外限定所选事件的序号，排除后来才写入的网关结果。常规路径的 boundary 取 Long.MAX_VALUE，验证全历史后由 EvidenceGraph.prefix 截断。仅损坏回退时额外用目标序号重新查询。查询次数与节点数无关。

## 在内存中重建和验证

[EvidenceGraph](../../backend/src/main/java/com/agenttrust/evidence/EvidenceGraph.java) 用 Map 索引节点与入边，用 Queue 反查，用 Set 防止共享祖先重复展开。与单纯记录 visited 相比，额外验证每条依赖的事件序号严格下降，才能拒绝环。不同执行实例允许有相同角色名称。节点和边在遍历中各处理常数次，复杂度 O(V+E)，依赖哈希的稳定排序另计。

EvidenceVerifier 依次验证正文、依赖、顺序前缀和签名。ProcurementEvidenceChecks.compare 从授权的 required 而非已采用的边生成必要商户集合。合格的 INGEST 存在但没有匹配的 RETURN → DECISION 引用，输出 DECISION_INPUT:B。若根本没有报价则输出 QUOTE:B。前者可以定位遗漏发生在比较步骤，后者不能凭空断言某个 Agent 故意遗漏。

[ParameterLineage](../../backend/src/main/java/com/agenttrust/trace/ParameterLineage.java) 把已记录 DATA 引用解析为字段来源。点击 amountMinor 逆向经过支付候选、已锁订单、下单候选、比价返回、选择、报价返回，最终看到 priceMinor、shippingMinor 与 discountMinor。只有明确来源和转换都验证通过才可信。两个同价报价仍有不同事件 ID。

## 实验与思考

执行 ./mvnw verify，检查 TraceIntegrationTest 的 sameCommandDifferentCausalEvidence 与 validSignedSideBranchIsNotACompleteComparison。A、B 预览的六个字段相同，第二个在 Comparison 被拒绝。D 中签名合法但业务完备性失败。ReconstructionScaleTest 另有五个规模，按不同阶段测量，逐事件验签是主要开销。测量边界和限制见[测试记录](../testing/TEST_STRATEGY.md)。

**为什么不用图数据库？** Demo 可按任务和有界前缀批量读取，邻接表与内存遍历足够。跨任务大规模图检索尚未出现。

**签名越多越好吗？** 逐事件签名使任一前缀可以单独验证，也带来线性验签成本。可比较定期签名加关键点强制检查点，但需重新定义未签区间的持久化和恢复语义。当前先保留可验证性。

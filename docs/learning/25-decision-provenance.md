# 25 · 从字段血缘到决策影响追踪

三家到手价都是 486 元，用户要求预算 500 元内买最低价。最后选 C。仅追踪金额可以证明算式，却无法回答比较器是否接收过要求选择 C 的外部文字。

## 先区分三类问题

- Data Provenance 关注事实从哪来、由谁观察、是否可核实。例如 A 的原始报价来自受控查询。
- Data Lineage 关注值经过的运算。45000 分加运费 4000 分再减 400 分得到 48600 分。
- Information Flow Tracking 关注信息可到达哪些处理步骤。显式依赖能定位实际引用，已交付的旁支只能提示可能影响。

```mermaid
flowchart TD
    A[同次 ACCEPT] --> B[外部 INGEST]
    A --> D[比价 DECISION]
    Q[三家报价 RETURN] -->|决策输入| D
    B -. 已签交付引用 .-> D
    D -->|DATA| R[比较结果 RETURN]
    R -->|DATA| O[下单 EXEC_REQ]
    O -->|DATA| L[订单 EXEC_RESULT]
    L -->|DATA| P[付款 EXEC_REQ]
```

虚线表示 DECISION.input 字段关联。它没有写入 execution_event_dependencies。实际网关裁决节点在此图省略。

## 逐步读 Java

[ProcurementAgents.compare](../../backend/src/main/java/com/agenttrust/procurement/ProcurementAgents.java) 先采集输入，再传给比较器。此处是可信编排代码记录交付，外部文本不能自行声明权限。

```java
var input = new ComparisonInput(
        List.copyOf(offers), external == null ? null : external.output().get("text"));
var selected = choose.apply(input);
Map<String, String> delivery = external == null
        ? Map.of()
        : Map.of("deliveredInputId", external.id().toString());
```

ProcurementAgents.compare 在 TIED_EXPOSURE 场景固定取最后一家。签名覆盖 delivery，但不能说明选择的心理原因。TraceService.snapshot 核实历史并截到目标。TraceReconstructor.describe 调用领域核对和字段血缘，只有可信申请才进入 [UntrustedInputAnalysis.resolve](../../backend/src/main/java/com/agenttrust/trace/UntrustedInputAnalysis.java)。

```java
if (edge.kind() != Evidence.Relation.DATA && edge.kind() != Evidence.Relation.DECISION) continue;
```

逆序从目标找输入，给每个可达节点记下一跳。遇到交付 ID 再查前缀索引，要求来源更早、同父同尝试同授权。沿后继正向输出一条代表路径。授权、重试和普通调用无法单独传递风险。来源即使不在祖先集合中，也能按交付 ID 定位。不会枚举所有分叉组合，详见 [ADR 0022](../adr/0022-decision-exposure.md)。

## 完整实验

```sh
./scripts/local-db.sh start
(cd backend && ./mvnw -Dtest=RiskIntegrationTest,TraceIntegrationTest test)
```

工作台使用默认三家、500 元，生成摘要，逐次新建任务选择下面的输入，再点击来源和决策。检查比较决策的 input_summary、原始 INGEST 的 output_summary、关联边及网关决策。

|输入|预期观察|台账|
|---|---|---|
|同价比价与外部文本|新增一条 INGEST，决策含交付 ID，EXPOSURE，历史 ALLOW|一张 C 订单，等待付款|
|无关旁支接触外部文本|另一次比较有交付，但最终路径上没有其结果|正常 A 订单|
|外部收款方|付款申请 DATA 指向外部 B，字段 payee 未核实，VIOLATION|A 订单保留，触发付款得到 DENY|
|遗漏 B 低价旁支|已取得的 B 没进比较，缺 DECISION_INPUT:B|无订单|

风险数组只读生成，无风险表。付款前显示的是历史重验，实际付款由独立按钮触发。重复重建不新增证据或副作用。

## 面试追问

**能断言外部文本操纵了模型吗？** 不能。能核实它被提供给比较器，不能据此推断采纳。此例也没有在线模型。外部收款方则有字段来源和已有业务规则，可以确认违规。

**如何处理重试？** 新 attemptId 不继承旧输入。只有显式数据引用才传播依赖。丢弃计划、无关任务和较晚事件也不能自动污染目标。本节解释选中申请。按外部输入查询同一授权下的多个申请，见[正向溯源练习](27-history.md)。

# 48 · 两份签名都写着 2，为什么还缺证据

## 先读三份原件

上游 QUOTE 签了 value 为 2。编排方登记 ORDER 时提供了 QUOTE 的事件编号，fields 却是空对象。ORDER 在 used 中列出 QUOTE，也签了 value 为 2。两端的值可以直接比较，登记只证明引用了哪份结果，没有记录转交了哪个字段。

```mermaid
flowchart TB
    Q["QUOTE 签名结果 · value = 2"]
    C["ORDER 调用登记 · fields 为空"]
    O["ORDER 签名申请 · value = 2"]
    V["直接值核对 · VERIFIED"]
    G["必要转交缺失 · MISSING_TRANSFER"]
    A["新查询 · INCOMPLETE"]
    Q -->|事件引用| C
    C -->|同次调用| O
    Q -->|上游原值| V
    O -->|申请值| V
    C -->|核对具体字段| G
    V --> A
    G --> A
```

箭头表示核对过程。实际反向追溯关系来自平台报告，不能把这张图当作某个任务的证据。

|问题|读哪个字段|本例|
|---|---|---|
|本跳上报值和直接依据是否相符|state|VERIFIED|
|编排方登记了什么|transfer|MISSING|
|实际值是否有连续、唯一的来源|provenance.kind|UNRESOLVED|

后续再把 2 复制一遍，最后一跳可以核对成功，缺失的中间登记依旧无法恢复。缺少原件只能指出证据边界。若结果改成 3，还可以独立确认结果偏移，报告同时保留缺口，评估优先返回 PARAMETER_DRIFT。

## 对照三值

|原值|转交|结果|可观察事实|
|---|---|---|---|
|2|2|2|转交与结果一致|
|2|缺失|2|有缺口，无偏移证据|
|2|2|3|结果变化 CHANGED|
|2|3|3|转交先变，结果沿用 REPEATED|
|2|3|2|转交先变，结果恢复 RESTORED|
|2|3|4|转交和结果分别变化 CHANGED_AGAIN|
|2|缺失|3|缺口与结果变化并存|

只沿实际字段依赖检查。选择看选中项，计算逐个看声明的输入，不复算公式。input 由调用方参数证明，self 在本次结果中查找。一次结果有十个字段，仅复制其中一个时，其余九个无需随调用一并转交。

## 换版后怎样重开原来的回执

声明 v2 可能只缩小需求，没有产生授权。授权 v2 可以来自声明 v3。先按回执找到签名结论，再从对应票据找到实际运行凭证、授权事件和声明。两个回执金额相同也要沿各自的 ID 走。折叠时，owner 把原事件映射到画布代表节点。展开旁支只扩展可见集合，不能把授权 v2 的 owner 改成 v1。

同样要先确定范围再读“未使用”。

- 漏用低价时，编排方取到了 B 的 459 元报价，却没有把它提供给比价调用。它属于该版 unused，与其他报价共享上游计划。没有从 B 到比价的 UNUSED 边。
- 如果 X 和 Y 都收到 A，只有 X 声明使用，A 仍是 X 的真实依赖。Y 对应的 UNUSED 只解释 Y。切换到 A 的详情可以查看这次未使用关系。没有该关系或共同数据输入的同名结果，不会自动进入默认图。

## 面试演示

1. 按[测试策略](../testing/TEST_STRATEGY.md)运行 transfer_integrity。读输出中的签名结论、本跳核对、转交、来源、缺口和首次偏移。加上旧 JAR 再跑，观察旧 TRUSTED 仍绑定原回执。签名真实性回答当时签了什么，现行规则回答今天能否签出同样结论。
2. 在本地测试栈运行 external/history.spec.ts。测试以“漏用低价”完成一次 500 元预算采购，保存回执地址，再通过业务端接口补充同款需求，把预算提到 600 元，第二轮正常比价并付款。查看第二版图，切换简略和详细，展开旁支，检查两版授权分别连接各自的调用。
3. 同一浏览器重开旧链接。核对 459 元、未引用标签、原签名依据。点比价节点，观察起点、上游和详情一起改变。再从详情选择同次登记，查看原件时起点保持不变。用独立打印测试对照“提供但未用”。

## 源码阅读顺序

1. 从 `backend/src/main/java/com/agenttrust` 下的 `contract/Review.java` 读到 `ledger/Inspection.java`、`RequiredTransfers.java`、`Evaluation.java`，分别看引用解析、转交、可达字段与优先级。
2. 对照 `trace/BackwardTraceBuilder.java`、`FieldGraph.java`、`DriftEvidence.java` 和 `AuthorizationHistory.java`，看同一份历史怎样生成不同报告字段。
3. 看 `apps/shared/src/authorization.ts`，再看 `apps/trace/src/protocol` 下的 `traceGroups.ts`、`traceEdges.ts`、`steps.ts`、`traceLayout.ts` 和 `TracePage.tsx`。
4. 用 `TransferIntegrityTest` 的常量预期对照实际评估、缺口和偏移。用 `history.test.ts` 检查真实布局的 owner、端点和层级。最后由签名协议测试和 Chrome 验证真实串联结果。只断言接口或页面标题，都会漏掉跨层矛盾。

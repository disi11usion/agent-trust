# 追溯报告

平台把一个任务的完整历史从 PostgreSQL 读出来，逐条复验后生成 TraceReport。任务页、调用图和字段依赖图用的都是这份报告。本文说明怎样请求它，各字段是什么意思，以及哪些结论不能从中得出。

## 查询入口

|入口|提供方|返回|
|---|---|---|
|`GET /api/tasks/{id}/intent-view`、`/graph`|业务端|任务报告|
|`GET /trace-api/tasks/{id}/view`|追溯台|任务报告|
|`GET /trace-api/events/{id}/trace-report`|追溯台|以该事件为起点的报告，多出 `backwardTrace`、`authorizationContext`、`completeness` 和 `driftAnalysis`|

两个应用都向平台的 `/v1/query` 请求，返回内容相同。事件报告可以加 `?fieldEvent={uuid}&field={name}` 指定要查的结果字段。省略 `fieldEvent` 时在起点事件中查找，字段不存在或不属于本任务时返回 404。

只有任务所有者能读到报告。事件不存在或属于其他浏览器时返回 404，追溯台没有查看 Cookie 时返回 401。证据受损返回 422，数据库等依赖不可用返回 503，页面遇到这两种情况都会清除旧的可信展示。

每次请求都在一个只读、可重复读的事务里完成：先定位任务，再用五次查询取出任务头、事件及其原件，以及契约、盐和授权。历史通过全部核验后，报告在内存中生成，不会逐节点查库。查询不补签、不执行，也不发起对账。

## 任务级字段

|字段|语义|
|---|---|
|originalRequest、events|最初原文与全部有序事件，补充原文按 REQUEST 保留|
|declarations|按版本保存签名声明和摘要，并注明是否扩权。计划和事实均为入口自述|
|authorization、version|当前授权及其有效期，附契约清单摘要。各次 AUTHORIZE 可回看旧授权|
|integrity|完整复验结果和历史摘要|
|edges|事件之间的父子、授权、数据和重试等关系|
|events[].provided、used、selected|转交、实际使用和选中的事件。编号不跨任务和授权|
|events[].lineage|字段的核验状态和来源，附可披露的当前值。敏感值隐藏|
|proposals|具体申请及其摘要，附评估结果、能否确认和是否已收到执行回执|
|gaps、unused|未解决的调用和未引用的成功结果，后者不影响结论|
|missingAgents、extraAgents|计划与实际的身份集合差异|
|state|等待、运行、结束或中断，独立于回执和可信结论|

三类事实要分开读。可信结论说明证据和授权满足条件；已执行需要有效的独立执行回执；业务解释只出现在教学案例里。报告没有“是否符合用户意图”这样的字段。

### 用户操作的证据强度

授权、再次确认和撤销都带有 `userAction`：

|取值|含义|
|---|---|
|`CLIENT_SIGNED`|平台保存了业务端的签名原件，附 `clientId`、`messageDigest` 和 `issuedAt`|
|`PLATFORM_RECORDED`|旧任务，只有平台记录，上述三个字段为空|
|`SUPERSEDED`|扩大授权时平台自动撤销旧版，只引用新确认的摘要|

授权历史另有 `confirmations` 和 `revocationAction`。追查一次执行时，要看它实际使用的凭证来自哪次确认，不能拿当前授权代替当时的依据。

## 反向追溯

`backwardTrace` 以请求的事件为起点，把同一任务的其他事件分成互不重叠的三组，合起来覆盖全部历史，每组按事件顺序排列。

|字段|内容|
|---|---|
|`focusEventId`、`focusEventType`|起点，与 `currentEventId` 相同|
|`ancestorEventIds`|沿语义关系反向能到达的上游，不含起点|
|`supportingEventIds`|同次登记的确认、其他查询或相关冲突等记录，可能晚于起点|
|`sideBranchEventIds`|其余事件，例如未采用的输入、其他授权下的调用和后续操作|
|`relations[]`|该快照的全部语义关系，用 `source`、`target` 和 `kind` 表示，方向为上游到下游|
|`gaps[]`|主路径和起点当前的缺口，用 `eventId` 与 `reason` 说明|

`relations` 覆盖整个任务，方便页面展开旁支。只看主链时，要限定在起点和祖先之间。顶层 `edges` 仍是任务视图用的父边等旧语义。

### 关系类型

|关系|依据和遍历规则|
|---|---|
|REQUEST_CONTEXT、AUTHORIZATION|ROOT 关联补充请求，原文关联声明、声明关联授权，授权关联撤销或再次确认。跳过补充请求的历史尾指针|
|RUN、CONFIRMS|运行凭证绑定发起事件。确认关系只指向指定申请对应的 RECONFIRM。单查确认会追到申请，其他调用不会单靠共用凭证继承该申请|
|INVOCATION、EXECUTION、QUERY|同一次调用的登记、采集和结果相连。执行登记绑定唯一申请。查询同时连接登记和申请|
|EXECUTION_BASIS|回执明确引用的 VERDICT → EXEC_RESULT。每份回执恰好有一条，反查每层回执都会沿它回到执行依据|
|PROVIDED、UNUSED|登记转交的来源、在对应结果中未声明使用的来源。均不扩展祖先，缺少结果时不判定未用|
|DATA、DECISION、SELECTED|依次为签名结果声明的输入（回执取 requestId）、契约 decide 的输入和明确选中的输入。RETURN 对应的采集或决策标记共享该份结果的输入|
|DELEGATION_PARENT、CREDENTIAL_USED|授权或上级委派 → SUBGRANT → 登记起点。只沿实际使用的凭证回溯|
|INPUT_RECEIVED、CONTEXT_OBSERVED|来源 → 签收或观察。只供查阅，不扩展上游。由签收事件反查时沿 INVOCATION 回到登记|
|RETRY_OF|首次已签失败或无响应的原尝试关联重试，保留原登记|
|ACKNOWLEDGEMENT、CONFLICT|登记关联接收确认，申请关联冲突。只在从该记录回溯时沿边查源|

这些关系都是从签名事件推导出来的只读结果。声明使用或选中某份输入，不能证明智能体内部怎样思考。遍历算法见 [ADR 0053](../adr/0053-backward-trace-reconstruction.md)。

### 缺口

`backwardTrace.gaps` 列出未解决的登记、`MISSING` 来源和缺失的必要转交。到期仍无响应的调用会从 `PENDING` 变为 `UNKNOWN`。如果路径采用了合法重试的成功结果，之前的沉默不再算路径缺口。已确认的失败和未使用的结果都不是缺口。

顶层 `gaps` 只统计当前授权下待核对的调用。两种缺口都不能代替对申请本身的评估。

### 事件行的附加字段

- `messageSigner` 是已核验的原始消息签名者，没有独立原件时为空。每个事件另有平台签名。`VERDICT` 上的智能体签的是查询，结论由平台签发。
- `declarationDigest` 是声明的摘要，`actionKind` 是登记的动作类型。

## 执行依据

一份申请可以登记多次执行，每次登记又可以查询多次。下面这些编号容易混淆：

|编号|能定位什么|
|---|---|
|`requestId`|一份 `EXEC_REQ` 申请，可能对应多次登记|
|`attemptId`|一次执行登记和票据，可能有多次查询|
|`nonce`|某次签名查询，重放同一原件会得到原答复|
|`conclusionId`|平台为一次答复分配的编号|
|`verdictEventId`|该答复在平台历史中的 `VERDICT` 事件|
|`executionId`|执行方报告的执行编号|
|`conclusionDigest`|回执引用的签名结论信封摘要，回执靠它找到唯一依据|

任务报告和事件报告都包含以下事件字段，只有事件报告附带 `backwardTrace`。示例用短名代替 UUID，时间单位是毫秒。

```json
{
  "events": [
    {"id":"R","eventType":"EXEC_REQ","latestVerdictEventId":"V3"},
    {"id":"V2","eventType":"VERDICT","attemptId":"A","authorizationVersion":1,
     "output":{"value":"TRUSTED","reasonCode":"VERIFIED"},
     "conclusion":{"requestEventId":"R","conclusionId":"C2","nonce":"N2",
       "conclusionDigest":"ad61…","issuedAt":1000,"expiresAt":3000}},
    {"id":"E","eventType":"EXEC_RESULT","attemptId":"A","executedAt":1200,
     "executionBinding":{"verdictEventId":"V2","requestEventId":"R","conclusionDigest":"ad61…"}}
  ],
  "backwardTrace":{"focusEventId":"E","relations":[
    {"source":"V2","target":"E","kind":"EXECUTION_BASIS"}
  ]}
}
```

- 回执和结论按完整原始签名信封的摘要匹配，而且必须属于同一次尝试。没有匹配、匹配多份或绑定核验失败时，整份报告返回 422 `UNTRUSTED_EVIDENCE`。
- `latestVerdictEventId` 只指向该申请最近一次查询，没有查询时为空。它不决定回执的执行依据。
- 从结论找回执时，按 `executionBinding.verdictEventId` 定位；从申请找回执时，按 `requestEventId` 定位。找不到只表示目前没有收到。
- 撤销或过期都不会删除已有的执行依据。从结论反查上游时，后来的回执也不会变成祖先。
- 接口不返回原始信封、调用票据或敏感参数。

执行登记的 `state` 说明现有证据能支持什么：

|执行登记的 state|能由证据说明的事实|计入未解决登记|
|---|---|---|
|EXECUTED|本次尝试有有效回执|否|
|REQUEST_RECEIPTED|同一申请的另一尝试有回执，本次没有独立回执，也无法证明它是否收到过幂等重放|否|
|AWAITING_RECEIPT|申请尚无回执，本次至少有一份 TRUSTED，后来的否定或超时不能消除此状态|是|
|REVIEWED|有查询，未见可信结论或回执|否|
|PENDING|申请尚无回执，本次也没有查询|是|

设计见 [ADR 0054](../adr/0054-execution-verdict-binding.md)。

## 字段来源

`events[].lineage[]` 逐个说明结果字段从哪里来，本跳核对是否一致。示例中的事件短名在真实响应中是 UUID。

```json
{
  "field": "payee",
  "origin": "copied",
  "state": "VERIFIED",
  "actual": "A",
  "sensitive": false,
  "sources": {"payment-request.payee": "A"},
  "transfer": "MATCHED",
  "provenance": {
    "kind": "CALLER_SUPPLIED",
    "agentId": "Orchestrator",
    "eventId": "search-registration",
    "field": "payee"
  },
  "expectedProvenance": null
}
```

四个字段各回答一个问题：

|字段|回答的问题|
|---|---|
|`origin`|契约规定这个字段怎样产生，取自该次授权冻结的契约。允许不写来源的字段记为 `undeclared`|
|`state`|上报值与直接依据是否一致。`VERIFIED` 只说明这一跳一致，其他取值是 `DECLARED`、`PARAMETER_DRIFT`、`EXTERNAL_UNTRUSTED` 和 `MISSING`|
|`transfer`|调用登记里实际转交的值是否等于上游原值，取 `MATCHED`、`DRIFT` 或 `MISSING`。只用于有唯一跨事件依据的复制或选择|
|`provenance`|实际值最早由谁签名提供。无法确认时 `kind` 为 `UNRESOLVED`，已知的预期来源另列在 `expectedProvenance`|

`provenance.kind` 的取值如下：

|kind|agentId 与 eventId 的含义|
|---|---|
|CALLER_SUPPLIED|签名调用的主体和 ACCEPT 事件，field 为 parameters 中的参数名|
|SIGNED_WITNESS|工具签名主体与承载嵌套签名回执的真实结果事件，field 为工具原字段|
|AGENT_COMPUTED|声明计算的主体及其结果事件，直接输入保留在该字段的 sources 中|
|AGENT_GENERATED|自行生成字段的报告主体及结果事件，包括执行方报告的执行编号|
|EXTERNAL_UNTRUSTED|声明外部信息的报告主体及结果事件，无法据此确认外部作者|
|UNRESOLVED|来源不唯一、没有声明、转交缺失或发生偏移，不指定原始主体|
|SIGNED_FAILURE|引用了已签名失败结果的 `error`，指向失败主体和失败事件|

只有明确使用、引用唯一，并且结果值和转交值都一致的复制或选择，才会继承上游来源。计算、自行生成和外部声明的来源停在当前结果。来源一旦中断，后面再怎么原样复制也恢复不了。

敏感字段的 `actual` 为空，直接引用值显示为 `***`。敏感字段经过明确的复制改名后仍然隐藏。`provenance` 只给出签名主体，不含值和原件。设计见 [ADR 0055](../adr/0055-field-provenance.md)。

### 必要转交

两端都签了同一个值，登记却没有记录这个字段的转交，证据仍然不完整。此时 `state=VERIFIED`、`transfer=MISSING`、`provenance.kind=UNRESOLVED` 会同时出现。

|上游原值|登记转交|签名结果|能得出什么|
|---|---|---|---|
|2|2|2|转交与结果一致|
|2|缺失|2|有缺口，没有偏移证据|
|2|缺失|3|缺口与结果变化并存，评估优先返回 `PARAMETER_DRIFT`|

转交发生变化时的分类见[偏移分析](#偏移分析)。

在 `backwardTrace.gaps` 中，原因为 `MISSING_TRANSFER` 的缺口用这些字段定位：`eventId` 是产生该字段的结果，`callEventId` 是登记，`sourceEventId` 是上游，`field` 是目标字段，`reference` 是契约里的源引用。

平台只沿申请的实际依赖检查转交，旁支或无关字段不会让申请变得不完整。旧的 `TRUSTED` 结论和回执绑定保持原样，按现行规则重建时可以同时显示缺口。规则见 [ADR 0063](../adr/0063-transfer-integrity-and-historical-projection.md)。

## 字段依赖图

任务报告和事件报告都带有 `fieldGraph`，记录全任务结果字段的直接依赖。页面选定一个根字段后，只显示能反向到达的部分。下例用短名代替 UUID，其中的计算声明有一个实际输入，另一个输入缺失。

```json
{
  "fieldGraph": {
    "nodes": [
      {"id":"E:OUTPUT:start","eventId":"E","position":"OUTPUT","field":"start","agentId":"SchedulerAgent","sensitive":false,"value":null},
      {"id":"A:PARAMETER:windowStart","eventId":"A","position":"PARAMETER","field":"windowStart","agentId":"Orchestrator","sensitive":false,"value":"09:00"}
    ],
    "edges": [
      {"source":"A:PARAMETER:windowStart","target":"E:OUTPUT:start","kind":"COMPUTED_FROM","meaning":"DECLARED","reference":"input.windowStart","transfer":null}
    ],
    "issues": [
      {"target":"E:OUTPUT:start","reference":"LOOKUP.busy","sourceEventId":null,"reason":"MISSING_RESULT"}
    ]
  }
}
```

**节点。** `eventId` 是真实事件，`id` 只是本快照内的图键。同一事件里可以有多个节点，靠 `position` 区分：`OUTPUT` 是结果字段，`PARAMETER` 是调用参数，`WITNESS` 是嵌套在结果里的工具回执字段。`OUTPUT` 节点的值和来源按 `eventId` 与 `field` 到 `lineage` 中查，不重复返回。`agentId` 是实际签名方，敏感节点不给明文。

**边。** 方向从依据指向结果。`kind` 说明关系：

- `COPIED_FROM`、`SELECTED_FROM` 和 `COMPUTED_FROM` 对应契约中的复制、选中与计算。
- `CALL_PARAMETER` 指向调用参数，`WITNESSED_BY` 指向工具见证。计算引用参数时仍用 `COMPUTED_FROM`。

`meaning` 说明可信程度。`MATCHED` 表示本跳一致，但不能消除更早的缺口。`DECLARED` 只是声明输入，`CANDIDATE` 是未能确定的候选，`EXPECTED` 是已经中断的预期关系。

**问题。** `issues` 指明目标字段、契约引用和原因，能定位时附来源事件。平台不会为缺失的来源编造节点。

|原因|说明|
|---|---|
|MISSING_RESULT / MISSING_FIELD|没有匹配的已用结果 / 匹配到的结果缺少该字段|
|MISSING_PARAMETER / MISSING_SELF|本次签名调用缺少参数 / 本结果未提供引用的字段|
|AMBIGUOUS_COPY|复制匹配多个候选，未确认唯一来源|
|MISSING_TRANSFER / TRANSFER_DRIFT|未转交字段 / 转交值偏移|
|RESULT_DRIFT|结果与直接预期不符|

契约里重复的 `from` 只产生一条依赖。复制只能有一个来源，匹配到多个时都列为候选；同一个计算引用匹配多次调用则是正常的汇合。可达部分没有 `issues`，只表示没有发现上表所列的缺口，不能证明计算正确或没有未上报的过程。

索引方法见 [ADR 0056](../adr/0056-recursive-field-dependencies.md)。

## 偏移分析

`driftAnalysis` 只出现在事件报告中，指出当前执行点依赖的字段最早在哪里出现可观察的差异，又影响了哪些下游。带上 `fieldEvent` 和 `field` 时只查这个字段。

平台比较上游原值、登记转交的值和签名结果，`outcome` 的取值如下：

|原值|转交|结果|outcome|含义|
|---|---|---|---|---|
|2|2|3|`CHANGED`|结果第一次不同|
|2|3|3|`REPEATED`|转交先变，结果沿用，只计一次变化|
|2|3|2|`RESTORED`|结果恢复原值，转交偏移仍保留|
|2|3|4|`CHANGED_AGAIN`|转交和结果各变一次，首次在转交|
|2|3|计算声明|`COMPUTED`|转交变了，无法判断计算结果是否受影响|
|2|3|尚无|`REGISTRATION_ONLY`|只有执行登记，没有结果可比|

下例节选自一次“调高付款金额”的真实模拟，UUID 缩写成事件序号，金额用最小单位字符串表示。

```json
{
  "driftAnalysis": {
    "focusEventId": "e39",
    "executionRequestEventId": "e39",
    "authorizationVersion": 1,
    "firstDrifts": ["RESULT:e39:OUTPUT:amountMinor"],
    "observations": [{
      "id": "RESULT:e39:OUTPUT:amountMinor",
      "stage": "RESULT",
      "eventId": "e39",
      "signer": "PaymentAgent",
      "callEventId": "e38",
      "caller": "Orchestrator",
      "callee": "PaymentAgent",
      "sourceEventId": "e36",
      "sourceField": "amountMinor",
      "resultEventId": "e39",
      "resultField": "amountMinor",
      "original": "48600",
      "forwarded": "48600",
      "actual": "48900",
      "sensitive": false,
      "outcome": "CHANGED"
    }],
    "affectedFields": [{"nodeId":"e39:OUTPUT:amountMinor","mode":"CHANGED"}],
    "affectedCalls": ["e38"],
    "affectedExecutions": ["e39"]
  }
}
```

|字段|含义|
|---|---|
|roots、pathNodeIds|根字段键与当前图中的偏移路径定位键。原始图关系仍取 fieldGraph|
|firstDrifts|各支路最早可观察差异的唯一标识。一次转交可对应多个结果字段说明，按转交事件和来源字段合并计数|
|observations|每处差异的直接依据和三个值，并注明登记、调用双方和签名者。TRANSFER 指登记，RESULT 指结果。敏感字段三值全为空，缺少转交记录时 forwarded 为空|
|affectedFields|每个可达字段与影响类型的组合。CHANGED 是结果差异，VALUE 是可确认的值传递，DECLARED 是声明依赖，INTERRUPTED 是中断边界。多种路径可以到达同一节点|
|affectedCalls、affectedExecutions|关联的登记和执行申请事件 ID。全部执行登记和回执见申请的 application，实际依据取回执的 executionBinding。未收到回执不能推断一定未执行|
|callDifferences|可在相关调用中观察到、但未确定进入当前字段路径的转交差异。按事件和字段定位已有 differences|
|boundaries|当前路径涉及的字段问题，包括缺失和歧义。只有明确差异产生 observation|
|unlocalizedVerdict|已有结论指出参数不匹配，但该分析范围没有可确定的字段偏移。不能凭原因码指认主体或字段|

多条支路汇合时，每条支路保留自己最早的差异，不能用任务中编号最小的一处代表全部。分析只在同一任务和同一授权版本内进行。没有找到差异，不等于证明了没有未记录的行为；找到差异也只能定位签名声明，不能说明谁有过错。

设计见 [ADR 0058](../adr/0058-observable-drift.md)。

## 授权历史

用户可以多次修改授权，同一任务里可能出现金额相同的几笔付款。`authorizationHistory` 按授权版本列出全部历史，`authorizationContext` 只给出起点当时的依据。示例的序号取自一次多轮采购，省略了其他字段。

```json
{
  "authorizationHistory": [
    {"authorizationVersion":1,"authorizationEventId":"a3","declarationVersion":1,"declarationEventId":"d2","userRequestEventId":"r1","successorEventId":"a53"},
    {"authorizationVersion":2,"authorizationEventId":"a53","declarationVersion":3,"declarationEventId":"d51","userRequestEventId":"r50","revocationEventId":"x98"}
  ],
  "authorizationContext": {
    "focusEventId":"receipt96","authorizationVersion":2,"authorizationEventId":"a53",
    "declarationVersion":3,"declarationEventId":"d51","userRequestEventId":"r50",
    "mandateEventId":"m92","directConfirmationEventId":"m92","callEventId":"call94",
    "executionRequestEventId":"proposal89","verdictEventId":"v95","receiptEventId":"receipt96"
  }
}
```

|位置|依据和用途|
|---|---|
|declarations[]|保留签名声明原文，并补上声明事件、用户请求、授权和后续声明的事件引用。只记录声明时授权引用为空，expands 不能替代确认事件|
|authorizationHistory[]|按实际授权版本排列。authorizationId 和 authorizationEventId 分别为授权身份和签发事件，声明与请求通过 ID、版本和摘要定位。按授权事件取 grant、序号和事件时间，catalogDigest 对应该版本冻结契约|
|生命周期|授权、到期、撤销和后续授权的时间与事件分列。expired 是查询时点的派生标记，后续授权时间取后续事件 at。撤销与自然过期可以同时成立|
|版本统计|plan、called 等字段给出本版的计划与实际，unused 和 gaps 给出未引用结果和缺口，其余 `*EventIds` 列出本版的凭证、申请、回执和冲突。计划按实际授权声明，gaps 复用登记核对状态。差异不新增拒绝条件|
|events[].effectiveAuthorizationVersion|由明确关联恢复的归属，原 authorizationVersion 不变。未形成授权的声明不计入旧版。旧申请冲突可能记在新版本生效后，按父申请归属|
|AUTHORIZE / RECONFIRM 的 mandate|仅含 mandateId、expiresAt、confirmedRequestEventId、requestHash。授权首次签发的后两项为空。没有原始凭证或目标参数|
|ACCEPT 的 ticket|所属运行凭证的 mandateId、mandateEventId，以及签发和到期时间|
|EXEC_REQ 的 application|proposalCallEventId 是提出申请的登记。各次执行登记、结论、确认和冲突分别列出事件编号，receiptEventId 与 basisEventId 只来自已核验回执。申请摘要是该行 eventHash|
|authorizationContext|起点的授权依据和执行引用。用户原文用 userRequestEventId，执行申请用 executionRequestEventId。没有授权时只返回可确定的请求、声明和焦点引用|
|proposals[].currentAssessment|当前授权按现行规则的只读评估，不是签名或执行凭证|
|proposals[].latestSignedAssessment|最新签发的结论，可能为空，按 latestVerdictEventId 定位。回执依据单独看 executionBinding|
|proposals[].executionStatus|有签名回执、冲突或结果未知，executed 仅兼容表示存在回执|
|proposals[].assessmentSource|SIGNED_QUERY 表示沿用最近查询，CURRENT_EVALUATION 表示当前申请的只读评估。旧版申请不调用当前评估器，查看 application 中实际存在的证据|

读这部分时注意：

- 同一份申请可以有多张再次确认凭证。只有回执实际使用的那张才与这次执行直接关联。`directConfirmationEventId` 只在该运行凭证直接确认当前申请时填写。其他确认见申请的 `confirmationEventIds`。
- 从某份结论进入时，只有明确引用它的回执才出现在上下文中。同申请的其他查询在 `application` 里查。
- 授权历史不会给 `backwardTrace` 增加关系。
- 顶层的 `originalRequest` 是最初原文，`version`、`authorization` 和 `proposals` 都是当前版本的口径。

设计见 [ADR 0057](../adr/0057-historical-authorization-context.md)。

## 授权、执行与对账状态

撤销和到期分别记录。`revoked` 只表示本版有撤销事件，`expired` 按平台查询时的时钟计算。

判断一份申请处于什么状态时，先从回执看 `executionBinding` 指向的结论，再看申请最近的签名结论和当前评估。例如签发时为 `TRUSTED`，之后授权被撤销，当前评估就是 `REVOKED`，两项会同时展示。

`receivedAfterRevocation` 按平台事件顺序说明回执是否在撤销之后收到。收件前已有撤销时，`reportedExecutionRelativeToRevocation` 再比较执行方自报的时间与撤销时间；其他情况为 `NOT_REVOKED_AT_RECEIPT`。自报时间不能证明实际的先后。没有回执时，执行结果就是未知，不能推断没有执行。

对账覆盖整个任务，切换历史授权不会缩小范围。`status` 说明整次读取的情况，`executors` 列出各执行方，`entries` 只包含核验通过后的逐项比较。

|字段|值|含义|
|---|---|---|
|status|NOT_CONFIGURED / INCOMPLETE|未配置任何执行方，或有执行方未能完成对账|
|executors[].status|NOT_CONFIGURED / UNAVAILABLE / FAILED|该执行方没有地址、暂不可用或响应核验失败|
|status、executors[].status|EMPTY / COMPARED|双方均无记录，或已完成比对。完成后仍需逐项核对差异|
|entries[].status|MATCH / MISSING / EXTRA|双方一致、执行方清单未找到平台回执、平台未找到执行方回执|

规则见 [ADR 0069](../adr/0069-status-semantics.md)。

## 判定、输入证据与完整性

**判定记录。** `events[].decision` 只出现在 `VERDICT` 上，把三种结果分开：

- `historicalVerdict` 是当时签名的结论。
- `historicalReplay` 用原规则和签发前的历史重算一遍。
- `currentPolicyOnHistoricalInputs` 用现行规则评估当时的输入，只在规则变过且能重算时出现。

`context` 保存评估时的检查点，`checks` 列出执行过、命中和跳过的规则。

**委派。** `events[].delegation` 出现在 `SUBGRANT` 上，给出直接上级、权限范围和有效期。`completeness.delegationEventIds` 沿起点调用使用的凭证列出委派链。

**输入证据。** `events[].inputEvidence` 出现在 `ACCEPT` 上，对照每个输入从签收、观察到使用和选择的记录。`CORROBORATED` 只说明输入内容得到佐证，`CONFLICTING` 表示记录之间有矛盾。`EXCLUDED` 要有完整覆盖才能得出，否则为 `UNKNOWN`。契约要求的证明缺失时，路径上会出现 `INPUT_PROOF`。

**完整性。** 事件报告的 `completeness` 从三个角度回答“证据够不够”：

|部分|范围|
|---|---|
|`path`|起点的因果路径，与 `backwardTrace.gaps` 同源|
|`authorizationScope`|同一授权版本的全部登记。`BLOCKING` 是实际阻塞，`EXEMPT_RETRY` 是已被成功重试取代，`OBSERVED` 是其余未解决项|
|`executionEligibility`|具体申请能否执行，附评估时间、规则摘要和阻塞事件。`CURRENT_TICKET` 表示评估了具体的执行登记，`CURRENT_REQUEST` 表示只评估申请。起点没有对应申请时为 `NOT_APPLICABLE`，旧授权版本为 `SUPERSEDED`|

主路径完整时申请仍可能不能执行，例如同一授权下还有一次调用没有确认收到。设计见 [ADR 0071](../adr/0071-evidence-replay.md)。

## 页面怎样使用报告

- 点击节点会更新地址中的 `event` 并请求新报告。详情里的“查看事件”只切换原件，不改变起点。同一任务内切换时，画布保留到新报告核验完成。
- 地址中的 `path` 只控制画布高亮和侧栏摘要，两者都取自当前报告的 `fieldGraph`。摘要按依赖层次排列，相邻两条之间不一定有直接引用。
- 完整依赖图的地址是 `/{taskId}?event=…&fieldEvent=…&field=…&node=…`。`event` 保留执行起点，`fieldEvent` 与 `field` 选定根字段，`node` 是正在查看的节点。
- 图中会保留明确标为 `UNUSED` 的输入，以及与主路径上同动作结果共享数据输入的未引用结果。它们只作提示，不算祖先。

交互设计见 [ADR 0064](../adr/0064-trace-workspace.md)。

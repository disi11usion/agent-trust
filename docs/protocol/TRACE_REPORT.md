# 追溯报告

平台从 PostgreSQL 复验整条任务历史，再从同一快照生成 `TraceReport`。查询不补签、不执行，也不会触发对账。

|要查什么|先看哪里|
|---|---|
|这笔付款用的哪份结论和授权|[执行依据](#执行依据)和[授权历史](#授权历史)|
|金额从哪一步开始变化|[字段来源](#字段来源)和[偏移分析](#偏移分析)|
|路径完整却无法执行|[同版授权的阻塞项](#判定输入证据与完整性)|

## 查询入口

|入口|提供方|返回|
|---|---|---|
|`GET /api/tasks/{id}/intent-view`、`/graph`|业务端|任务报告|
|`GET /trace-api/tasks/{id}/view`|追溯台|任务报告|
|`GET /trace-api/events/{id}/trace-report`|追溯台|以该事件为起点的报告，多出 `backwardTrace`、`authorizationContext`、`completeness` 和 `driftAnalysis`|

两站都向 `/v1/query` 读取。事件报告可加 `?fieldEvent={uuid}&field={name}`。省略 `fieldEvent` 时在起点查找。缺少查看 Cookie 返回 401，任务不属于当前用户或找不到事件、字段时返回 404。核验失败返回 422，依赖不可用返回 503，两站都清除旧结论。见[读取与复验](../architecture/SYSTEM_ARCHITECTURE.md#读取与复验)。

## 任务级字段

|字段|语义|
|---|---|
|`originalRequest`、`events`|最初原文与全部有序事件，补充原文按 REQUEST 保留|
|`declarations`|按版本保存签名声明和摘要，并注明是否扩权。计划和事实均为入口自述|
|`authorization`、`version`|当前授权及其有效期，附契约清单摘要。各次 AUTHORIZE 可回看旧授权|
|`integrity`|完整复验结果和历史摘要|
|`edges`|事件之间的父子、授权、数据和重试等关系|
|`events[].provided`、`used`、`selected`|转交、实际使用和选中的事件。编号不跨任务和授权|
|`events[].lineage`|字段的核验状态和来源，附可披露的当前值。敏感值隐藏|
|`proposals`|具体申请及其摘要，附评估结果、能否确认和是否已收到执行回执|
|`gaps`、`unused`|未解决的调用和未引用的成功结果，后者不影响结论|
|`missingAgents`、`extraAgents`|计划与实际的身份集合差异|
|`state`|等待、运行、结束或中断，独立于回执和可信结论|

可信结论说明评估时证据和授权满足条件。只有有效执行回执能证明执行方报告了执行。业务选择的评价只在教学案例里出现。

### 用户操作的证据强度

授权、再次确认和撤销都用 `userAction` 标明证据来源。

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
|`REQUEST_CONTEXT`、`AUTHORIZATION`|ROOT 关联补充请求，原文关联声明、声明关联授权，授权关联撤销或再次确认。跳过补充请求的历史尾指针|
|`RUN`、`CONFIRMS`|运行凭证绑定发起事件。确认关系只指向指定申请对应的 RECONFIRM。单查确认会追到申请，其他调用不会单靠共用凭证继承该申请|
|`INVOCATION`、`EXECUTION`、`QUERY`|同一次调用的登记、采集和结果相连。执行登记绑定唯一申请。查询同时连接登记和申请|
|`EXECUTION_BASIS`|回执明确引用的 VERDICT → EXEC_RESULT。每份回执恰好有一条，反查每层回执都会沿它回到执行依据|
|`PROVIDED`、`UNUSED`|登记转交的来源、在对应结果中未声明使用的来源。均不扩展祖先，缺少结果时不判定未用|
|`DATA`、`DECISION`、`SELECTED`|依次为签名结果声明的输入（回执取 requestId）、契约 decide 的输入和明确选中的输入。RETURN 对应的采集或决策标记共享该份结果的输入|
|`DELEGATION_PARENT`、`CREDENTIAL_USED`|授权或上级委派 → SUBGRANT → 登记起点。只沿实际使用的凭证回溯|
|`INPUT_RECEIVED`、`CONTEXT_OBSERVED`|来源 → 签收或观察。只供查阅，不扩展上游。由签收事件反查时沿 INVOCATION 回到登记|
|`RETRY_OF`|首次已签失败或无响应的原尝试关联重试，保留原登记|
|`ACKNOWLEDGEMENT`、`CONFLICT`|登记关联接收确认，申请关联冲突。只在从该记录回溯时沿边查源|

这些关系都是从签名事件推导出来的只读结果。声明使用或选中某份输入，不能证明智能体内部怎样思考。遍历算法见 [ADR 0053](../adr/0053-backward-trace-reconstruction.md)。

### 缺口

`backwardTrace.gaps` 列出未解决的登记、`MISSING` 来源和缺失的必要转交。无响应的调用到期后从 `PENDING` 变为 `UNKNOWN`。路径引用了合规重试的成功结果后，原调用不再构成路径缺口。已确认的失败和未引用的结果也不算缺口。

顶层 `gaps` 只统计当前授权下待核对的调用。两种缺口都不能代替对申请本身的评估。

### 事件行的附加字段

- `messageSigner` 是已核验的原始消息签名者，没有独立原件时为空。每个事件另有平台签名。`VERDICT` 上的智能体签的是查询，结论由平台签发。
- `declarationDigest` 是声明的摘要，`actionKind` 是登记的动作类型。

## 执行依据

一份申请可有多次登记，每次又可查询多次。查回执先看 `executionBinding.verdictEventId`。

|编号|能定位什么|
|---|---|
|`requestId`|一份 `EXEC_REQ` 申请，可能对应多次登记|
|`attemptId`|一次执行登记和票据，可能有多次查询|
|`nonce`|某次签名查询，重放同一原件会得到原答复|
|`conclusionId`|平台为一次答复分配的编号|
|`verdictEventId`|该答复在平台历史中的 `VERDICT` 事件|
|`executionId`|执行方报告的执行编号|
|`conclusionDigest`|回执引用的签名结论信封摘要，回执靠它找到唯一依据|

下例中最近一次查询是 V3，回执 E 实际引用 V2。短名代表 UUID，时间单位为毫秒。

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

完整签名信封的摘要必须在同次尝试中唯一匹配，否则整份报告返回 422 `UNTRUSTED_EVIDENCE`。按 `requestEventId` 查申请的全部回执，查不到只能说明尚未收到。撤销和到期不删除已有依据，后来的回执不属于结论的上游。接口不返回原始信封、票据或敏感参数。

每次执行登记用 `state` 表示核对进度。

|执行登记的 state|能由证据说明的事实|计入未解决登记|
|---|---|---|
|`EXECUTED`|本次尝试有有效回执|否|
|`REQUEST_RECEIPTED`|同一申请的另一尝试有回执，本次没有独立回执，也无法证明它是否收到过幂等重放|否|
|`AWAITING_RECEIPT`|申请尚无回执，本次至少有一份 TRUSTED，后来的否定或超时不能消除此状态|是|
|`REVIEWED`|有查询，未见可信结论或回执|否|
|`PENDING`|申请尚无回执，本次也没有查询|是|

设计见 [ADR 0054](../adr/0054-execution-verdict-binding.md)。

## 字段来源

`events[].lineage[]` 中，每行对应一个结果字段。例如，收款方原样复制自申请，`state` 可以是 `VERIFIED`，而最初的 `provenance.kind` 仍是 `CALLER_SUPPLIED`。

|字段|回答的问题|
|---|---|
|`origin`|契约规定这个字段怎样产生，取自该次授权冻结的契约。允许不写来源的字段记为 `undeclared`|
|`state`|上报值与直接依据是否一致。`VERIFIED` 只说明这一跳一致，其他取值是 `DECLARED`、`PARAMETER_DRIFT`、`EXTERNAL_UNTRUSTED` 和 `MISSING`|
|`transfer`|调用登记里实际转交的值是否等于上游原值，取 `MATCHED`、`DRIFT` 或 `MISSING`。只用于有唯一跨事件依据的复制或选择|
|`provenance`|实际值最早由谁签名提供。无法确认时 `kind` 为 `UNRESOLVED`，已知的预期来源另列在 `expectedProvenance`|

|`kind`|agentId 与 eventId 的含义|
|---|---|
|`CALLER_SUPPLIED`|签名调用的主体和 ACCEPT 事件，field 为 parameters 中的参数名|
|`SIGNED_WITNESS`|工具签名主体与承载嵌套签名回执的真实结果事件，field 为工具原字段|
|`AGENT_COMPUTED`|声明计算的主体及其结果事件，直接输入保留在该字段的 sources 中|
|`AGENT_GENERATED`|自行生成字段的报告主体及结果事件，包括执行方报告的执行编号|
|`EXTERNAL_UNTRUSTED`|声明外部信息的报告主体及结果事件，无法据此确认外部作者|
|`UNRESOLVED`|来源不唯一、没有声明、转交缺失或发生偏移，不指定原始主体|
|`SIGNED_FAILURE`|引用了已签名失败结果的 `error`，指向失败主体和失败事件|

复制或选择必须有唯一且实际使用的来源，转交和结果均一致才能继承。中断后再复制也不会恢复。计算、生成和外部声明停在当前结果。

敏感字段的 `actual` 为空，直接引用值显示为 `***`，改名复制后仍隐藏。`provenance` 不含值或原件。见 [ADR 0055](../adr/0055-field-provenance.md)。

### 必要转交

两端都签了同一个值，登记却没有记录这个字段的转交，证据仍然不完整。此时 `state=VERIFIED`、`transfer=MISSING`、`provenance.kind=UNRESOLVED` 会同时出现。

|上游原值|登记转交|签名结果|能得出什么|
|---|---|---|---|
|2|2|2|转交与结果一致|
|2|缺失|2|有缺口，没有偏移证据|
|2|缺失|3|缺口与结果变化并存，评估优先返回 `PARAMETER_DRIFT`|

在 `backwardTrace.gaps` 找到 `MISSING_TRANSFER` 后，用 `eventId` 与 `field` 定位目标结果和字段。`callEventId` 指向登记，`sourceEventId` 指向上游，`reference` 是契约中的来源引用。

平台只沿申请的实际依赖检查转交，旁支或无关字段不会让申请变得不完整。旧的 `TRUSTED` 结论和回执绑定保持原样，按现行规则重建时可以同时显示缺口。规则见 [ADR 0063](../adr/0063-transfer-integrity-and-historical-projection.md)。

## 字段依赖图

`fieldGraph` 保存全任务的直接依赖。页面从根字段反查可达部分。下例有一个计算输入，另一个输入缺失。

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

节点的 `eventId` 指向真实事件，`id` 只在本快照内有效。`position` 区分结果字段 `OUTPUT`、调用参数 `PARAMETER` 和嵌套工具回执字段 `WITNESS`。`OUTPUT` 节点的值和来源按 `eventId` 与 `field` 到 `lineage` 中查，不重复返回。`agentId` 是实际签名方，敏感节点不给明文。

边从依据指向结果，`kind` 标明依赖关系。

- `COPIED_FROM`、`SELECTED_FROM` 和 `COMPUTED_FROM` 对应契约中的复制、选中与计算。
- `CALL_PARAMETER` 指向调用参数，`WITNESSED_BY` 指向工具见证。计算引用参数时仍用 `COMPUTED_FROM`。

`meaning` 说明可信程度。`MATCHED` 表示本跳一致，但不能消除更早的缺口。`DECLARED` 只是声明输入，`CANDIDATE` 是未能确定的候选，`EXPECTED` 是已经中断的预期关系。

`issues` 指明目标字段、契约引用和原因，能定位时附来源事件。平台不会为缺失的来源编造节点。

|原因|说明|
|---|---|
|`MISSING_RESULT` / `MISSING_FIELD`|没有匹配的已用结果 / 匹配到的结果缺少该字段|
|`MISSING_PARAMETER` / `MISSING_SELF`|本次签名调用缺少参数 / 本结果未提供引用的字段|
|`AMBIGUOUS_COPY`|复制匹配多个候选，未确认唯一来源|
|`MISSING_TRANSFER` / `TRANSFER_DRIFT`|未转交字段 / 转交值偏移|
|`RESULT_DRIFT`|结果与直接预期不符|

重复 `from` 只生成一条依赖。复制匹配多个来源时只能列候选。计算可以汇合多个输入。`issues` 为空不代表公式正确或所有过程都已上报。见 [ADR 0056](../adr/0056-recursive-field-dependencies.md)。

## 偏移分析

`driftAnalysis` 只出现在事件报告中，指出当前执行点依赖的字段最早在哪里出现可观察的差异，又影响了哪些下游。带上 `fieldEvent` 和 `field` 时只查这个字段。

`outcome` 取决于上游原值、登记转交值与签名结果的差异。

|原值|转交|结果|outcome|含义|
|---|---|---|---|---|
|2|2|3|`CHANGED`|结果第一次不同|
|2|3|3|`REPEATED`|转交先变，结果沿用，只计一次变化|
|2|3|2|`RESTORED`|结果恢复原值，转交偏移仍保留|
|2|3|4|`CHANGED_AGAIN`|转交和结果各变一次，首次在转交|
|2|3|计算声明|`COMPUTED`|转交变了，无法判断计算结果是否受影响|
|2|3|尚无|`REGISTRATION_ONLY`|只有执行登记，没有结果可比|

例如，调高付款金额时，申请 #39 的 `amountMinor` 从 48600 变为 48900 分。转交值仍为 48600，因此第一次变化出现在结果。下面节选 `driftAnalysis`，短名代替 UUID。

```json
{
  "focusEventId": "e39",
  "firstDrifts": ["RESULT:e39:OUTPUT:amountMinor"],
  "observations": [{
    "id": "RESULT:e39:OUTPUT:amountMinor", "stage": "RESULT",
    "eventId": "e39", "signer": "PaymentAgent", "callEventId": "e38",
    "sourceEventId": "e36", "sourceField": "amountMinor",
    "resultEventId": "e39", "resultField": "amountMinor",
    "original": "48600", "forwarded": "48600", "actual": "48900",
    "sensitive": false, "outcome": "CHANGED"
  }]
}
```

|字段|含义|
|---|---|
|`roots`、`pathNodeIds`|定位根字段和偏移路径，原始关系见 `fieldGraph`|
|`firstDrifts`|各支路首次差异的标识。转交按事件和来源字段去重|
|`observations`|差异的三值、签名者和调用双方。`TRANSFER` 指登记，`RESULT` 指结果。敏感字段三值全空，缺转交时 `forwarded` 为空|
|`affectedFields`|同一字段可有多种影响。`CHANGED` 表示结果差异，`VALUE` 表示明确传递，`DECLARED` 表示声明依赖，`INTERRUPTED` 表示中断|
|`affectedCalls`、`affectedExecutions`|关联的登记和申请 ID。完整记录见 `application`，执行依据见回执的 `executionBinding`|
|`callDifferences`|尚未确认进入当前字段路径的转交差异。按事件和字段定位 `differences`|
|`boundaries`|路径中的缺失和歧义。只有明确差异才记入 `observations`|
|`unlocalizedVerdict`|结论提示参数不匹配，当前范围内无法定位字段或主体|

只分析同一任务和授权内的依赖。汇合时保留各支路的首次差异。偏移能定位签名声明，无法判定过错。见 [ADR 0058](../adr/0058-observable-drift.md)。

## 授权历史

`authorizationHistory` 列出各版授权，`authorizationContext` 只解释当前起点。第二版授权可能对应第三份声明。以实际引用为准，金额相同或时间接近都不足以识别申请。

|位置|依据和用途|
|---|---|
|`declarations[]`|保留签名声明原文，并补上声明事件、用户请求、授权和后续声明的事件引用。只记录声明时授权引用为空，expands 不能替代确认事件|
|`authorizationHistory[]`|按实际授权版本排列。authorizationId 和 authorizationEventId 分别为授权身份和签发事件，声明与请求通过 ID、版本和摘要定位。按授权事件取 grant、序号和事件时间，catalogDigest 对应该版本冻结契约|
|生命周期|授权、到期、撤销和后续授权的时间与事件分列。expired 是查询时点的派生标记，后续授权时间取后续事件 at。撤销与自然过期可以同时成立|
|版本统计|plan、called 等字段给出本版的计划与实际，unused 和 gaps 给出未引用结果和缺口，其余 `*EventIds` 列出本版的凭证、申请、回执和冲突。计划按实际授权声明，gaps 复用登记核对状态。差异不新增拒绝条件|
|`events[].effectiveAuthorizationVersion`|由明确关联恢复的归属，原 authorizationVersion 不变。未形成授权的声明不计入旧版。旧申请冲突可能记在新版本生效后，按父申请归属|
|AUTHORIZE / RECONFIRM 的 mandate|仅含 mandateId、expiresAt、confirmedRequestEventId、requestHash。授权首次签发的后两项为空。没有原始凭证或目标参数|
|ACCEPT 的 ticket|所属运行凭证的 mandateId、mandateEventId，以及签发和到期时间|
|EXEC_REQ 的 application|proposalCallEventId 是提出申请的登记。各次执行登记、结论、确认和冲突分别列出事件编号，receiptEventId 与 basisEventId 只来自已核验回执。申请摘要是该行 eventHash|
|`authorizationContext`|起点的授权依据和执行引用。用户原文用 userRequestEventId，执行申请用 executionRequestEventId。没有授权时只返回可确定的请求、声明和焦点引用|
|`proposals[].currentAssessment`|当前授权按现行规则的只读评估，不是签名或执行凭证|
|`proposals[].latestSignedAssessment`|最新签发的结论，可能为空，按 latestVerdictEventId 定位。回执依据单独看 executionBinding|
|`proposals[].executionStatus`|有签名回执、冲突或结果未知，executed 仅兼容表示存在回执|
|`proposals[].assessmentSource`|SIGNED_QUERY 表示沿用最近查询，CURRENT_EVALUATION 表示当前申请的只读评估。旧版申请不调用当前评估器，查看 application 中实际存在的证据|

同一申请可有多份确认。`directConfirmationEventId` 只在执行所用凭证直接确认当前申请时填写，其他确认见 `confirmationEventIds`。从结论进入时，只显示明确引用它的回执。授权历史不会增加追溯边。

`originalRequest` 是最初原文。顶层 `version`、`authorization` 和 `proposals` 反映当前版本。见 [ADR 0057](../adr/0057-historical-authorization-context.md)。

## 授权、执行与对账状态

撤销和到期分别记录。`revoked` 只表示本版有撤销事件，`expired` 按平台查询时的时钟计算。

判断一份申请处于什么状态时，先从回执看 `executionBinding` 指向的结论，再看申请最近的签名结论和当前评估。例如签发时为 `TRUSTED`，之后授权被撤销，当前评估就是 `REVOKED`，两项会同时展示。

`receivedAfterRevocation` 按平台事件顺序标记撤销后收到的回执。只有这种情况，`reportedExecutionRelativeToRevocation` 才比较执行方自报时间与撤销时间。其余为 `NOT_REVOKED_AT_RECEIPT`。自报时间无法证明实际先后，缺回执时执行结果未知。

对账覆盖整个任务，切换历史授权不会缩小范围。`status` 说明整次读取的情况，`executors` 列出各执行方，`entries` 只包含核验通过后的逐项比较。

|字段|值|含义|
|---|---|---|
|`status`|NOT_CONFIGURED / INCOMPLETE|未配置任何执行方，或有执行方未能完成对账|
|`executors[].status`|NOT_CONFIGURED / UNAVAILABLE / FAILED|该执行方没有地址、暂不可用或响应核验失败|
|`status`、`executors[].status`|EMPTY / COMPARED|双方均无记录，或已完成比对。完成后仍需逐项核对差异|
|`entries[].status`|MATCH / MISSING / EXTRA|双方一致、执行方清单未找到平台回执、平台未找到执行方回执|

规则见 [ADR 0069](../adr/0069-status-semantics.md)。

## 判定、输入证据与完整性

只有 `VERDICT` 带 `events[].decision`。读报告时要区分历史签名和两种重算结果。

- `historicalVerdict` 是当时签名的结论。
- `historicalReplay` 用原规则和签发前的历史重算一遍。
- `currentPolicyOnHistoricalInputs` 用现行规则评估当时的输入，只在规则变过且能重算时出现。

`context` 保存评估时的检查点，`checks` 列出执行过、命中和跳过的规则。

`SUBGRANT` 的 `events[].delegation` 记录直接上级、权限范围和有效期。`completeness.delegationEventIds` 沿起点调用使用的凭证列出委派链。

`ACCEPT` 的 `events[].inputEvidence` 可逐项核对签收、观察、使用与选择。`CORROBORATED` 只说明输入内容得到佐证，`CONFLICTING` 表示记录之间有矛盾。`EXCLUDED` 要有完整覆盖才能得出，否则为 `UNKNOWN`。契约要求的证明缺失时，路径上会出现 `INPUT_PROOF`。

事件报告的 `completeness` 分别说明路径、授权范围和执行资格。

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

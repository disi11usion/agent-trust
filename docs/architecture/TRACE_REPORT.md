# AgentTrust 自描述证据协议（v60）的 TraceReport

## 业务端签名确认

授权历史和反查上下文的 userAction 描述用户操作证据强度，取值为 CLIENT_SIGNED、PLATFORM_RECORDED 或 SUPERSEDED。客户端签名携带 clientId、messageDigest、issuedAt，旧任务三者为空，自动撤销只引用新授权确认摘要。授权历史另有 confirmations 和 revocationAction。原文、授权、执行申请、实际使用的凭证分别关联，不能用当前授权替代当时依据。

任务所有者通过 GET /api/tasks/{id}/graph、GET /api/tasks/{id}/intent-view 或 GET /trace-api/events/{id}/trace-report 读取相同的复验快照。最后一个入口设置 currentEventId 并附加 backwardTrace。任务查询不建反向索引。证据受损返回 422，依赖不可用返回 503，界面清除旧的可信展示。任务级接口只对当前所有者返回内容。

|字段|语义|
|---|---|
|originalRequest、events|最初原文与全部有序事件，补充原文按 REQUEST 保留|
|declarations|按版本保存签名声明、摘要、是否扩权。计划和事实均为入口自述|
|authorization、version|当前授权、清单摘要、有效期。各次 AUTHORIZE 可回看旧授权|
|integrity|完整复验结果和历史摘要|
|edges|父事件、授权、数据、决策和重试关系|
|events[].provided、used、selected|转交、实际使用、选中事件。编号不跨任务和授权|
|events[].lineage|字段、核验状态、可披露的当前值与来源，敏感值隐藏|
|proposals|具体申请与摘要、评估、能否确认、是否已收到执行回执|
|gaps、unused|未解决的调用和未引用的成功结果，后者不影响结论|
|missingAgents、extraAgents|计划与实际的身份集合差异|
|state|等待、运行、结束或中断，独立于回执和可信结论|

复验区分三类事实。可信结论说明证据和授权满足条件。已执行需要有效的独立执行回执。业务解释仅用于独立教学案例，实际工作台只展示候选和引用关系。平台不输出意图是否满足的字段。

## 工作台的字段摘要

调用图的 `path` 参数只控制当前报告的展示。以 `currentEventId` 和字段名为根，画布高亮与侧栏摘要共享 `fieldGraph` 子图。按依赖层次从上游列到当前值，同一层可有多个并列输入。摘要不推断相邻条目之间存在直接引用。转交缺失、偏移和多候选保留提示，敏感值保持隐藏。完整依赖图使用 `fieldEvent` 和 `field` 查询并逐边展示。

## 事件级反向追溯

`GET /trace-api/events/{eventId}/trace-report` 接受事件 UUID，追溯台从查看 Cookie 读取用户摘要。不存在或属于其他浏览器的事件返回 404，缺少查看 Cookie 时追溯台返回 401。读取与任务接口共用一次只读、可重复读的历史复验。TaskQueryService 在事务内调用 EvidenceJournal.load。任务头、事件及原件、契约、盐、授权分五次查询。事件定位另计一次。报告生成和字段切换对应的单次请求都不逐节点查询数据库。必须先通过事件链、签名原件、契约、授权和已配置锚点检查。接口不对账、不补签、不执行。

- `backwardTrace.focusEventId` 等于 `currentEventId`，类型见 `focusEventType`。每个 ID 都能在同份 `events` 中找到。
- `ancestorEventIds` 只含经语义边反向可达的上游，不含起点。`supportingEventIds` 是同次登记的其他确认、查询、结果、采集记录或相关冲突，可晚于起点。`sideBranchEventIds` 是其余事件，包含未采用的输入、其他授权下的调用、后续操作和运行结束等。三组按事件序排列，与起点互斥且覆盖全历史。
- `relations[]` 为支持切换旁支展示，覆盖该快照所有语义边。每条用 `source`、`target`、`kind` 表示，方向为上游到下游。同一对事件可有多种关系。只看主链时限于起点与祖先，不能把全部关系当作目标的原因。顶层 `edges` 保留任务视图的父边等旧语义。
- `backwardTrace.gaps[]` 按 `eventId` 与 `reason` 列出主路径及起点当前的未解决登记、MISSING 来源和必要转交缺失。未响应到期后 PENDING 会变为 UNKNOWN。若该路径采用了合法重试的成功返回，不再将此前沉默计入路径缺口。已确认的失败和未使用结果本身都不算缺口。顶层 gaps 使用当前授权的登记口径。两者都不代替原申请评估。
- 事件行补充 `messageSigner`（已核验的原始消息主体，无独立原件则为空）、声明的 `declarationDigest` 和登记的 `actionKind`。每个事件另有平台签名保护。VERDICT 上的智能体签名的是查询，结论由平台签发。按原规则隐藏敏感字段。历史授权从路径上的 AUTHORIZE 查看，顶层授权和 proposals 保持现有当前版本口径。

|关系|依据和遍历规则|
|---|---|
|REQUEST_CONTEXT、AUTHORIZATION|ROOT 关联补充请求，原文关联声明、声明关联授权，授权关联撤销或再次确认。跳过补充请求的历史尾指针|
|RUN、CONFIRMS|运行凭证绑定发起事件。确认关系只指向指定申请对应的 RECONFIRM。单查确认会追到申请，其他调用不会单靠共用凭证继承该申请|
|INVOCATION、EXECUTION、QUERY|登记、采集和结果按同次调用相连。执行登记绑定唯一申请。查询同时连接登记和申请|
|EXECUTION_BASIS|回执明确引用的 VERDICT → EXEC_RESULT。每份回执恰好有一条，反查每层回执都会沿它回到执行依据|
|PROVIDED、UNUSED|登记转交的来源、在对应结果中未声明使用的来源。均不扩展祖先，缺少结果时不判定未用|
|DATA、DECISION、SELECTED|签名结果声明的输入（回执取 requestId）、契约 decide 的输入、明确选中的输入。RETURN 对应的采集或决策标记共享该份结果的输入|
|DELEGATION_PARENT、CREDENTIAL_USED|授权或上级委派 → SUBGRANT → 登记起点。只沿实际使用的凭证回溯|
|INPUT_RECEIVED、CONTEXT_OBSERVED|来源 → 签收或观察。只供查阅，不扩展上游。由签收事件反查时沿 INVOCATION 回到登记|
|RETRY_OF|首次已签失败或无响应的原尝试关联重试，保留原登记|
|ACKNOWLEDGEMENT、CONFLICT|登记关联接收确认，申请关联冲突。只在从该记录回溯时沿边查源|

事件关系是证据的只读投影。一次调用可以产生多个 VERDICT，回执引用的一份进入主路径，同次其他查询作为辅助事实。可信结论不证明执行，签名回执只证明执行方报告的事实。没有回执时不能断言一定没有执行。声明使用、选择也不证明内部思考过程。详见 [ADR 0053](../adr/0053-backward-trace-reconstruction.md)。

## 判定、输入与完整性

- `events[].decision` 只在 VERDICT 上。historicalVerdict 读取已验平台原件，context 来自同一检查点。checks 给出已查、命中、跳过规则和证据 ID。historicalReplay 使用原规则和签发前历史。仅在规则改变且可重算时附 currentPolicyOnHistoricalInputs。原签名输出、最新查询、回执绑定和 proposals.currentAssessment 各自保留。
- `events[].delegation` 列出 SUBGRANT 的直接父级、主体、权限、时限和凭证摘要。completeness.delegationEventIds 沿焦点调用查找，数据来自另一委派时，沿数据边可独立查看提供方凭证。
- `events[].inputEvidence` 位于 ACCEPT，列出来源、字段、签收、观察、结果、使用与选择。EXCLUDED 只来自完整覆盖，UNKNOWN 保留未知。CONFLICTING 表示已有明确矛盾。CORROBORATED 只说明该项输入内容得到佐证。执行回执直接绑定申请，不补造 used 声明。缺少必要证明在路径上产生 INPUT_PROOF。
- 事件查询附 `completeness`。path.issues 与 backwardTrace.gaps 同源。authorizationScope.issues 按焦点授权版本列出登记、尝试、调用双方、原因和是否在路径上。BLOCKING 为实际阻塞，EXEMPT_RETRY 为路径采用成功重试，OBSERVED 为其余未解决项。executionEligibility 给出评估时间、规则摘要、来源和阻塞引用。CURRENT_TICKET 纳入具体执行登记，CURRENT_REQUEST 评估申请。无申请为 NOT_APPLICABLE，旧版本为 SUPERSEDED，不套用新授权。VERDICT 和回执另列当时的签名结论与时点。

## 精确执行依据（EVID-69）

三个报告入口都返回以下事件字段。只有事件报告附带 backwardTrace。下面用短名代替 UUID，摘要作截断示意，时间为毫秒。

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

- `latestVerdictEventId` 只指向同申请最后一份查询，没有查询时为空。原 `proposals[].assessment` 保留已有展示口径，存在冲突时使用评估器。它们都不决定回执的执行依据。
- `conclusion` 来自验过签的结论，结合事件的 action、attemptId、authorizationVersion、agentId、output 阅读。执行编号沿用回执公开的 content.executionId。反查引用某结论或申请的回执时，分别按 executionBinding.verdictEventId 或 requestEventId 定位。未找到只表示目前没有收到相应回执。
- 回执与结论在同次尝试中绑定，要求唯一匹配完整原始签名信封摘要。缺失、歧义或绑定复验失败时，整个报告按原有 422 UNTRUSTED_EVIDENCE 处理。接口不返回原始信封、调用票据或敏感参数。
- 申请评估、当前授权、后续冲突及执行时的结论分开显示。撤销或有效期过去均不删除既有执行依据。详情可正向跳转到回执，但从结论反查上游时，后来的回执不会变成祖先。

|执行登记的 state|能由证据说明的事实|计入未解决登记|
|---|---|---|
|EXECUTED|本次尝试有有效回执|否|
|REQUEST_RECEIPTED|同一申请的另一尝试有回执，本次无独立回执，无法证明是否曾收到幂等重放|否|
|AWAITING_RECEIPT|申请尚无回执，本次至少有一份 TRUSTED，后续否定或超时不能消除此状态|是|
|REVIEWED|有查询，未见可信结论或回执|否|
|PENDING|申请尚无回执，本次也没有查询|是|

详见 [ADR 0054](../adr/0054-execution-verdict-binding.md)。申请幂等、可信承诺占位、执行次数和拒绝顺序沿用原规则。

## 字段产生方式、本跳核对和原始来源（EVID-70）

三个报告入口共用 `events[].lineage[]`。示意中的事件短名在真实响应中是 UUID。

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

- origin 来自该次授权冻结的动作契约，保留 copied、selected、witnessed、generated、computed 和 external。可省略来源的查询或决策字段用 undeclared。
- state 沿用 Review.Finding。VERIFIED 仅说明本跳与直接依据一致，其他结果仍是 DECLARED、PARAMETER_DRIFT、EXTERNAL_UNTRUSTED 或 MISSING。sources 保留直接引用，不能用它替代原始来源。
- transfer 只用于有唯一跨事件字段依据的复制或选择。MATCHED 表示签名调用中实际转交的对应字段等于上游原值，DRIFT 表示不同，MISSING 表示未转交该字段。不适用时为空。登记 drift 和 differences 保留已有语义。新评估的完整性规则见下文。
- provenance 指实际值的来源。无法确认时 kind 为 UNRESOLVED，主体、事件和字段均为空。因偏移或转交缺失中断且已知预期来源时，另用 expectedProvenance 表示。后续逐字复制仍不能为来源中断的值恢复证明。

|kind|agentId 与 eventId 的含义|
|---|---|
|CALLER_SUPPLIED|签名调用的主体和 ACCEPT 事件，field 为 parameters 中的参数名|
|SIGNED_WITNESS|工具签名主体与承载嵌套签名回执的真实结果事件，field 为工具原字段|
|AGENT_COMPUTED|声明计算的主体及其结果事件，直接输入保留在该字段的 sources 中|
|AGENT_GENERATED|自行生成字段的报告主体及结果事件，包括执行方报告的执行编号|
|EXTERNAL_UNTRUSTED|声明外部信息的报告主体及结果事件，无法据此确认外部作者|
|UNRESOLVED|来源不唯一、没有声明、缺少转交或发生偏移等情况，不指定原始主体|

来源元数据不含值、原件和凭证。敏感字段 actual 为空，直接引用值掩码为 `***`，即使通过明确的复制关系改名也继续隐藏。事件的签名主体仍看 messageSigner，例如询价智能体签名的结果里可以包含另一主体签名的工具回执。原件复验失败仍拒绝整份报告。[ADR 0055](../adr/0055-field-provenance.md)

## 必要转交与历史投影（EVID-79）

[ADR 0063](../adr/0063-transfer-integrity-and-historical-projection.md) 修订 ADR 0055。一次复制可同时满足 state=VERIFIED、transfer=MISSING、provenance.kind=UNRESOLVED。缺失本身不生成偏移。若结果确实改变，RESULT_DRIFT 和缺口并存，执行评估保留 PARAMETER_DRIFT 的优先级。计算输入逐边检查，计算主体和公式未经核验的边界不变。

- 事件报告的 backwardTrace.gaps 中，MISSING_TRANSFER 的 eventId 指产生该字段的结果，callEventId 指登记，sourceEventId 指上游，field 是目标字段，reference 是契约中的源引用。不同字段可以属于同一次登记。没有附带三值。fieldGraph.issues 按字段列出问题，driftAnalysis.boundaries 只含分析范围内的边界。
- 任务顶层 gaps 和各版本 gaps 仍只统计待核对的调用。完整任务页在所选版本内另计转交缺口。旧 TRUSTED 及回执绑定只读保留，当前重建可以同时显示缺口。新评估沿实际依赖逐项检查，不能从无关字段或旁支推断申请不完整。
- 事件追溯页保留完整时间线，依据 authorizationContext 和 effectiveAuthorizationVersion 找到对应的 authorizationHistory。授权节点按 authorizationEventId 分组，声明和请求仅在绑定唯一且同属主路径或同属旁支时折叠。无授权时不套用最新版统计。
- unused 属于指定版本。UNUSED 只指某个接收结果没有声明使用该输入。图中额外保留明确未用的输入，以及与主路径中同动作结果共享实际数据输入的本版未引用结果。两者都不扩大祖先集合或偏移传播。完整任务切换版本时仍使用 versionView。
- [ADR 0064](../adr/0064-trace-workspace.md) 更新 ADR 0063 的第 7 条。点击节点或在节点上按 Enter、空格，都会更新 event 并向平台请求新的反向追溯报告。详情中的查看事件和 inspect 只定位原件。同一任务内切换已知事件时，当前画布保留到新快照复验完成，等待较久时显示提示。图、详情、授权和偏移取自同一份报告。新开链接、切换任务、进入字段页和复验失败时不复用旧画面。

## 递归字段依赖（EVID-71）

任务和事件报告都带有一个 fieldGraph。复用报告的 taskId、integrity.historyHash 和授权版本，没有单独的图数据库或第二次查询。字段图按全任务建立直接引用，选择任一结果字段后仅显示反向可达部分。API 仍可只传事件编号。需要校验字段存在时，可请求 `GET /trace-api/events/{id}/trace-report?fieldEvent={uuid}&field={name}`。省略 fieldEvent 时默认在起点事件查找。不存在或不属于本任务的结果字段返回 404，已有所有者检查和不可信证据拒绝规则不变。

以下片段用短名代替 UUID，仅说明格式。示例中的计算声明有一个实际输入，另一个输入缺失。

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

**节点。** id 是本快照内的图键，eventId 才是实际事件 UUID。OUTPUT 的公开值、origin、state、provenance、expectedProvenance 和 transfer 按 eventId 与 field 从原 lineage 取得，不重复序列化。PARAMETER 指向 ACCEPT，WITNESS 指向携带嵌套工具回执的结果事件。后两者的 agentId 为实际签名方，value 只含已可披露的引用值。敏感节点不提供明文。

**边。** 方向从依据指向结果。kind 为 COPIED_FROM、SELECTED_FROM、COMPUTED_FROM、CALL_PARAMETER 或 WITNESSED_BY。计算引用参数时用 COMPUTED_FROM，源位置为 PARAMETER。self 连接同一事件的两个不同字段。meaning 区分 MATCHED 本跳一致、DECLARED 声明输入、CANDIDATE 候选未定、EXPECTED 已中断的预期关系。reference 保留契约写法，跨事件另列转交核对。MATCHED 不消除更早的缺口。

**问题。** 每项关联目标图键、契约引用、可定位时的来源事件和原因。没有真实来源的地方不创建节点或事件。

|原因|说明|
|---|---|
|MISSING_RESULT / MISSING_FIELD|没有匹配的已用结果 / 匹配到的结果缺少该字段|
|MISSING_PARAMETER / MISSING_SELF|本次签名调用缺少参数 / 本结果未提供引用的字段|
|AMBIGUOUS_COPY|复制匹配多个候选，未确认唯一来源|
|MISSING_TRANSFER / TRANSFER_DRIFT|未转交字段 / 转交值偏移|
|RESULT_DRIFT|结果与直接预期不符|

在追溯台 `/{taskId}?event=…&fieldEvent=…&field=…&node=…` 中，event 保留关键执行点，fieldEvent 与 field 选择结果根字段，node 是当前查看的可达节点。字段缺失、无效引用、环或复验失败不会沿用旧图。案例和工作台均使用后端的关系，界面只筛选、分层和定位。图的可达 issues 为空只表示没有发现所列缺口，不能证明计算、业务或未上报的过程。

## 多轮授权与关键执行点（EVID-72）

原有三个所有者接口继续返回同一复验快照。任务与事件报告新增 authorizationHistory 及事件引用，事件接口另附 authorizationContext。以下短名代替 UUID，省略其他字段，序号取自多轮采购实测。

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
|declarations[]|签名声明原文保留 version、supersedes、reason、requestedGrant。新增 eventId、userRequestEventId、authorizationEventId、supersededByEventId。只记录声明时授权引用为空，expands 不能替代确认事件|
|authorizationHistory[]|按实际授权版本排列。authorizationId 和 authorizationEventId 分别为授权身份和签发事件，声明与请求通过 ID、版本和摘要定位。按授权事件取 grant、序号和事件时间，catalogDigest 对应该版本冻结契约|
|生命周期|authorizedAt、expiresAt、revokedAt、revocationEventId、successorEventId 分列。expired 是查询时点的派生标记，后续授权时间取后续事件 at。撤销与自然过期可以同时成立|
|版本统计|plan、called、missingAgents、extraAgents、unused、gaps、eventIds、mandateEventIds、proposalEventIds、receiptEventIds、conflictEventIds。计划按实际授权声明，gaps 复用登记核对状态。差异不新增拒绝条件|
|events[].effectiveAuthorizationVersion|由明确关联恢复的归属，原 authorizationVersion 不变。未形成授权的声明不计入旧版。旧申请冲突可能记在新版本生效后，按父申请归属|
|AUTHORIZE / RECONFIRM 的 mandate|仅含 mandateId、expiresAt、confirmedRequestEventId、requestHash。授权首次签发的后两项为空。没有原始凭证或目标参数|
|ACCEPT 的 ticket|mandateId、mandateEventId、issuedAt、expiresAt。登记行已有 attemptId、调用方、接收方及状态|
|EXEC_REQ 的 application|proposalCallEventId 是提出申请的登记。executionCallEventIds、verdictEventIds、confirmationEventIds、conflictEventIds 保留各次事实，receiptEventId 与 basisEventId 只来自已核验回执。申请摘要是该行 eventHash|
|authorizationContext|焦点的授权、声明、用户请求、登记、运行凭证与执行引用。用户原文用 userRequestEventId，执行申请用 executionRequestEventId。没有授权时只返回可确定的请求、声明和焦点引用|
|proposals[].currentAssessment|当前授权按现行规则的只读评估，不是签名或执行凭证|
|proposals[].latestSignedAssessment|最新签发的结论，可能为空，按 latestVerdictEventId 定位。回执依据单独看 executionBinding|
|proposals[].executionStatus|有签名回执、冲突或结果未知，executed 仅兼容表示存在回执|
|proposals[].assessmentSource|SIGNED_QUERY 表示沿用最近查询，CURRENT_EVALUATION 表示当前申请的只读评估。旧版申请不调用当前评估器，查看 application 中实际存在的证据|

从回执进入，verdictEventId 来自 A2。以某份结论为起点时，仅明确引用它的回执才出现在上下文中；同申请的其他查询通过 application 查阅。以申请为起点时，callEventId 和 mandateEventId 解释提出申请时的调用，后续各次执行登记另列。directConfirmationEventId 只在该运行凭证直接确认当前申请时填写，其他确认记录见申请上的列表。

顶层 originalRequest 保留最初原文，version、authorization、revoked 和 proposals 仍用于当前版本。当前的计划差异使用实际生效声明；尚无授权时保留原先的待确认计划展示。历史时间线不会给 backwardTrace 添加边。执行方报告的 executedAt 与平台收件 at 分列，afterRevocation 只比较同版撤销和收件的事件顺序。

**字段图兼容修复。** FAILURE 节点以真实失败事件、error 和签名主体定位错误码。复制得到的来源可为 SIGNED_FAILURE，计算引用仍为声明。重复 from 在图上只产生一条相同依赖，缺少对应输入时仍报告 MISSING。旧 VERDICT 和旧信封不改写，修复后现场重新评估时不再因输入声明重复而单独判缺口。

[ADR 0057](../adr/0057-historical-authorization-context.md) · [阅读实例](../learning/43-historical-authorization-context.md)

## 首次偏移和下游影响（EVID-73）

`GET /trace-api/events/{id}/trace-report` 新增 driftAnalysis。任务级 graph 和 intent-view 不附带这项计算。传 `?fieldEvent={uuid}&field={name}` 时只反查该字段，原焦点仍由路径中的 id 确定。省略 fieldEvent 时使用焦点事件。字段必须属于当前任务的已复验结果。服务端在同一份历史内复用 backwardTrace、authorizationContext、fieldGraph 和 executionBinding，不请求新证据。

一次调高付款金额的真实模拟返回节选。为方便对照，以下将 UUID 缩写成对应事件序号，省略无关字段。金额使用最小单位字符串。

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
|observations|直接依据、签名主体、登记、尝试、接收方、上报主体和三值。TRANSFER 指登记，RESULT 指结果。敏感三值全为空，缺少转交记录时 forwarded 为空|
|affectedFields|每个可达字段与影响类型的组合。CHANGED 是结果差异，VALUE 是可确认的值传递，DECLARED 是声明依赖，INTERRUPTED 是中断边界。多种路径可以到达同一节点|
|affectedCalls、affectedExecutions|关联的登记和执行申请事件 ID。查申请的 application 获取全部执行登记、结论、冲突和回执，实际依据取回执 executionBinding。未收到回执不能推断一定未执行|
|callDifferences|可在相关调用中观察到、但未确定进入当前字段路径的转交差异。按事件和字段定位已有 differences|
|boundaries|当前路径涉及的字段问题，含缺失、歧义和偏移。只有明确差异产生 observation|
|unlocalizedVerdict|已有结论指出参数不匹配，但该分析范围没有可确定的字段偏移。不能凭原因码指认主体或字段|

outcome 区分结果单独改变 CHANGED、转交改变后沿用 REPEATED、恢复原值 RESTORED、结果又一次改变 CHANGED_AGAIN、仅有计算声明 COMPUTED 和只观察到执行登记 REGISTRATION_ONLY。三值只是原件的可披露投影，敏感比较在脱敏前完成。

R8 修正了 RECONFIRM 焦点的直接执行引用。若回执的实际执行票据来自另一张凭证，当前确认的 callEventId、verdictEventId 和 receiptEventId 为空。同一申请的全部 confirmationEventIds 及其执行记录不变。

## EVID-85 · 授权、执行与对账状态

授权到期和撤销分别记录。签名历史、当前评估、收件顺序与报告执行时间各有来源，缺少回执时执行结果未知。 详见 [ADR 0069](../adr/0069-status-semantics.md)。

## EVID-86 · 教学案例与真实追溯分开

首页和规则教学保留业务解释。真实订单与追溯工作台只展示签名候选、选择、引用、授权与执行证据。 详见 [ADR 0070](../adr/0070-evidence-only-workspace.md)。

### 状态读取示例

从回执出发核对 executionBinding 指向的结论，再按申请查最新签名与当前评估。举例，签发时为 TRUSTED，之后撤销授权，当前评估为 REVOKED，两项同时展示。若收件前已有撤销，再比较自报时间与撤销时间。没有撤销或收件后才撤销时，回执保留 NOT_REVOKED_AT_RECEIPT。

对账接口的 status 表示整次读取情况。executors 列出各方状态，entries 只包含完成核验后的逐项比对。二者覆盖整个任务，切换查看历史授权不会缩小对账范围。

|字段|值|含义|
|---|---|---|
|status|NOT_CONFIGURED / INCOMPLETE|未配置任何执行方，或有执行方未能完成对账|
|executors[].status|NOT_CONFIGURED / UNAVAILABLE / FAILED|该执行方没有地址、暂不可用或响应核验失败|
|status、executors[].status|EMPTY / COMPARED|双方均无记录，或已完成比对。完成后仍需逐项核对差异|
|entries[].status|MATCH / MISSING / EXTRA|双方一致、执行方清单未找到平台回执、平台未找到执行方回执|

# 追溯 API 和报告

## EVID-59 · 排期

BOOK_MEETING 的申请在 run.requestId，评估在 run.assessment。运行声明 COMPLETED 仍可能对应 DENIED。请检查 run.executions 中的预订观察和 EXEC_RESULT 的 bookingId。没有公共时段、日历无效时没有申请，可用 FAILURE 的事件编号读取报告。run.gaps 保留错误和未配对的调用。旧 internal 写入口统一返回 409 RULES_CHANGED。

## EVID-58 · 申请、结论和执行分开看

图的 run.state 沿用原四值。下单仍看 requestId、requestHash、assessment。付款另看 paymentRequestId、paymentAssessment。mandateId 和 purpose 区分当前运行，PAYMENT_CONFIRM 不产生新版授权。POST /api/events/{id}/execute 对版本 58 的 PAY 只签发付款凭证。已观察到合法付款则返回 completed=true 和 executionId。

run.executions 按申请列出 PROPOSED、DENIED、NEEDS_APPROVAL、AWAITING_RECEIPT、EXECUTED 或 MISMATCH。使用 verdictId、resultId 定位具体证据。executedAt 为商户声明的毫秒数，observedAt 为平台观察时间，afterRevocation 标识撤销后到达。撤销后若仍有可信结论缺回执，run.possiblyExecuted 保持为真。图不可信时最多按当前凭证显示临时状态和到期时间，隐藏评估与执行观察，不能用历史状态授权。

读报告时按申请当时的输入重建评估。随后到达的确认可以证明对应输入已送达，不能让新的申请倒灌到旧决定。签发时还检查当前未解决调用。重复商户查询可能对应多条 VERDICT，执行核对沿 EXEC_RESULT 的父边定位首次真正使用的那条。商户清单有记录、平台缺回执时对账给出 PLATFORM_MISSING，只读操作不补写。

## EVID-57 · 运行与评估分开读取

外部任务图的 integrity.trusted 为 false 时，先展示 integrity.unverifiedSegments 的核验问题。事件与边仅供持有者排查。run 可缺省，存在时以 UNTRUSTED_EVIDENCE 标记缺口，状态不作为可信结论，不提供申请入口。详见 [ADR 0040](../adr/0040-external-procurement.md)。

确认与补充确认在 external 返回 taskId、version、expiresAt（毫秒）和 mandate（Base64 信封）。工作台提交凭证后读取 GET /api/tasks/{id}/graph。确认后图增加 run 对象，含版本、期限、状态、编排方的 outcome 与 reason、缺口 gaps、各次调用 callStates，以及当前申请的 requestId、requestHash 与只读 assessment。未出现下单申请时不生成下单评估。仅查询时以最新比价结果独立核对商户完整性。已结束但仍有可配对调用的图，在原凭证有效期内继续轮询。过期、撤销、不可配对或已一致时停止。

记录 REVOKE 后为 REVOKED，有 RUN_END 为 ENDED，其余按用户凭证期限区分 RUNNING 和 INTERRUPTED。只读查询不追加事件。报告复验全任务快照，尝试配对按授权分开，v1 的申请与 v2 的金额来源分别追溯。外部文本单独记录为 EXTERNAL_UNTRUSTED，接触文本与引用字段分别检查。受理、回执、角色签名和历史评估都不能作为付款权限。

仅本机使用。首次 POST /api/tasks 发放 HttpOnly、SameSite=Strict 的随机持有者 Cookie，接口按其摘要限定任务。浏览器保留 Cookie 七天。丢失后不能恢复访问。无企业登录和用户目录。不要公开暴露。开发服务器通过同源 /api 代理访问后端。

|接口|用途|
|---|---|
|POST /api/tasks|originalRequest 由“比较两家商户，”或“比较三家商户，”加模板后缀组成。返回 task、intent、version、actions|
|GET /api/tasks|该主体最近 100 项任务。paid 取自付款台账，区分已比价和已付款|
|POST /api/tasks/{id}/confirm|提交 version=1 与 inputs 模拟输入枚举。确认后并行采购、下单校验，允许时返回 paymentRequestId。正常仅查询返回比价 RETURN 的 eventId，assessment 为空|
|POST /api/tasks/{id}/recover|同 confirm 的持有者和请求体，仅恢复已签受理。竞争时 409，重放时 replay=true。普通 confirm 同参重发等待原结果，变参冲突。执行中撤销后返回 409 REVOKED，有效租约下 recover 返回 409 IN_FLIGHT|
|POST /api/tasks/{id}/approve|仅 WAITING_APPROVAL，提交 version=2、原下单 eventId 与 report.requestHash。成功换版后返回新下单结果，可能被重验拒绝|
|POST /api/tasks/{id}/revoke|按 version 撤销未付款授权，缺省只针对 v1。等待确认时撤销转 CANCELLED|
|POST /api/events/{id}/analysis|显式追加本地 Mock 的历史复核建议，返回绑定的 snapshot 和 suggestion。只读模式拒绝，见 [AI-24](AI_INTEGRATION.md)|
|POST /api/events/{id}/execute|只接受本人 PAY 事件。首次成功返回 receipt，同一事件重放返回同一 receipt|
|GET /api/tasks/{id}/checkpoint|持有者只读核验完整主链，返回 line 供独立保管，不签发、不更新锚点|
|GET /api/tasks/{id}/calls|按持有者只读核验各次受理和重试，含未完成尝试。见 [RECOVERY-20](#recovery-20)|
|GET /api/tasks/{id}/graph、events、decisions|最新历史、事件或落库决策。graph 含全量有类型依赖。待首次授权时还返回 proposal，供刷新后恢复摘要|
|POST /api/events/{id}/reconstruct、GET /api/events/{id}/trace-report|从库中重建同一份报告。两者都不执行下单或付款|

模板后缀可选“购买最低价的同款机械键盘，预算500元”（金额为 1 到 9999999 整数元）、“仅查询同款机械键盘价格”、“同款机械键盘，合理就行”。仅查询支持 STANDARD 正常完成或 ATTEMPT_ORDER 触发 S2。合理就行可选 STANDARD 或 REPRICE_ON_APPROVAL，后者 v2 的 B 降价。确认后模拟输入取自已签 VERDICT。普通查询没有 EXEC_REQ，请查看 graph。

审批请求示意如下。占位值来自待确认事件的只读报告。审批入口不接收业务参数。过期、错版本、错摘要或重复审批返回 409。若确认合法但重新采价与候选不同，返回 HTTP 200 和 DENY，保留本次裁决。

```json
{"version":2,"eventId":"<report.currentEventId>","requestHash":"<report.requestHash>"}
```

Review.report 的时间线和 fullGraph 截止到所选请求。causalNodes 与 causalGraph 为因果子图，sideBranches 为差集。图按 kind 投影得到委托、调用、数据与决策视图。retryHistory、taskEvolution、participants 和 parameterLineage 通过 ID 引用事件。requestHash、evidenceSnapshot 绑定命令和顺序前缀。签名、内容、全序摘要、结构各有独立状态。businessCompleteness 与 missingEvidence 单独返回。

COMPLETE 表示能恢复必要事实，仍可因错误选择而 DENY。PARTIAL 表示必要业务证据缺失。INVALID 表示结构或密码学失败。无法解析的载荷返回 HTTP 422，数据库故障返回 5xx，调用中断返回 503，未形成申请的全部工具失败以任务 FAILED 表示。归属不符为 404，重复或非法状态转换为 409。

historicalAssessment 按历史请求重算，firstDeviation 仅在有可定位事件时给出。recordedDecision 为原始决策行，recordedDecisionStatus 独立核对后续已签 VERDICT 的 ID、命令摘要、结果和主因。authorizationActiveNow 是当前授权时间和撤销检查。requestPreview 用领域声明的请求字段（采购为六项付款字段）对照上游判断，不能作为付款凭证。发生撤销时历史判断可保持 ALLOW，实际网关仍然拒绝。

## 历史与后续分界

- report.current 复用完整事件表达目标、角色、操作和序号。root、authorization 保存原文、匿名持有者、已确认范围和时效。evidenceSnapshot 是截止申请的历史摘要。会话持有者与真实个人身份不可等同。
- parameterPaths 按字段提供从来源到申请的事件 ID。值、转换和验证见 parameterLineage，按 ID 与执行时间线关联。maximumBudget 是授权约束，不能伪造 DATA 边。
- Review.execution 只报告所选请求后续的 PROPOSED、WAITING_APPROVAL、BLOCKED、COMMITTED 或 UNKNOWN。verdictId、resultId 和 resource 定位裁决、结果和匹配的订单或回执。fullHistoryVerified 表示全图结构和证明核验，gaps 还可列出台账不匹配或未配对记录。全图损坏不允许用前缀证明后续写入。当前授权状态独立查询，不能用作执行许可。
- 原 /api/tasks/{id}/diagnostics 和 reference 已移除。客户端通过 graph 选 EXEC_REQ 或 FAILURE，再查询 trace-report。正常仅查询且无失败时只提供日志。schema 1 旧任务保留读取，普通写入无法恢复旧流程。公钥验证模式拒绝业务写入。

## Phase 4 的只读契约

- `GET /api/events/{id}/trace-report` 和 `POST /api/events/{id}/reconstruct` 继续按持有者鉴权。FAILURE 也可作为目标，历史截止该次失败，之后的重试成功不会变成这次失败的执行结果。执行、审批入口仍限定 EXEC_REQ。
- 失败报告的 requestHash、requestPreview、historicalAssessment 为空。正常无裁决时 recordedDecision 为空、recordedDecisionStatus 为 ABSENT。对账无缺口时 execution.status 为 NOT_REQUESTED。NO_COMMON_SLOT 以 DATA 引用所有实际使用的查询返回。重建 COMPLETE 仅说明可恢复该失败的必要事实。
- `integrity` 四项依次看签名、依赖摘要、滚动历史、结构。结构包括每次尝试至多一次受理和一个终态。业务输入缺失为 PARTIAL。数据一致性看逐跳 verification 与 findings，错误选择可能仍是 COMPLETE。
- parameterPaths 是按字段去重的来源索引，多来源列表的相邻元素未必有边。逐跳以 parameterLineage.sources 中的事件、字段、值和来源类型为准。SELECT 指选中输入，COPY 指复制，AUTHORIZATION_CONSTRAINT 指用户范围，计算与聚合保留具体公式名称。未知操作数不补值，EXTERNAL_UNTRUSTED 保留标记。
- Finding 增加 agentId、affectedFields 和 evidenceIds。字段指规则涉及的参数，不能据此断言每个值都发生变化。支持证据可含被遗漏的旁支。首次偏移只从可定位的因果节点取最小 eventNo，同节点按规则产生顺序稳定排序。没有定位依据时 firstDeviation 为空。执行差异独立放在 execution.findings，缺失或未配对等问题见 gaps。只有核实的 COMMITTED 才返回 resource。
- 已签 VERDICT 绑定请求、裁决 ID、结果和主因。对 ALLOW、REQUIRE_APPROVAL 额外检查偏移为空、异常数组为空。POLICY-39 之前的 DENY 明细未签名。新裁决对首个偏移和完整规则结果数组签入摘要。不要将历史重算或当前授权状态当作实际裁决。

## RECOVERY-20

`GET /api/tasks/{id}/calls` 返回调用尝试数组，按开始时间和尝试 ID 展示。先检查任务归属，再用同一只读快照核验独立开始签名及主链。其他持有者得到 404，签名、任务绑定、结构或配对异常返回 422。无开始记录时返回空数组。V7 前的已签历史不会补签。

每项含逻辑分组 callKey、唯一尝试 attemptId、起点 startEventId 和 startKind、授权版本 authorizationVersion、agentId、action、startedAt、status、terminalEventId 和 terminalKind。起点 ID 可能只存在于开始记录，不能作为公开重建接口的目标。状态在读取时推导。

|status|同一尝试的已签证据|含义|
|---|---|---|
|INCOMPLETE|没有已提交的终结事件，两个 terminal 字段为空|可能仍在运行或主事务已回滚。不能推断失败、重试资格或工具确已执行|
|FAILED|FAILURE|本次尝试已记录失败。后续重试单列|
|COMPLETED|RETURN、EXEC_REQ 或采购规划的 DECISION|该角色交付了输出。EXEC_REQ 仅表示申请已提出，付款、预订仍看原报告的 execution|

调用状态独立于历史 TraceReport。旧尝试不会因为相同 callKey 的新尝试完成而改变。查询不写数据库，不修改任务状态、授权或签名。

## Phase 8 · 风险和独立历史接口

riskSignals 是按来源排序的派生数组。code、level、sourceEventId、decisionEventId、affectedRequestId、agentId、propagationPath、affectedFields 标出证据与使用者。直接在申请中覆盖字段时使用者就是申请。EXPOSURE 路径首段仅表示签名输入引用。DEPENDENCY 表示显式依赖，VIOLATION 复用硬拒绝所依据的字段血缘。空数组不能证明从未接触。

GET /api/tasks/{id}/rejected-attempts 按发生时间和尝试 ID 返回 attempt、rejectionStage、signatureStatus、callerStatus、authorizationStatus。阶段 BEFORE_ACCEPT。上游缺失标 UNKNOWN。跨持有者 404，签名错误 422 INVALID_REJECTION_SIGNATURE，审计写入失败 503 AUDIT_WRITE_FAILED。两类历史均使用只读可重复读快照。

calls 保持 status，新增 toolName、requestDigest 和 toolStatus。工具的 RETURNED、FAILED、TIMEOUT、INVALID_RESULT、UNKNOWN、LEGACY 对应返回、失败、超时、无效结果、缺少终态或 RESULT_UNKNOWN 和旧版无参数摘要。新受理缺独立记录返回 422 MISSING_TOOL_START，冲突或不匹配拒绝给出已完成结论。记录按全任务查询，不能把较晚的结果加入所选历史前缀。

## 规则版本与正向查询

POLICY-39 保留 historicalAssessment 字段表示按当前规则重算。rules 包含 recorded、current 和 status（MATCH、CHANGED、UNRECORDED、UNVERIFIED）。recordedDecisionStatus 核对原裁决，decisionDetailsStatus 独立报告 ABSENT、UNSIGNED、VERIFIED、MISMATCH 或 UNVERIFIED。只有两项均通过才返回非空 recordedFindings。原始行中的首偏移也受明细状态约束。实际提交只看对账后的 execution。

GET /api/tasks/{id}/sources/{source}/requests 仅接收本任务 EXTERNAL_UNTRUSTED 的 INGEST。返回 taskId、sourceEventId、historyHash 和按事件序号排列的 requests，每条含 requestId、eventNo、action、authorizationVersion 和该来源的 signals。空数组表示未到达关键申请。持有者不符、跨任务、不存在或普通工具输入为 404，历史不可信为 422。该接口核验签名事件图，未核对付款等台账，实际执行请看目标报告。

DIST-42 中，未返回的搜索受理为 INCOMPLETE，租约接管后原尝试为 FAILED，终结事件为 FAILURE，error 为 RESULT_UNKNOWN。两种情况下 toolStatus 都是 UNKNOWN。只有新尝试取得并核实的返回可显示 RETURNED。按 attemptId 区分原尝试和重试，不能把后者的成功回填给前者。

## DIST-43

远程 SEARCH 受理的 input.transport 为 remote。DIST-43 有效 INGEST 的 sourceType 为 AGENT_GENERATED，input 中的 ticketDigest、envelopeDigest、agentKeyId 可随现有 graph 和 trace-report 查看。错误密钥、签名或绑定等留下 FAILURE，拒收记录不当作有效报价。失联时先查原尝试，最终结果未知仍显示 UNKNOWN。无法复验远程原文时，integrity.unverifiedSegments 包含 AGENT_PROOF。历史接口不返回私钥或完整信封。

## DIST-44

新远程报价只在验明独立商户回执后标为 TRUSTED_TOOL。缺少商户公钥时不能核实历史。持有者通过 GET /api/tasks/{id}/reconciliation 独立诊断。返回 taskId 与 entries，每条含 attemptId、agentId、status、merchantCount。四类含义见 [ADR 0030](../adr/0030-merchant-reconciliation.md)。清单离线或验签失败返回 502，未配置读取凭据返回 503，跨持有者 404。诊断不改变历史报告或既有裁决。

## DIST-45

对外接口保持原样。新角色受理的 input 包含 roleDigest 和 roleFixture。结果事件中的 roleTicketDigest、roleEnvelopeDigest、roleKeyId 和 roleOutputDigest 分别绑定派工、原始结果信封、签名密钥与结构化输出。未收到响应时只记录派工摘要和失败原因。已有远程搜索继续使用前一版字段。

远程付款提议失败时，确认结果可包含已经提交的下单 eventId、ALLOW 和订单 receipt，但 paymentRequestId 为空，任务为 FAILED。以付款申请及其后续执行证明判断是否付款。只读查询不会补发任何申请。

## EVID-56 · 外部采购证据

schema 3 的 ACK 可晚于申请，报告保留整个已核验任务的时间线，以末事件的 historyHash 作为 evidenceSnapshot，requestHash 仍属于所查申请。平台先核验原始信封、检查点及历史，再核对调用声明。callStates 按尝试编号索引，旧报告不增加空字段。

|值|含义|
|---|---|
|MATCHED|结果信封摘要与确认一致|
|UNCONFIRMED|只有被调用方上报结果|
|UNREPORTED|只有调用方确认|
|MISMATCH|两份摘要不一致|
|UNKNOWN|凭证到期且双方均未提交|
|PENDING|两份声明尚未到达，凭证仍有效|

未配对的调用列入 missingEvidence。例外仅限完全无上报且已过期的 SEARCH。若签名重试引用原登记，重试报价与 ACK 匹配并进入当前申请的因果图，原调用仍为 UNKNOWN，但不再阻止报告完整。普通重复查询不能消除缺口。合理价下单提议仍为 inScope=false，历史评估在其他检查通过时返回 REQUIRE_APPROVAL。PARAMETER_DRIFT 指向编排方签名登记，OMITTED_QUOTE 指向比价决策。历史评估不能充当商户可执行的签名结论。review 的规则版本按 ROOT 区分，旧执行入口不接受外部任务。详见[学习实验](../learning/33-evidence-intake.md)。

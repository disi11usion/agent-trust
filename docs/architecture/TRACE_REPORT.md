# 协议 60 的 TraceReport

任务所有者通过 GET /api/tasks/{id}/graph、GET /api/tasks/{id}/intent-view 或 GET /api/events/{id}/trace-report 读取相同的复验快照。最后一个入口设置 currentEventId 并附加 backwardTrace。任务查询不建反向索引。复验失败返回 422，界面清除旧的可信展示。任务级接口只对当前所有者返回内容。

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

复验区分三类事实。可信结论说明证据和授权满足条件。已执行需要有效的独立执行回执。演示判断由浏览器只读分析意图视图，无法改变前两项。平台不输出意图是否满足的字段。

## 事件级反向追溯

`GET /api/events/{eventId}/trace-report` 接受事件 UUID，沿用所有者 Cookie。不存在或其他所有者的事件返回 404，缺少 Cookie 时 MVC 返回 400。读取与任务接口共用一次只读、可重复读的历史复验。必须先通过事件链、签名原件、契约、授权和已配置锚点检查。接口不对账、不补签、不执行。

- `backwardTrace.focusEventId` 等于 `currentEventId`，类型见 `focusEventType`。每个 ID 都能在同份 `events` 中找到。
- `ancestorEventIds` 只含经语义边反向可达的上游，不含起点。`supportingEventIds` 是同次登记的其他确认、查询、结果、采集记录或相关冲突，可晚于起点。`sideBranchEventIds` 是其余事件，包含未采用的输入、其他授权下的调用、后续操作和运行结束等。三组按事件序排列，与起点互斥且覆盖全历史。
- `relations[]` 为支持切换旁支展示，覆盖该快照所有语义边。每条用 `source`、`target`、`kind` 表示，方向为上游到下游。同一对事件可有多种关系。只看主链时限于起点与祖先，不能把全部关系当作目标的原因。顶层 `edges` 保留任务视图的父边等旧语义。
- `backwardTrace.gaps[]` 按 `eventId` 与 `reason` 列出主路径及起点当前的未解决登记和 MISSING 来源。未响应到期后 PENDING 会变为 UNKNOWN。若该路径采用了合法重试的成功返回，不再将此前沉默计入路径缺口。已确认的失败和未使用结果本身都不算缺口。顶层 gaps 使用当前授权的登记口径。两者都不代替原申请评估。
- 事件行补充 `messageSigner`（已核验的原始消息主体，无独立原件则为空）、声明的 `declarationDigest` 和登记的 `actionKind`。每个事件另有平台签名保护。VERDICT 上的智能体签名的是查询，结论由平台签发。按原规则隐藏敏感字段。历史授权从路径上的 AUTHORIZE 查看，顶层授权和 proposals 保持现有当前版本口径。

|关系|依据和遍历规则|
|---|---|
|REQUEST_CONTEXT、AUTHORIZATION|ROOT 关联补充请求，原文关联声明、声明关联授权，授权关联撤销或再次确认。跳过补充请求的历史尾指针|
|RUN、CONFIRMS|运行凭证绑定发起事件。确认关系只指向指定申请对应的 RECONFIRM。单查确认会追到申请，其他调用不会单靠共用凭证继承该申请|
|INVOCATION、EXECUTION、QUERY|登记、采集和结果按同次调用相连。执行登记绑定唯一申请。查询同时连接登记和申请|
|PROVIDED、UNUSED|登记转交的来源、在对应结果中未声明使用的来源。均不扩展祖先，缺少结果时不判定未用|
|DATA、DECISION、SELECTED|签名结果声明的输入（回执取 requestId）、契约 decide 的输入、明确选中的输入。RETURN 对应的采集或决策标记共享该份结果的输入|
|RETRY_OF|首次已签失败或无响应的原尝试关联重试，保留原登记|
|ACKNOWLEDGEMENT、CONFLICT|登记关联接收确认，申请关联冲突。只在从该记录回溯时沿边查源|

事件关系是证据的只读投影。一次调用的多个 VERDICT 可以并列出现，不指定哪一份用于回执。可信结论不证明执行，签名回执只证明执行方报告的事实。没有回执时不能断言一定没有执行。声明使用、选择也不证明内部思考过程。详见 [ADR 0053](../adr/0053-backward-trace-reconstruction.md)。

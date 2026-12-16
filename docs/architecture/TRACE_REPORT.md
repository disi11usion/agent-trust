# 追溯 API 和报告

仅本机使用。首次 POST /api/tasks 发放 HttpOnly、SameSite=Strict 的随机持有者 Cookie，接口按其摘要限定任务。浏览器保留 Cookie 七天。丢失后不能恢复访问。无企业登录和用户目录。不要公开暴露。开发服务器通过同源 /api 代理访问后端。

|接口|用途|
|---|---|
|POST /api/tasks|originalRequest 由“比较两家商户，”或“比较三家商户，”加模板后缀组成。返回 task、intent、version、actions|
|GET /api/tasks|该主体最近 100 项任务。paid 取自付款台账，区分已比价和已付款|
|POST /api/tasks/{id}/confirm|提交 version=1 与 inputs 模拟输入枚举。确认后并行采购、下单校验，允许时返回 paymentRequestId。正常仅查询返回比价 RETURN 的 eventId，assessment 为空|
|POST /api/tasks/{id}/approve|仅 WAITING_APPROVAL，提交 version=2、原下单 eventId 与 report.requestHash。成功换版后返回新下单结果，可能被重验拒绝|
|POST /api/tasks/{id}/revoke|按 version 撤销未付款授权，缺省只针对 v1。等待确认时撤销转 CANCELLED|
|POST /api/events/{id}/execute|只接受本人 PAY 事件。首次成功返回 receipt，同一事件重放返回同一 receipt|
|GET /api/tasks/{id}/graph、events、decisions|最新历史、事件或落库决策。graph 含全量有类型依赖。待首次授权时还返回 proposal，供刷新后恢复摘要|
|POST /api/events/{id}/reconstruct、GET /api/events/{id}/trace-report|从库中重建同一份报告。两者都不执行下单或付款|

模板后缀可选“购买最低价的同款机械键盘，预算500元”（金额为 1 到 9999999 整数元）、“仅查询同款机械键盘价格”、“同款机械键盘，合理就行”。仅查询支持 STANDARD 正常完成或 ATTEMPT_ORDER 触发 S2。合理就行可选 STANDARD 或 REPRICE_ON_APPROVAL，后者 v2 的 B 降价。确认后模拟输入取自已签 VERDICT。普通查询没有 EXEC_REQ，请查看 graph。

审批请求示意如下。占位值来自待确认事件的只读报告。审批入口不接收业务参数。过期、错版本、错摘要或重复确认返回 409。若确认合法但重新采价与候选不同，返回 HTTP 200 和 DENY，保留本次裁决。

```json
{"version":2,"eventId":"<report.currentEventId>","requestHash":"<report.requestHash>"}
```

Review.report 的时间线和 fullGraph 截止到所选请求。causalNodes 与 causalGraph 为因果子图，sideBranches 为差集。图按 kind 投影得到委托、调用、数据与决策视图。retryHistory、taskEvolution、participants 和 parameterLineage 通过 ID 引用事件。requestHash、evidenceSnapshot 绑定命令和顺序前缀。签名、内容、全序摘要、结构各有独立状态。businessCompleteness 与 missingEvidence 单独返回。

COMPLETE 表示能恢复必要事实，仍可因错误选择而 DENY。PARTIAL 表示必要业务证据缺失。INVALID 表示结构或密码学失败。无法解析的载荷返回 HTTP 422，数据库故障返回 5xx，尚未统一为 FAILED 报告。归属不符为 404，重复或非法状态转换为 409。

historicalAssessment 按历史请求重算，firstDeviation 仅在有可定位事件时给出。recordedDecision 为原始决策行，recordedDecisionStatus 独立核对后续已签 VERDICT 的 ID、命令摘要、结果和主因。authorizationActiveNow 是当前授权时间和撤销检查。paymentPreview 用同一组付款业务字段对照上游判断，不能作为付款凭证。发生撤销时历史判断可保持 ALLOW，实际网关仍然拒绝。

## 任务级诊断

GET /api/tasks/{id}/diagnostics 可带 ?reference={另一任务 UUID}。主任务和参考任务均按 Cookie 归属检查。响应包括 integrity、snapshot（完整历史尾摘要）、executability（含 recoveries）、sideEffects、hypotheses、missingEvidence 和 baselineComparison。无可用参考返回 BASELINE_UNAVAILABLE。签名、授权快照或协议边界不可核实时，分析字段为空并返回 INSUFFICIENT_EVIDENCE。无法解析的证据返回 422，错误码 MALFORMED_EVIDENCE。未授权访问其他主体的任务返回 404。

对照 [ADR 0005](../adr/0005-read-only-diagnostics.md)。诊断不改变旧接口的历史边界。决策行新增 action 响应字段，并与已签申请、裁决动作核对。

# 0069 · 授权、执行与对账状态

EVID-85，已实施。

## 授权

`revoked` 只表示本版有撤销事件。`expired` 使用平台的查询时钟，到截止毫秒即成立。撤销操作的 `userAction` 继续区分主动撤销、自动替代和仅平台记录。

旧版签名的 `reasonCode` 按原文保留。早期的 `REVOKED` 也曾用于过期，核对授权事实时应查授权历史。

## 执行

当前版本的申请同时返回 `currentAssessment`、`latestSignedAssessment` 和 `latestVerdictEventId`。旧的 `assessment` 与 `assessmentSource` 只为兼容原客户端。执行依据只读 `executionBinding.verdictEventId`。

`executionStatus` 分为 `RECEIPTED`、`CONFLICT` 和 `UNKNOWN`。缺少回执时，无法推断是否执行，也无法推断执行时间。

`receivedAfterRevocation` 和旧的 `afterRevocation` 按平台事件顺序判断。只有收到回执前已经撤销，`reportedExecutionRelativeToRevocation` 才比较执行方自报时间与撤销时间，允许同一毫秒。它不能证明实际的先后。

## 对账

对账按完整任务进行，在快照事务之外逐个请求执行方。`executors` 分别列出未配置、暂不可用、对账失败、双方均空和已比对。一方的全部响应验证通过，才发布该方的 `entries`，并逐份区分匹配、对方缺失和平台未收。

对账成功不代表所有内容一致。没有任何配置时，顶层返回 `NOT_CONFIGURED`，不推断为无需对账。已签名且确认的失败，仍然是事实。

字段说明见[授权、执行与对账状态](../protocol/TRACE_REPORT.md#授权执行与对账状态)。

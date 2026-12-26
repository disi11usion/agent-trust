# 0069 · 授权、执行与对账状态

EVID-85，AgentTrust 自描述证据协议（v60）。已实施。

revoked 只表示本版有撤销事件，expired 使用平台查询时钟，到截止毫秒即成立。撤销操作的 userAction 继续区分主动撤销、自动替代和仅平台记录。旧版签名 reasonCode 按原文保留，早期 REVOKED 也曾用于过期，核对授权事实应查授权历史。

当前版本的申请同时返回 currentAssessment、latestSignedAssessment 和 latestVerdictEventId。旧 assessment 与 assessmentSource 仅供原客户端兼容。执行依据只读 executionBinding.verdictEventId。executionStatus 区分 RECEIPTED、CONFLICT、UNKNOWN。缺少回执时无法推断是否执行或执行时间。receivedAfterRevocation 和旧 afterRevocation 按平台事件顺序，reportedExecutionRelativeToRevocation 仅在收件前已有撤销时比较执行方自报时间与撤销时间，允许同毫秒，不能证明实际先后。

对账按完整任务进行，快照事务外逐执行方请求。executors 列出未配置、暂不可用、对账失败、双方均空、已比对。响应全部验证通过再发布该方 entries，逐份区分匹配、对方缺失和平台未收。对账成功不承诺所有内容一致。没有任何配置时顶层返回 NOT_CONFIGURED，不推断无需对账。已签名且确认的失败仍是事实。

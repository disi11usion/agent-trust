# 协议 60 的 TraceReport

任务所有者通过 GET /api/tasks/{id}/graph、GET /api/tasks/{id}/intent-view 或 GET /api/events/{id}/trace-report 读取相同的复验快照。最后一个入口设置 currentEventId。复验失败返回 422，界面清除旧的可信展示。任务级接口只对当前所有者返回内容。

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

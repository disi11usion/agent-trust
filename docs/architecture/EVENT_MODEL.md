# 通用事件协议 v1

事件以一次可观察事实为粒度。id 是事件实例，eventNo 是任务内持久化序号，attemptId 区分尝试，delegationId 标识同一份委托，rootEventId 锚定原始请求。一次调用可有多条事实。agentId 在 DELEGATE 表示接收角色，output.issuer 为 Runtime。用户主体在 ROOT 和 AUTHORIZE 里保存不透明的 Cookie 摘要。不开启隐藏推理采集。

|事件|当前写入边界与语义|
|---|---|
|ROOT、AUTHORIZE|服务端保存原文与确认后的授权快照，授权绑定版本、主体、商户、最低总价、币种、商品、数量、期限与次数|
|DELEGATE、ACCEPT|运行时派权及受理，业务角色最多得到当步动作。无购买授权时 OrderAgent 仅能提出申请，有效动作为空。不能继续委托|
|INGEST、DECISION、RETURN|适配层取得数据，Agent 选择候选，返回经记录的输出。输入摘要含调用者，实际依赖见边|
|EXEC_REQ、VERDICT、EXEC_RESULT|关键请求、网关判定、已执行结果。VERDICT 的事件记录成功不等于业务允许|
|FAILURE、RETRY、REPLAN|工具失败、重试和换计划。冷启动演示使用确定性输入模拟失败|
|REVOKE、CANCEL|REVOKE 用于付款前撤销、待确认撤销及换版，换版标记 REPLACED。CANCEL 事件预留|

来源取 USER_CONFIRMED、TRUSTED_PLATFORM、TRUSTED_TOOL、EXTERNAL_UNTRUSTED、AGENT_GENERATED、DERIVED 或 UNKNOWN。TRUSTED_TOOL 在示例里只指平台控制的本地目录。事件摘要使用白名单扁平字符串对象，金额为规范整数字符串，数据库订单与台账为 BIGINT。V1 中未签记录不能升级为可信证据。

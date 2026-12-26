# AgentTrust 自描述证据协议（v60）的模拟进程

按照[本机运行](../README.md#本地运行)使用隔离库。演示包括独立编排、十个角色、商户和日历。每个进程使用自己的签名身份、AGENT_CONTRACT 和 EVIDENCE_PORT，先签原始契约，再在有效期过半时续报。平台离线时按 1、2、4、8、16、30 秒退避。任何契约字节变化都要求管理员重新批准。

- /v1/runs 接收平台签名的声明、运行或再次确认凭证。入口在 declaration.rs 解析固定句式，向内部端口提交 task-declaration。任务原文不进入后续登记凭证。
- /v1/calls 接收调用凭证和输入。binding.rs 将演示侧的行转换为 parameters 及按事件区分的 inputs。搜索角色根据签名见证结果自行计算金额，比价方提交选中事件和完整字段。查询日程只使用 CalendarAgent，姓名进入参数。
- /v1/execute 只允许对应执行方自行查询结论并核对有效期与参数。台账持久化后上报，PENDING 期间不能假设未执行。不要复用不同身份或旧格式执行方的日志、令牌或密钥。
- protocol/v60.json 为双方验签样例，protocol/request.json 覆盖跨语言摘要。contracts 目录共 13 个独立 JSON 原件。签名不能证明最低价、最早时段或计算式正确。

[协议](../docs/SELF_DESCRIPTION.md) · [测试与强退复现](../docs/testing/TEST_STRATEGY.md)

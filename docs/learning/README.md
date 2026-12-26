# 学习资料

先按[本地运行](../../README.md#本地运行)启动演示，再从第 38 篇或第 39 篇开始读。

|资料|回答的问题|
|---|---|
|[38 · 从原文到执行回执](38-contract.md)|一次采购从原话到回执留下了哪些证据|
|[39 · 从关键执行点反向重建调用链](39-backward-trace.md)|从一张回执怎样找回上游的每次调用|
|[40 · 从回执找到签名结论](40-execution-verdict-binding.md)|执行方当时依据的是哪一份结论|
|[41 · 字段来源与传递](41-field-provenance.md)|一个值最早由谁签名，中途有没有改过|
|[42 · 递归字段依赖](42-recursive-field-dependencies.md)|一个字段有多个来源时怎样展开|
|[43 · 历史授权](43-historical-authorization-context.md)|多次改授权后，当时有效的是哪一版|
|[44 · 首次可观察偏移](44-drift-analysis.md)|差异最早在哪里出现，影响了哪些下游|
|[45 · 数据库访问层](45-postgres-reconstruction.md)|重建一份报告要读哪些行|
|[46 · 业务端签名确认](46-client-evidence.md)|用户的确认怎样成为证据|
|[47 · 两个追溯起点](47-two-sites.md)|业务端和追溯台怎样交接|
|[48 · 必要转交与历史追溯](48-transfer-integrity-and-historical-projection.md)|值相同为什么仍缺证据，换版后如何核对原回执|
|[49 · 调用链工作台](49-trace-workspace.md)|怎样看下一步、展开折叠步骤和核对智能体自描述|
|[50 · 核验失败与暂时不可用](50-verification-errors.md)|503 表示未完成核验。422 按检查类别定位，能确定时返回事件号和事件 ID。|
|[51 · 智能体公钥退役与复验](51-key-retirement.md)|新消息仅接受在用公钥，退役公钥只能复验平台在退役前采集的历史原件。|

38 到 45 篇写于双站拆分之前，文中的“工作台”现在指追溯台。

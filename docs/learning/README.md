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
|[52 · 当前契约与历史契约](52-contract-revisions.md)|每个身份只批准一个当前摘要。历史任务从授权绑定的数据库原件重建，独立核对每版字段类型。|
|[53 · 授权、执行与对账状态](53-status-semantics.md)|授权到期和撤销分别记录。签名历史、当前评估、收件顺序与报告执行时间各有来源，缺少回执时执行结果未知。|
|[54 · 教学案例与真实追溯分开](54-evidence-only-workspace.md)|首页和规则教学保留业务解释。真实订单与追溯工作台只展示签名候选、选择、引用、授权与执行证据。|

建议按 [55 · 判定回放](55-verdict-replay.md) → [56 · 委派](56-delegation.md) → [57 · 输入证据](57-input-evidence.md) → [59 · 完整性](59-completeness.md) → [58 · 对照实验](58-reconstruction-experiment.md) 阅读。

38 到 45 篇写于双站拆分之前，文中的“工作台”现在指追溯台。

# 任务

这里只记录当前状态和待办。已完成任务的设计写在对应 ADR 中，旧的逐项记录见 Git 历史。

## EVID-88 至 92 · 可信重建

|任务|当前实现|
|---|---|
|EVID-88 / C1|在 VERDICT 检查点绑定规则和检查结果，按签发前状态重算，旧记录明确标记未绑定|
|EVID-89 / C2|受限凭证可逐级转交。父子共享承诺次数，金额仍为单次上限|
|EVID-90 / C3|接收方与独立模拟运行时分别签名。只有契约明示的输入证明参与执行评估|
|EVID-91 / C4|一组图实验、签名打印任务和跨进程演练。统计按算法、场景和偏移维度分别记录|
|EVID-92 / C5|按焦点区分路径、授权范围和执行资格。旁支阻塞、合法重试和历史执行可分别定位|

[ADR 0071](docs/adr/0071-evidence-replay.md) · [实测与复现](docs/experiments/README.md) · [学习资料 55–59](docs/learning/README.md)

## UI-87 · 调用链摘要与字段来源

- 简略图和证据详情合并重复说明，保留当前评估、回执依据、偏移与缺口。智能体目录、自述和调用节点按职责显示图标。
- 从调用图选择任一字段，自动打开来源摘要。桌面与手机共用同一份字段依赖，支持进入完整依赖图。
- [工作台决定](docs/adr/0064-trace-workspace.md) · [操作练习](docs/learning/49-trace-workspace.md) · [验收](docs/testing/TEST_STRATEGY.md#ui-87--调用链摘要与字段来源)

## EVID-86 · B5 教学案例与真实追溯分开

首页和规则教学保留业务解释。真实订单与追溯工作台只展示签名候选、选择、引用、授权与执行证据。 [ADR 0070](docs/adr/0070-evidence-only-workspace.md) · [练习](docs/learning/54-evidence-only-workspace.md) · [实测](docs/testing/TEST_STRATEGY.md)

综合自审补充了契约切回与退役的联合测试、普通 I/O 分类、原件摘要一致时的契约解析复用和模拟询价超时衔接。无部署或 PR。

## EVID-85 · B4 授权、执行与对账状态

授权到期和撤销分别记录。签名历史、当前评估、收件顺序与报告执行时间各有来源，缺少回执时执行结果未知。 [ADR 0069](docs/adr/0069-status-semantics.md) · [练习](docs/learning/53-status-semantics.md) · [实测](docs/testing/TEST_STRATEGY.md)

## EVID-84 · B3 当前契约与历史契约

每个身份只批准一个当前摘要。历史任务从授权绑定的数据库原件重建，独立核对每版字段类型。 [ADR 0068](docs/adr/0068-contract-revisions.md) · [练习](docs/learning/52-contract-revisions.md) · [实测](docs/testing/TEST_STRATEGY.md)

## EVID-83 · B2 智能体公钥退役与复验

新消息仅接受在用公钥，退役公钥只能复验平台在退役前采集的历史原件。 [ADR 0067](docs/adr/0067-key-retirement.md) · [练习](docs/learning/51-key-retirement.md) · [实测](docs/testing/TEST_STRATEGY.md)

## EVID-82 · B1 核验失败与暂时不可用

503 表示未完成核验。422 按检查类别定位，能确定时返回事件号和事件 ID。 [ADR 0066](docs/adr/0066-verification-errors.md) · [练习](docs/learning/50-verification-errors.md) · [实测](docs/testing/TEST_STRATEGY.md)

## EVID-80 · 调用链工作台和智能体目录

- 节点直接切换追溯起点，复验通过后在同一画布更新。任务历史、证据详情和辅助证据按需打开。简略图支持分段展开，虚线显示下一步，详情与字段依赖仍可独立核对。
- 智能体目录支持搜索、查看真实自述、协议版本、动作与字段来源，沿用只读站点和原签名清单。
- [ADR 0064](docs/adr/0064-trace-workspace.md) · [操作练习](docs/learning/49-trace-workspace.md) · [验收](docs/testing/TEST_STRATEGY.md#evid-80--调用链工作台)。

## EVID-79 · 必要字段转交与历史追溯

- CR-001 已修复。当前申请需要的跨事件字段漏记转交时，新评估返回证据不完整。保留已确认的偏移、历史签名结论和原执行依据。主路径可定位登记、来源和字段。
- CR-002、CR-003 已修复。图按真实授权事件分组，按焦点版本读未引用结果，单次提供但未用的关系单列。点击完整任务图或事件图节点可切换追溯起点。同一任务内切换事件时，保留画布和已展开的旁支，复验成功后同步更新图和详情。
- [ADR 0063](docs/adr/0063-transfer-integrity-and-historical-projection.md) · [本地验收](docs/testing/TEST_STRATEGY.md#evid-79--转交与历史追溯) · [学习资料 48](docs/learning/48-transfer-integrity-and-historical-projection.md)。不含上线或 PR。

## EVID-78 · 业务端演示首页

- 首页从 486 元收款回执介绍签名证据，对照正常比价、错选高价和漏用低价。示例只在浏览器切换，进入 `/app` 后点「核对需求」才创建任务。
- 保留旧场景链接、订单和追溯交接入口。见[演示说明](docs/DEMO_GUIDE.md)和[浏览器验收](docs/testing/TEST_STRATEGY.md)。

## EVID-81 · 链头验签增量化

- 已实现。每次重建读取完整历史，仅复用当前公钥表下完全匹配的链头验签结果。见 [ADR 0065](docs/adr/0065-verified-heads.md)、[回归记录](docs/testing/TEST_STRATEGY.md#evid-81--链头验签)和[学习资料 45](docs/learning/45-postgres-reconstruction.md)。
- 设计稿原编号为 EVID-79，因历史追溯和工作台已分别使用 EVID-79 和 EVID-80，链头验签单独登记。

## EVID-77 · 业务端与追溯台独立站点

- 两站各自从根路径加载。业务端 5173、追溯台 5174。交接页将只读摘要通过表单送往追溯台，校验来源后由追溯台签发自己的 Cookie。AgentTrust 自描述证据协议（v60）、Java 平台和迁移不变。
- 业务端按选择核对签名声明、申请与回执。追溯台按事件重建图、按字段定位来源、查看签名者自报的清单。完整任务保留历史授权和对账。详见 [ADR 0062](docs/adr/0062-two-sites.md) 和[演示说明](docs/DEMO_GUIDE.md)。
- [本机实测](docs/testing/TEST_STRATEGY.md)通过全量检查、原 19 个场景、135 种组合、18 项 Chrome、三项独立浏览器专项、旧任务复验和双主机 HTTPS 演练。操作练习见[学习资料 47](docs/learning/47-two-sites.md)。
- 2026-12-25 已上线 [业务端](https://agenttrust.qifanwu.me/) 和 [追溯台](https://agenttrust-trace.qifanwu.me/)。发布版本 `68a0860`，随 EVID-76 完成 V23 → V24 升级。原有 6 个任务、240 条签名事件和 5 张回执均保留，历史复验、公网 Mock 采购和隔离检查通过。两个定时器已恢复，临时 SSH 规则已撤销。[正式部署记录](docs/deployment/DEMO.md#evid-77-正式部署)

## 待办

- 扩展独立适配程序互操作，明确观察覆盖范围的审计方式。
- 在接近 256 条事件的任务上分开测量冷启动和多用户负载。本轮结果只覆盖单个热缓存任务。

真实模型、真实支付、主动发现智能体和跨机器部署不在本期范围。

## 已完成

|编号|内容|设计|
|---|---|---|
|EVID-61 至 63|自描述契约、签名登记、AgentTrust 自描述证据协议（v60）|[0045](docs/adr/0045-contract.md) · [0046](docs/adr/0046-manifests.md) · [0047](docs/adr/0047-protocol.md)|
|EVID-65、66|清除旧协议与旧任务，审查修复|[0049](docs/adr/0049-retirement.md) · [0050](docs/adr/0050-review.md)|
|EVID-67|按职责命名|[0052](docs/adr/0052-responsibility-names.md)|
|EVID-68|从执行点反向追溯|[0053](docs/adr/0053-backward-trace-reconstruction.md)|
|EVID-69|回执与签名结论精确绑定|[0054](docs/adr/0054-execution-verdict-binding.md)|
|EVID-70、71|字段来源与递归依赖|[0055](docs/adr/0055-field-provenance.md) · [0056](docs/adr/0056-recursive-field-dependencies.md)|
|EVID-72|多版授权历史|[0057](docs/adr/0057-historical-authorization-context.md)|
|EVID-73|首次偏移与下游影响|[0058](docs/adr/0058-observable-drift.md)|
|EVID-74|数据库访问层|[0059](docs/adr/0059-jdbc-boundaries.md)|
|EVID-75|测试精简|[0060](docs/adr/0060-test-scope.md)|
|EVID-76|平台、业务端、追溯台拆分|[0061](docs/adr/0061-app-split.md)|

# 架构决定

每篇记录一个决定，说明为什么这样做，以及代价和边界。描述的是当时的选择，现在的行为以[正式文档](../README.md)和代码为准。缺少的编号属于已经退役的旧协议、旧部署方式和旧界面，可以在 Git 历史中查看。

## 证据协议

|编号|决定|
|---|---|
|[0045](0045-contract.md)|自描述取代业务规则|
|[0046](0046-manifests.md)|自描述批准与续报|
|[0047](0047-protocol.md)|凭证、证据与结论|
|[0049](0049-retirement.md)|清理旧任务与旧实现|
|[0050](0050-review.md)|审查修复与测试取舍|
|[0067](0067-key-retirement.md)|智能体公钥退役与复验|
|[0068](0068-contract-revisions.md)|当前契约与历史契约|

## 追溯与判定

|编号|决定|
|---|---|
|[0053](0053-backward-trace-reconstruction.md)|从执行点反向重建证据图|
|[0054](0054-execution-verdict-binding.md)|用签名信封的摘要绑定执行依据|
|[0055](0055-field-provenance.md)|字段的产生方式、传递核对和来源|
|[0056](0056-recursive-field-dependencies.md)|字段依赖索引|
|[0057](0057-historical-authorization-context.md)|历史授权上下文|
|[0058](0058-observable-drift.md)|首次可观察的偏移|
|[0063](0063-transfer-integrity-and-historical-projection.md)|必要字段转交与历史授权投影|
|[0069](0069-status-semantics.md)|授权、执行与对账状态|
|[0071](0071-evidence-replay.md)|委派、输入和历史判定|

## 复验与历史锚点

|编号|决定|
|---|---|
|[0015](0015-history-anchors.md)|独立保管历史下界和验证公钥|
|[0018](0018-automatic-anchors.md)|由独立进程自动推进锚点|
|[0065](0065-verified-heads.md)|复用已通过的链头验签结果|
|[0066](0066-verification-errors.md)|核验失败与暂时不可用|

## 应用与页面

|编号|决定|
|---|---|
|[0061](0061-app-split.md)|用户操作和证据平台分离|
|[0062](0062-two-sites.md)|业务端与追溯台使用两个来源|
|[0064](0064-trace-workspace.md)|在同一画布中切换追溯起点|
|[0070](0070-evidence-only-workspace.md)|教学案例与真实追溯分开|
|[0072](0072-purchase-evidence-demos.md)|用采购任务演示委派、签收和未确认的调用|

## 代码与测试

|编号|决定|
|---|---|
|[0052](0052-responsibility-names.md)|按职责命名协议实现|
|[0059](0059-jdbc-boundaries.md)|JDBC 访问边界|
|[0060](0060-test-scope.md)|分开日常与集成验收|

## 部署

其中的 Pod 数量和入口写于当时，当前值见[部署与演练](../deployment/DEPLOYMENT.md)。

|编号|决定|
|---|---|
|[0035](0035-podman-rehearsal.md)|本机使用 Podman 原生清单|
|[0036](0036-podman-release.md)|统一 Podman 6.2.1 与单机发布|
|[0037](0037-host-caddy.md)|宿主机 Caddy 与 Rootless API|
|[0043](0043-container-evidence.md)|外部编排的单机部署与恢复|

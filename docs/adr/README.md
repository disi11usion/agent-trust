# 架构决定

这里只保留仍然有效的决定。缺少的编号属于已经退役的旧协议、旧部署方式和旧界面，可以在 Git 历史中查看。

|主题|决定|
|---|---|
|核验失败与暂时不可用|[0066](0066-verification-errors.md)|
|智能体公钥退役与复验|[0067](0067-key-retirement.md)|
|当前契约与历史契约|[0068](0068-contract-revisions.md)|
|授权、执行与对账状态|[0069](0069-status-semantics.md)|
|教学案例与真实追溯分开|[0070](0070-evidence-only-workspace.md)|
|链头验签|[0065](0065-verified-heads.md)|
|历史锚点|[0015](0015-history-anchors.md) · [0018](0018-automatic-anchors.md)|
|单机部署|[0035](0035-podman-rehearsal.md) · [0036](0036-podman-release.md) · [0037](0037-host-caddy.md) · [0043](0043-container-evidence.md)|
|AgentTrust 自描述证据协议（v60）|[0045](0045-contract.md) · [0046](0046-manifests.md) · [0047](0047-protocol.md) · [0049](0049-retirement.md) · [0050](0050-review.md)|
|追溯与分析|[0053](0053-backward-trace-reconstruction.md) · [0054](0054-execution-verdict-binding.md) · [0055](0055-field-provenance.md) · [0056](0056-recursive-field-dependencies.md) · [0057](0057-historical-authorization-context.md) · [0058](0058-observable-drift.md) · [0063](0063-transfer-integrity-and-historical-projection.md) · [0064](0064-trace-workspace.md)|
|代码与测试|[0052](0052-responsibility-names.md) · [0059](0059-jdbc-boundaries.md) · [0060](0060-test-scope.md)|
|应用拆分|[0061](0061-app-split.md) · [0062](0062-two-sites.md)|

部署类决定中的 Pod 数量和入口写于当时，当前值以[部署说明](../deployment/DEMO.md)为准。

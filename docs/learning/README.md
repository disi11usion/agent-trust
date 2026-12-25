# 从智能体自描述开始

双站入口见 [47 · 同一笔付款，两个追溯起点](47-two-sites.md)。

数据库读取、行锁与批量复验见 [45 · 从一张回执读懂数据库访问层](45-postgres-reconstruction.md)。

首次偏移定位与下游影响见 [44 · 从执行点定位首次可观察偏移](44-drift-analysis.md)。多版授权与原始执行证据见 [43 · 从一张回执找回当时的授权](43-historical-authorization-context.md)。多分支依赖与缺口见 [42 · 从一个执行字段展开完整依赖图](42-recursive-field-dependencies.md)。字段传递和来源证据见 [41 · 字段原始来源与传递一致性分离](41-field-provenance.md)。核对回执引用的签名结论请读 [40 · 从执行回执找到实际引用的签名结论](40-execution-verdict-binding.md)。从执行点倒查请读 [39 · 从关键执行点反向重建多智能体调用链](39-backward-trace.md)。正向入口为 [38 · 从原文到执行回执](38-contract.md)。旧编号是不同开发阶段的实验档案，旧任务不再复验，请勿在已有数据库上运行旧命令。

# 从付款申请逆向读源码

[37 · 从运行凭证追到容器恢复](37-container-recovery.md) 对照停机、回退与五份归档。

[36 · 从预订回溯到日程](36-calendar.md) 比较声明完成、可信结论与实际预订，复验旧记录。

[35 · 一笔付款为什么有两份证明](35-merchant-execution.md) 从商户台账追到签名结论、平台观察和撤销时序。

[34 · 从用户凭证追到下单申请](34-external-procurement.md) 覆盖实际编排、角色签名、补充确认和中断。

[33 · 两份签名如何还原一次采购](33-evidence-intake.md) 从模拟下单申请倒查，比较遗漏、改价和乱序确认。

[28 · 采购确认的短事务、撤销与接管](28-short-transactions.md) 说明首次确认的新边界。第 15 至 17 篇保留早期长事务的实验结果。

[29 · 独立搜索与跨进程验签](29-remote-search.md) 包含补充确认、签名和断线恢复实验。

[30 · 回执和对账](30-merchant-reconciliation.md) 解释同一尝试重复调用、商户重启和四种诊断结论。

[31 · 独立角色与副作用](31-remote-roles.md) 对照本地与远程的申请、裁决和停机结果。

[32 · 从私网隔离到实际回退](32-single-host-compose.md) 说明如何核查容器边界和资源消耗。

## Phase 8 实验

依次阅读 [24 · 拒绝与回滚](24-rejected-attempts.md)、[25 · 决策影响](25-decision-provenance.md)、[26 · 工具覆盖](26-tool-coverage.md)。每篇都有可复现的数据库测试。可结合[演示指南](../DEMO_GUIDE.md)在工作台复验。

公开演示复验见 [23 · 从公开案例到可信重建](23-public-demo.md)。

建议先读[从确认意图到公钥复验](TRUSTED_TRACE_END_TO_END.md)，再按下表逐段调试。

先按[演示指南](../DEMO_GUIDE.md)创建一次正常任务和一次 OMIT_B。固定观察同一申请的事件号、签名、决策输入与后续结果，再切换场景。类按功能分包，见[包结构](../architecture/SYSTEM_ARCHITECTURE.md#包结构)，[测试](../../backend/src/test/java/com/agenttrust/trace)提供反例。

|顺序|核心问题与源码入口|可复验的观察|
|---|---|---|
|1|[为何追溯](01-foundation.md)与[采集时序](../architecture/EVENT_MODEL.md)，ProcurementService.confirm → PurchaseConfirmation → TracedInvocations.invokeBatch|看 execution_events 中 ACCEPT 的参数，和 execution_event_dependencies 的授权与决策边对照|
|2|[上下文](../architecture/TRACE_CONTEXT.md)与[遥测](12-opentelemetry-genai.md)，AgentTraceContext.from、Telemetry.tool|concurrentTasksKeepTheirOwnVirtualThreadContexts 和 ObservabilityIsolationTest 表明分支身份独立于 Span|
|3|[采集与签名](02-evidence.md)及[签名过程](../architecture/CRYPTOGRAPHIC_EVIDENCE.md)，Evidence.digest、checkpoint、EvidenceVerifier.verify|CryptographyTest 验域与错键，篡改旁支时区分签名和内容摘要|
|4|[多父图与反向 BFS](03-reconstruction.md)，GraphValidation.validate、EvidenceGraph.trace、TraceService.snapshot|TraceIntegrationTest 的遗漏与未取得报价，ReconstructionScaleTest 的边界与耗时|
|5|[字段与恢复](14-lineage-recovery.md)，ParameterLineage.paths、ProcurementEvidenceChecks.check|同价异源、跨计划数据、重试尝试和污染入口|
|6|[事务与结果](04-gateway.md)、[授权替换](07-authorization.md)，CriticalGateway.enter、ExecutionCheck.verify|对照 authorizations、orders、policy_decisions、mock_payments，验证锁顺序与重放|
|7|[工作台](05-workbench.md)、[重启](06-ci.md)、[信任边界](13-security-architecture-review.md)|只读公钥复验、历史图隔离、说明无法证明的事实|
|8|[进程崩溃与恢复](15-crash-recovery.md)，CrashRecoveryTest → RecoveryProcess → RecoveryInspection|对比提交前后相同申请的重建结果与回执重放，解释仅剩 ROOT 的证据边界|
|9|[已受理但未完成](16-call-starts.md)，CallJournal、CallHistory|区分逻辑调用键与尝试 ID，核对独立提交和只读状态|

- [17 · 确认与重试](17-confirmation-recovery.md)
- [18 · 历史长度与锁等待](18-history-cost.md)
- [19 · 历史下界与换钥](19-history-anchors.md)
- [20 · 模型能否改变硬拒绝](20-model-boundary.md)
- [21 · 增量验签](21-incremental-verification.md)
- [22 · 独立发布与回退](22-automatic-anchors.md)

[27 · 复验历史与观察并发](27-history.md)

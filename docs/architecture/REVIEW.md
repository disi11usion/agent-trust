# 代码审查记录

## REFACTOR-21

以 dev a4acafe 为基线，物理行包含注释与空行。统计 backend/src、frontend/src、frontend/e2e、前端 TypeScript 配置、scripts 和 docs/database 中的 Java、TS、TSX、CSS、SQL、Python 与 shell 代码。外部技能、Maven Wrapper、锁文件、文档和生成物不计。项目文件由 131 个变为 168 个，超过 200 行的文件从 26 个降至 0 个。原有 Flyway 迁移保持不变。

|原入口|行数变化|拆出的职责|
|---|---:|---|
|EvidenceRecorder|253 → 130|EvidenceChain 维护顺序摘要、签名和稳定调用键，受理记录在派发前提交|
|EvidenceGraph|233 → 80|GraphValidation 校验结构、深度、版本和状态迁移。图对象负责索引、前缀与遍历|
|TraceService|238 → 175|HistoricalAssessment 复核历史授权与换版参数，事务仍归服务管理|
|ProcurementEvidenceChecks|251 → 165|QuoteComparison 对照必要报价、实际引用和最低价|
|SchedulingEvidence|252 → 132|SchedulingInputs 对照日历受理、来源和遗漏。原入口仍核验时段|
|Workbench / Shell|299 → 116 / 300 → 139|useWorkbench 管理任务命令，useTraceSelection 管理重建与定位，TaskHistory 和 HeaderActions 分开渲染|
|Setup / Verdict|280 → 143 / 279 → 144|DraftFields 负责草稿输入，VerdictEvidence 展示异常和台账核对|
|Canvas / model|289 → 187 / 278 → 150|FlowEdges 负责连线和图例，graph.ts 负责投影和分层。样式按原加载顺序拆分|
|测试及脚本|后端测试最大 491 → 167，浏览器测试最大 229 → 178，脚本最大 219 → 198|复用各组测试配置，隔离并发、审批、历史兼容、排期及重启环境准备|

原有验证方法、行数复查和构建提示见[验收记录](../testing/TEST_STRATEGY.md#refactor-21)。

## REFACTOR-18

2026-12-18。检查前后端源码和测试文件长度，重点跟踪新建任务、授权、重建、报告展示及会议排期核验。行数含注释和空行，拆分后的数字指原文件保留的行数。

|优先级|发现与影响|处理和验证|
|---|---|---|
|高|工作台两处重建逻辑都直接接收返回值。原有任务与事件比对只保护执行成功提示，检查器和历史投影可能显示与当前选择不符的报告。|[Workbench](../../frontend/src/app/Workbench.tsx) 在接收和显示时都比对任务、目标事件和报告内事件。刷新失败会中止自动重建。浏览器测试用另一笔本地任务的报告替换响应，确认不展示裁决、保留待核验状态，刷新后可恢复。此测试模拟响应错配，未观测到后端串单。|
|中|会议选项 LATE_SLOT 缺少说明，回退文案会让用户误以为选择最早时段。|[Authorization](../../frontend/src/features/setup/Authorization.tsx) 解释会选择工作日最后一个时段。测试实际运行后检查 NOT_EARLIEST 和 DENY。|
|中|检查器按路径中每个事件反复遍历所有相关转换和操作数。|[ParameterPaths](../../frontend/src/features/trace/ParameterPaths.tsx) 先按事件和字段追溯，再按事件分组，保留相同事件的多个字段。缺失事件显示提示。通过七节点金额和多日历来源用例，未测量渲染耗时。|

### 拆分结果

|原文件|行数变化|职责划分|
|---|---:|---|
|style.css|1710 → 15|保留加载顺序。基础、外壳、表单、预览、追溯、检查器、响应式和最终覆盖共八份样式，主题变量仍在 tokens.css|
|Inspector.tsx|557 → 86|入口维护事件索引与导航。Verdict、ParameterPaths、EventDetail 分别展示裁决、来源和事件|
|Workbench.tsx|493 → 299|保留查询、状态和命令调度。TraceToolbar 展示当前请求及可用操作|
|Setup.tsx|446 → 280|draft 管理请求模板，Authorization 展示后端授权与场景，Choice 供两处选择器复用|
|SchedulingEvidence.java|286 → 252|核验依次解析决策、核对声明、收集日历、校验时段。SchedulingLineage 独立恢复字段|
|EvidenceIntegrationTest.java|707 → 261|保留采购血缘和归因。采集、历史、执行各自成类，复用 EvidenceTestSupport 的测试库和事务设置|
|workbench.spec.ts|572 → 178|保留工作台导航、预览和手机交互，采购、会议和主题各自运行|

### 范围与后续

未更改授权策略、签名编码、数据库迁移、HTTP 契约或依赖。后端其余生产文件均不超过 251 行。暂保留围绕同一流程的测试类及网关事务边界。前端主包仍有体积警告，下一步可先分析首屏依赖和实际加载成本。[验收记录](../testing/TEST_STRATEGY.md#refactor-18)

## 5fa9218 审查与收敛矩阵

|模块|原职责|相关性|处理|依据|
|---|---|---|---|---|
|Evidence、Canonical、PlatformKeys|编码和平台见证|核心|保留|摘要已含 input、版本和类型边，无需增列或改编码域|
|EvidenceRecorder、AgentTraceContext、EvidenceRepository|逐步写入与显式传值|核心|重构|caller 无法还原任务，版本 1 写死在写入、反查、图与约束|
|ProcurementRuntime、ProcurementService|编排与事务|高|分离调用边界|手动打点分散，Future 异常丢掉已观测失败|
|EvidenceGraph、EvidenceVerifier|索引、遍历、验签|核心|增强|分离建图与反向遍历，校验尝试、数据、恢复和版本|
|TraceService、TraceReconstructor、TraceReport|历史判定和报告|核心|重构|review 有裁决时最多读两次节点和两次边、验前缀再验全图，compare 内嵌采购规则|
|ParameterLineage、Attribution|直接引用和假设定位|核心、部分|合并|按事件与字段追溯，省去逐假设 BFS，保留首偏和缺口|
|PrefixAnalysis|状态、恢复、授权评分|部分|拆分|合法转换留给图，计划和报价交给采购检查，授权留给 Assessment|
|SideEffectAudit、CriticalGateway|事后对账和实际执行|高|精简、保留|核对签名裁决、订单与回执，保留锁和重放语义|
|DiagnosticService、TrajectoryBaseline|全任务复算、参考对照|低|移除|打开工作台就重复加载验签，每个关键点又构图，仓内调用方只有工作台、测试和脚本|
|OfflineEvaluation|测试队列统计|低|移除|原本只在测试目录，无生产依赖，迁移行为断言|
|Telemetry|工作流与工具跨度|辅助|保留|无采样也须能重建|
|main、Diagnostics、Canvas、Inspector|任务和诊断双路展示|核心、部分|合并|完整视图、详情和时间线越过历史边界，字段投影还会把授权误画成 DATA|

Git 无法确认仓外调用者。下线 diagnostics 及 reference 参数，原 graph、trace-report、reconstruct 仍可用。迁移见 [报告契约](TRACE_REPORT.md)。依赖清单没有专用于评分的库。先移除产品路径，再迁移核验与测试，最后以真实库和浏览器验收。

## Phase 8 · 第一批复核结论

原权限异常早于受理，原日历只比对姓名，原外部采集不能证明交付。现分别以 V11、绑定上下文的查询和决策输入引用修正。审查时先看受理阶段，再检查数据引用、签名、缺口和独立台账。仍无法证明整条拒绝记录未被删除、未观察调用不存在或模型受特定文本操纵。后续已实现独立签名的规则版本与明细核对，见 [ADR 0025](../adr/0025-policy.md)。[实测](../testing/TEST_STRATEGY.md#phase-8)

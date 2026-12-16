# 5fa9218 审查与收敛矩阵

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

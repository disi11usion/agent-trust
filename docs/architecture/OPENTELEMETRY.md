# 可关闭的本机遥测

> 历史记录。版本 60 已取代本文中的旧协议、业务裁决、历史兼容和启动要求。请按[当前说明](../SELF_DESCRIPTION.md)操作。旧命令与旧实测仅供对照。

2026-12-17 查阅 GenAI 主分支，git ls-remote 记录 [45c88dc](https://github.com/open-telemetry/semantic-conventions-genai/tree/45c88dc04630157f2a94ddcc648c7df709ab68cd/docs)。核对 [工作流](https://github.com/open-telemetry/semantic-conventions-genai/blob/main/docs/gen-ai/registry/spans/gen_ai.invoke_agent.internal.md)、[工具](https://github.com/open-telemetry/semantic-conventions-genai/blob/main/docs/gen-ai/registry/spans/gen_ai.execute_tool.md)、[计划](https://github.com/open-telemetry/semantic-conventions-genai/blob/main/docs/gen-ai/plan.md)和[评估](https://github.com/open-telemetry/semantic-conventions-genai/blob/main/docs/gen-ai/evaluation.md)。字段仍在开发中。按项目 Boot BOM 使用 Java 1.68.0 的 sdk-trace，测试专用 sdk-testing 提供内存导出器。未注册全局追踪器。

|维度|可信证据|可观测性|
|---|---|---|
|身份|AgentTraceContext、持有者、授权快照|Context 和 SpanContext 只定位运行区间|
|结构|持久化有类型多父 DAG|真实嵌套的单父 Span，未引入虚构关联|
|可靠性|每条已签事件都检查，错误停止|可采样、可丢弃，后台批量导出|
|用途|意图、授权和可重建审计|耗时、工具并行、故障定位|

在 backend 下启动 jar 时追加 `--agenttrust.telemetry.enabled=true --agenttrust.telemetry.sample-rate=1`。默认关闭，采样率范围 0 到 1。Java 编排对应 INTERNAL 的 invoke_workflow procurement，最外层标记 gen_ai.agent.invocation.root。真实执行的本地查询按工具命名，采购为 execute_tool catalog_search，排期为 execute_tool calendar_freebusy。脚本合成的超时和缺货没有额外调用工具，不伪造 Span。没有模型、令牌、输入输出文本或模型评价事件。付款和重建使用 agenttrust.* 名称。技术异常仅记录异常类型，普通业务拒绝没有错误状态。

Telemetry.tool 在提交前抓父 Context，虚拟线程内单独 makeCurrent，结束时恢复。显式作用域容错确保采集失败不重试业务。BatchSpanProcessor 队列上限 1024，默认本机导出器只记固定名称与微秒数，不联网。flush 仅测试使用。未实现 OTLP 或外部 Collector，不接收外部 baggage。参考 [Java API](https://opentelemetry.io/docs/languages/java/api/)、[SDK](https://opentelemetry.io/docs/languages/java/sdk/)、[采样](https://opentelemetry.io/docs/concepts/sampling/) 和 [W3C Trace Context](https://www.w3.org/TR/trace-context/)。未来跨服务可用 Span Links 补充关联，traceparent 不能作为身份或授权凭据。

## Phase 8 · 工具名称

Telemetry.tool 仅在受理核实后接收 catalog_search 或 calendar_freebusy。span 名称和 gen_ai.tool.name 都带工具名。排期流程暂无工作流 span。失败的诊断上下文或导出不会重试业务函数，工具是否成功以主链记录为准。

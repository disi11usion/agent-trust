# AI-24 · 真实智能体接入边界

> 历史记录。版本 60 已取代本文中的旧协议、业务裁决、历史兼容和启动要求。请按[当前说明](../SELF_DESCRIPTION.md)操作。旧命令与旧实测仅供对照。

## 当前实现

Spring Boot 4.2 使用 Spring AI 2.1.0 的 spring-ai-model。版本选择参考[官方项目配置](https://docs.spring.io/spring-ai/reference/get-started/project-setup.html)。离线替身实际走 [ChatModel 与 Prompt](https://docs.spring.io/spring-ai/reference/models/chat.html)。[结构化输出文档](https://docs.spring.io/spring-ai/reference/structured-output/converters.html)说明格式提示无法保证输出有效。本项目限制应答长度并执行严格解析和业务校验。

持有者显式调用 `POST /api/events/{id}/analysis`，无需业务请求体。只读服务禁止写分析。AnalysisService 要求调用线程无事务。TraceService.review 在自己的可重复读事务内验签、重建、对账，返回后连接已释放。业务拒绝可供解释，历史不可信、台账不符或错误主体不能送入分析。

ReviewAdvisor 仅构造 Facts(failed, missing, anomalies, fields)。每次发一个本地 Prompt，最多四个并行任务，不排队。最多等待 1000 ms，超时请求取消，调用者中断向上传递。取消无法强迫忽略中断的实现停止。只允许单个回答，无工具调用，最多 128 个 Java 字符，JSON 对象只含一个字符串 focus，禁止重复字段与尾随内容。失败可选 FAILURE 或 INPUTS，缺项可选 INPUTS 或 DECISION，存在字段来源可选 LINEAGE 或 DECISION，其他仅 DECISION。所有标签只表示查看哪部分证据。

短事务写入 review_advice。响应含 id、eventId、snapshot 与 suggestion，建议状态为 SUGGESTED、INVALID、TIMEOUT 或 UNAVAILABLE。后三者用确定性首选项。每次显式分析独立追加，模型原始输出不落库。只读重建、支付和审批不会触发模型。

## 后续设计，未启用真实模型

1. 先在隔离环境以单独配置和明确授权换入受控 ChatModel，首轮只允许合成样本。固定提供方、模型版本、预算、请求和读取超时，禁用 SDK 自动重试、工具执行与提示日志。没有授权继续使用本地 Mock。切换提供方前追加迁移，记录来源、版本与分析状态，不能沿用 LOCAL_MOCK 标记。
2. 若需要智能体提出执行候选，先提交受理与只读快照引用，释放数据库连接，再用只含允许字段的 DTO 接收候选。独立保存候选及关联指纹；严禁模型指定主体、授权、证据边、签名、幂等键或执行器。记录候选不代表用户已确认。
3. 平台重新取得任务锁，比对意图版本、当前授权、指纹和快照，变化即丢弃候选并要求重审。平台从可信工具返回独立生成依赖和命令，重建并验证必要输入，仍须通过 CriticalGateway。硬拒绝保持拒绝，未知外部结果只查单，不能套用本地模拟的重跑协议。
4. 放行真实接入前需离线重放错参、注入、撤销竞争、迟到响应、重复提交和无网络降级。真实模型的质量、费用、延迟和外部执行一致性未测。

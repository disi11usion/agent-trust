# 自描述证据平台

协议 60 的实现入口见 [开发文稿](../SELF_DESCRIPTION.md) 与 [ADR 0047](../adr/0047-protocol.md)。旧流程、历史生产程序与业务规则已退役。

```mermaid
flowchart LR
    U[任务所有者] -->|原文、确认或撤销| P[证据平台]
    U -->|声明凭证| I[入口智能体]
    I -->|签名声明| P
    U -->|运行或再次确认凭证| O[编排智能体]
    O -->|登记、收到确认、结束| P
    O -->|转交调用凭证| A[工作智能体]
    A -->|签名结果| P
    O -->|转交执行凭证| E[独立执行方]
    E -->|查询结论、提交回执| P
    E --> L[(执行方台账)]
    P -->|管理员配置的只读 GET| E
    P --> D[(PostgreSQL)]
```

## 边界

- TaskApi 是所有者接口，浏览器持有 HttpOnly 会话。EvidenceListener 是独立端口，只认已登记公钥的签名信封。平台不抓取自描述，不向入口发请求。
- Registry 读取公钥与批准件。Manifests 串行更新同一身份。TaskDeclarations 保存原文和声明。MandateService 管理授权、撤销和凭证签发，AuthorizationRepository 保存授权及其契约快照。
- AgentProtocol 先验签，再在短事务中锁定任务并分派消息。EvidenceJournal 从 PostgreSQL 读取 EvidenceEvent，逐条核验签名链和原件，重建 TaskHistory。EvidenceAudit 对照已签事件复核契约、盐、授权和结果。验签缓存只复用同一公钥、同一消息类型、同一原始信封的成功核验。事件链与外部锚点每次重查。
- AgentCalls 处理调用登记、确认和运行结束。CallRetryPolicy 检查重试资格。CallResults 校验并记录结果、见证、来源和敏感字段。
- Evaluation 同时用于历史评估和执行方查询。ExecutionSettlement 留存签名查询、答复和执行回执。证据受损时，UntrustedEvidenceResponse 只对仍可核实绑定关系的调用凭证签发否定答复。执行由独立进程在本地模拟，崩溃后按原字节补报。
- 每份 TaskHistory 带一个 ExecutionBindings 索引。EvidenceAudit 在原件验签、契约与授权复核后，顺序核对每次查询、平台结论、签发前链头和回执。写入端 ExecutionSettlement 与读取端共享 resolve，只有写入端拒绝未来的执行时间。仅公钥复验无需执行方在线。[ADR 0054](../adr/0054-execution-verdict-binding.md)
- TraceReportBuilder 从一致快照生成报告。只有事件查询会调用 BackwardTraceBuilder，用同一个已复验的 TaskHistory 和已脱敏的事件行派生关系与缺口。BackwardTrace.upstream 沿反向邻接表找上游。工作台只对这一份响应做折叠、分层和选择，详见[事件追溯](TRACE_REPORT.md#事件级反向追溯)。
- ExecutorReconciliation 在读事务结束后才向配置文件中的执行方查清单，每份回执独立验签。不能根据台账读取失败倒推操作未发生。

## 接入与局限

新身份需要管理员核验公钥和契约，按 agenttrust.agents.dir 下的身份目录放置 keys 与 contracts。执行方还需在 agenttrust.executors.file 手工配置。签名与字节约定见 mock-agents/protocol/v60.json。新增业务规则只放在入口、模拟执行方或独立演示模块。

真实流程可观察的边界是收到的签名声明。平台不能证明意图理解正确、字段计算正确，不能检测双方串通隐瞒或在没有独立下界时检测整库回滚。只读进程需同时关迁移，配置验证公钥与原批准目录，建议数据库角色只授予 SELECT。

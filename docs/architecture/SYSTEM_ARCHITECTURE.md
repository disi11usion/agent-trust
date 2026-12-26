# 自描述证据平台

## EVID-76 · 当前请求路径

浏览器将操作交给业务端。业务端生成消息编号并签名，在采集端口提交到 `/v1/client`。平台事务结束后，业务端才将凭证交给编排方。智能体仍直接向平台上报 AgentTrust 自描述证据协议（v60）的签名信封。平台只在读取对账清单时主动连接执行方。只读 MVC 入口 `/v1/query` 要求单独的查询令牌和用户摘要，健康检查独立。历史原件保存与报告见 [ADR 0061](../adr/0061-app-split.md)。三个应用的分工见[拆分设计](APP_SPLIT.md)。

AgentTrust 自描述证据协议（v60）的实现入口见 [协议设计](../SELF_DESCRIPTION.md) 与 [ADR 0047](../adr/0047-protocol.md)。旧流程、历史生产程序与业务规则已退役。

```mermaid
flowchart LR
    U[任务所有者] -->|原文、确认或撤销| B[业务端]
    U -->|查看凭据| T[追溯台]
    B -->|签名操作| P[证据平台]
    B -->|只读查询| P
    T -->|只读查询| P
    B -->|声明凭证| I[入口智能体]
    I -->|签名声明| P
    B -->|运行或再次确认凭证| O[编排智能体]
    O -->|登记、收到确认、结束| P
    O -->|转交调用凭证| A[工作智能体]
    A -->|签名结果| P
    O -->|转交执行凭证| E[独立执行方]
    E -->|查询结论、提交回执| P
    E --> L[(执行方台账)]
    P -->|管理员配置的只读 GET| E
    P -->|事务内读写| R[Repository 与 JdbcClient]
    R --> D[(PostgreSQL)]
```

## 边界

- 业务端维护 HttpOnly 会话，追溯台只持有查看摘要。QueryApi 核对所有者，QueryAccess 检查令牌。EvidenceListener 是独立端口，只认已登记公钥的签名信封。平台不抓取自描述，不向入口发请求。
- Registry 读取公钥与批准件。ManifestService 串行更新同一身份。TaskDeclarations 保存原文和声明。MandateService 管理授权、撤销和凭证签发，AuthorizationRepository 保存授权及其契约快照。
- AgentProtocol 先验签，再在短事务中锁定任务并分派消息。EvidenceJournal 从 PostgreSQL 读取 EvidenceEvent，逐条核验签名链和原件，重建 TaskHistory。EvidenceAudit 对照已签事件复核契约、盐、授权和结果。每次加载都重读完整历史，重算每条事件的摘要和链头，核对外部锚点。
- VerifiedEnvelopes 按验证方、消息类型和原始信封复用成功验签。VerifiedHeads 只在同一 PlatformKeys 实例内，按公钥编号、本次重算的链头和签名复用成功验签。详见 [ADR 0065](../adr/0065-verified-heads.md)。
- AgentCalls 处理调用登记、确认和运行结束。CallRetryPolicy 检查重试资格。CallResults 校验并记录结果、见证、来源和敏感字段。
- Evaluation 同时用于历史评估和执行方查询。ExecutionSettlement 留存签名查询、答复和执行回执。证据受损时，UntrustedEvidenceResponse 只对仍可核实绑定关系的调用凭证签发否定答复。执行由独立进程在本地模拟，崩溃后按原字节补报。
- 每份 TaskHistory 带一个 ExecutionBindings 索引。EvidenceAudit 在原件验签、契约与授权复核后，顺序核对每次查询、平台结论、签发前链头和回执。写入端 ExecutionSettlement 与读取端共享 resolve，只有写入端拒绝未来的执行时间。仅公钥复验无需执行方在线。[ADR 0054](../adr/0054-execution-verdict-binding.md)
- TraceReportBuilder 从一致快照生成报告。只有事件查询会调用 BackwardTraceBuilder，用同一个已复验的 TaskHistory 和已脱敏的事件行派生关系与缺口。BackwardTrace.upstream 沿反向邻接表找上游。工作台只对这一份响应做折叠、分层和选择，详见[事件追溯](TRACE_REPORT.md#事件级反向追溯)。
- ExecutorReconciliation 在读事务结束后才向配置文件中的执行方查清单，每份回执独立验签。不能根据台账读取失败倒推操作未发生。

## 受限委派、观察与回放

运行方或获准转委派的接收方签署请求，Delegation 逐级核对后由平台签发专属凭证。接收者独立签署后续登记，执行方仍独自查询和记账。输入接收方和指定观察者各自提交原件，平台不会主动读取运行时。演练使用独立 Rust 进程处理实际输入，模拟身份由测试栈管理。

写入沿用任务行锁。只读查询完成原件、委派和观察核验并释放连接后，VerdictReplay 从前缀恢复状态。DecisionEngine 为签发、回放和现行评估提供检查明细。Completeness 合并三种口径，工作台只呈现同份报告。见 [ADR 0071](../adr/0071-evidence-replay.md)。

## 后端模块与事务

在 `backend/src/main/java/com/agenttrust` 下按平台职责查找实现。旧 remote 包同时承载传输、写入和追溯，已拆开。智能体 API 路径和 AgentTrust 自描述证据协议（v60）保持兼容。

|目录|入口与职责|
|---|---|
|web|QueryAccess、QueryApi 和 AgentApi 处理只读查询，独立端口 EvidenceListener 接收签名原件|
|protocol、contract、evidence|信封和身份批准目录、契约与字段规则、平台密钥和锚点|
|directory|ManifestService 验签，在事务内按身份取得 PostgreSQL 事务级咨询锁，处理重复和轮换|
|ledger|ClientProtocol 与 AgentProtocol 控制写事务，TaskDeclarations 和 MandateService 写入声明与授权，EvidenceJournal 与 EvidenceAudit 复验并重建 TaskHistory。HistoryWitness 负责锚点巡检的只读事务|
|trace|TaskQueryService 控制读取快照，TraceReportBuilder 及反向追溯、字段依赖、历史授权、偏移分析使用同一份内存历史。ExecutorReconciliation 在事务外对账|
|persistence|Task、Event、Authorization、Manifest、Client、DemoRetention 六个 Repository 与 Sql 加载器。仅此包操作 JDBC|
|retention|DemoExpiry 在 demo 配置下定时清理，保留角色检查、锚点与只读互斥、15 秒事务超时和跳锁|

事件编号先定位任务。读取服务在可重复读事务中核对任务所有者、复验历史，释放连接后构造报告。任务列表只返回当前所有者的摘要。写服务继续通过行锁串行化同一任务的追加，拒收记录和签名冲突沿用各自原有的提交边界。[设计取舍](../adr/0059-jdbc-boundaries.md)

## 接入与局限

新身份需要管理员核验公钥和契约，按 agenttrust.agents.dir 下的身份目录放置 keys 与 contracts。执行方还需在 agenttrust.executors.file 手工配置。签名与字节约定见 mock-agents/protocol/v60.json。新增业务规则只放在入口、模拟执行方或独立演示模块。

真实流程可观察的边界是收到的签名声明。平台不能证明意图理解正确、字段计算正确，不能检测双方串通隐瞒或在没有独立下界时检测整库回滚。只读进程需同时关迁移，配置验证公钥与原批准目录，建议数据库角色只授予 SELECT。

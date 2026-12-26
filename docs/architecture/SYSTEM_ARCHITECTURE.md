# 系统架构

这篇说明一次操作怎样经过各个应用，以及证据平台内部怎样划分。应用之间的分工见[业务端与追溯台](APPLICATIONS.md)，信封和接口格式见[协议](../protocol/SELF_DESCRIPTION.md)。

## 请求路径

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

1. 浏览器把操作交给业务端。业务端生成消息编号并签名，提交到采集端口的 `/v1/client`。
2. 平台事务结束后，业务端才把凭证交给编排方。
3. 智能体用自己的密钥签署信封，直接向平台上报。
4. 执行方先向平台查询结论，得到放行后才执行，然后提交回执。
5. 用户从业务端打开追溯台，追溯台通过 `/v1/query` 读取报告。

平台只在读取对账清单时主动连接执行方。它不抓取智能体的自描述，也不向入口智能体发请求。

采集和查询使用两个端口。采集端口只认已登记公钥的签名信封。查询端口核对查询令牌和用户摘要，健康检查另走一个入口。

## 平台模块

代码在 `backend/src/main/java/com/agenttrust` 下，按职责分包：

|目录|入口与职责|
|---|---|
|web|`QueryAccess`、`QueryApi` 和 `AgentApi` 处理只读查询，`EvidenceListener` 在独立端口接收签名原件|
|protocol、contract、evidence|信封与公钥目录，契约与字段规则，平台密钥与锚点|
|directory|`ManifestService` 核验自描述，在事务内按身份取得咨询锁，处理重复登记和轮换|
|ledger|`ClientProtocol` 与 `AgentProtocol` 控制写事务，`TaskDeclarations` 写声明，`MandateService` 管理授权和凭证。`EvidenceJournal` 与 `EvidenceAudit` 复验并重建历史|
|trace|`TaskQueryService` 控制读取快照，`TraceReportBuilder` 生成报告，`ExecutorReconciliation` 在事务外对账|
|persistence|六个 Repository 与 SQL 加载器，只有这个包操作 JDBC|
|retention|`DemoExpiry` 在 demo 配置下定时清理过期任务|

访问数据库的写法和边界见 [ADR 0059](../adr/0059-jdbc-boundaries.md)。

## 写入

`AgentProtocol` 先验签，再在短事务中锁定任务并分派消息：

- `AgentCalls` 处理调用登记、收到确认和运行结束，`CallRetryPolicy` 检查能否重试。
- `CallResults` 校验结果，记录见证、来源和敏感字段。
- `ExecutionSettlement` 保存签名查询、平台答复和执行回执。
- `Delegation` 逐级核对受限委派，通过后由平台签发专属凭证。
- `InputEvidence` 核对输入接收方和观察者各自提交的原件。

同一任务的追加由任务行锁串行化。同一身份的登记由 `ManifestService` 串行处理。

`DecisionEngine` 按[固定顺序](../protocol/SELF_DESCRIPTION.md#54-结论)给出结论，执行方查询、历史评估和回放共用这一份规则。证据受损时，`UntrustedEvidenceResponse` 只对仍可核实绑定关系的调用凭证签发否定答复。

## 读取与复验

想从源码理解追溯，可以按这条路径读：

```text
QueryApi.trace
  → TaskQueryService.trace       可重复读事务，核对所有者
  → EvidenceJournal.load         读取事件和原件，核对链、签名与锚点
  → EvidenceAudit                对照已签事件复核契约、授权和结果
  → ExecutionBindings            关联每次查询、结论和回执
  → TraceReportBuilder           从同一份快照生成报告
  → BackwardTraceBuilder         只在按事件查询时派生关系与缺口
```

平台每次加载都重读完整历史，重算每条事件的摘要和链头，再核对外部锚点。核验完成并释放连接后才构造报告。`BackwardTrace.upstream` 沿反向邻接表查找上游，`VerdictReplay` 从历史前缀恢复状态并重放判定，`Completeness` 合并完整度。工作台只对返回的报告做折叠、分层和选择。报告内容见[事件追溯报告](../protocol/TRACE_REPORT.md)。

`ExecutionBindings` 核对每次查询、平台结论、签发前链头和回执。写入端与读取端共用同一套关联规则，只有写入端会拒绝未来的执行时间。复验只需要公钥，不要求执行方在线。见 [ADR 0054](../adr/0054-execution-verdict-binding.md)。

`ExecutorReconciliation` 在读事务结束后，才向配置文件中的执行方查询清单，并逐份核验回执签名。读不到台账时，不能据此认为操作没有发生。

### 缓存

三种进程内缓存只减少重复工作，不改变核验范围：

|缓存|命中时省掉|每次仍执行|
|---|---|---|
|`Sql`|重新读取 SQL 文件|绑定参数并查询当前快照|
|`VerifiedEnvelopes`|同一验证方、消息类型和原始信封的验签|核对消息属于当前事件|
|`VerifiedHeads`|同一公钥编号、链头和签名的验签|重算摘要和链头，与库中记录比对，再检查锚点|

为什么命中缓存仍不能跳过历史核验，见 [ADR 0065](../adr/0065-verified-heads.md)。

## 部署只读进程

只读进程要同时关闭迁移，配置验证公钥和原批准目录。建议给它的数据库角色只授予 SELECT。

接入新智能体时，由管理员核验公钥和契约，并放到 `agenttrust.agents.dir` 下的身份目录。执行方还要写入 `agenttrust.executors.file`。签名与字节约定见 [`mock-agents/protocol/v60.json`](../../mock-agents/protocol/v60.json)。业务规则放在入口智能体、模拟执行方或独立演示模块中，不进入平台。

平台看不到什么，见[信任模型](TRUST_MODEL.md)。

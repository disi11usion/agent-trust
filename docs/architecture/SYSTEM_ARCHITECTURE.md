# 系统架构

平台独占 PostgreSQL 和平台私钥。浏览器只访问[业务端与追溯台](APPLICATIONS.md)。智能体按[协议](../protocol/SELF_DESCRIPTION.md)直接上报，平台只在对账时主动访问管理员配置的执行方。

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

采集端口只接受签名信封。业务端在平台提交事务后转交凭证。执行方查询结论后自行决定是否执行，并独立记账。查询端口检查令牌和用户摘要。

## 平台模块

[Java 源码](../../backend/src/main/java/com/agenttrust)按职责分包。

|目录|入口与职责|
|---|---|
|web|`QueryAccess`、`QueryApi` 和 `AgentApi` 处理只读查询，`EvidenceListener` 在独立端口接收签名原件|
|protocol、contract、evidence|信封与公钥目录，契约与字段规则，平台密钥与锚点|
|directory|`ManifestService` 核验自描述，在事务内按身份取得咨询锁，处理重复登记和轮换|
|ledger|`ClientProtocol` 与 `AgentProtocol` 控制写事务，`TaskDeclarations` 写声明，`MandateService` 管理授权和凭证。`EvidenceJournal` 与 `EvidenceAudit` 复验并重建历史|
|trace|`TaskQueryService` 控制读取快照，`TraceReportBuilder` 生成报告，`ExecutorReconciliation` 在事务外对账|
|persistence|六个 Repository 与 SQL 加载器，只有这个包操作 JDBC|
|retention|`DemoExpiry` 在 demo 配置下定时清理过期任务|

## 写入

`AgentProtocol` 先验签，再在短事务中锁定任务，按消息类型分派。

- `AgentCalls` 处理调用登记、收到确认和运行结束，`CallRetryPolicy` 检查能否重试。
- `CallResults` 校验结果，记录见证、来源和敏感字段。
- `ExecutionSettlement` 保存签名查询、平台答复和执行回执。
- `Delegation` 逐级核对受限委派，通过后由平台签发专属凭证。
- `InputEvidence` 核对输入接收方和观察者各自提交的原件。

`DecisionEngine` 按[固定顺序](../protocol/SELF_DESCRIPTION.md#54-结论)评估申请。证据受损时，只有仍能核实凭证绑定，`UntrustedEvidenceResponse` 才签发否定答复。

## 读取与复验

```text
QueryApi.trace
  → TaskQueryService.trace       可重复读事务，核对所有者
  → EvidenceJournal.load         读取事件和原件，核对链、签名与锚点
  → EvidenceAudit                对照已签事件复核契约、授权和结果
  → ExecutionBindings            关联每次查询、结论和回执
  → TraceReportBuilder           从同一份快照生成报告
  → BackwardTraceBuilder         只在按事件查询时派生关系与缺口
```

每次读取都复验完整历史。释放连接后，`BackwardTrace.upstream` 查找上游，`VerdictReplay` 按签发前状态重放，`Completeness` 分别报告路径、授权范围和执行资格。见[追溯报告](../protocol/TRACE_REPORT.md)。

复验只需要公钥，执行方可以离线。`ExecutorReconciliation` 在事务外另查签名台账，读不到时仍不能排除已执行。

### 缓存

|缓存|命中时省掉|每次仍执行|
|---|---|---|
|`Sql`|重新读取 SQL 文件|绑定参数并查询当前快照|
|`VerifiedEnvelopes`|同一验证方、消息类型和原始信封的验签|核对消息属于当前事件|
|`VerifiedHeads`|同一公钥编号、链头和签名的验签|重算摘要和链头，与库中记录比对，再检查锚点|

命中缓存仍须检查当前锚点，见 [ADR 0065](../adr/0065-verified-heads.md)。

## 部署只读进程

禁用 Flyway，配置验证公钥与原批准目录，数据库角色建议只授予 SELECT。启动选项见[平台说明](../../backend/README.md#配置)，限制见[信任模型](TRUST_MODEL.md)。

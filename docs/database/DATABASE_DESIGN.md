# PostgreSQL 19 数据模型

## EVID-60 备份单元

无新增数据库迁移。数据库与签名材料、商户目录、日历目录和编排已用凭证标记分别形成五份加密归档，归档集校验后整体发布。恢复时不得混用时间点。详见[手册](../deployment/DEMO.md#备份恢复)。

## EVID-59 · 预订

复用 V17 的凭证和 V18 的结论、执行回执表，不需要新迁移。新流程中 meeting_bookings、orders、mock_payments 和 policy_decisions 不新增业务行，历史表仍供只读复验。日历以独立文件限制每个任务和授权版本一笔预订。

## V17 和 V18 · 外部采购执行证据

V17 将 procurement_mandates 主键改为任务、授权版本、凭证编号。部分唯一索引 one_initial_mandate 约束每版至多一张非付款凭证，付款凭证通过组合外键引用本版申请。evidence_messages 增加可空 mandate_id，结束声明用凭证编号占位，历史空值沿用任务编号。原文不改。

V18 的 settlement_conclusions 保存原始查询和平台签名答复，主键为任务、尝试、随机数。受损链的独立拒绝没有事件编号。settlement_executions 按任务和申请唯一，执行编号全局唯一，组合外键指向同一任务、同一申请的具体结论。是否 TRUSTED 还须独立验签和核对。settlement_conflicts 单独保留该申请首份冲突原文。真实模拟业务记录仅在商户的独立文件内，平台的 orders 和 mock_payments 只供旧流程使用。

实测 PostgreSQL 19.0，agent_trust_test，只读事务内对 SettlementStore.verdicts 和 results 的原查询执行 EXPLAIN (ANALYZE, BUFFERS)。分别有 53、18 行的测试表按同一 task_id 取回 3、1 行。均为 Bitmap Heap Scan 加 Bitmap Index Scan，分别用 settlement_conclusions_task_id_event_id_key 和 settlement_executions_task_id_event_id_key，均 shared hit=2，执行 0.034、0.032 ms。已有唯一索引的首列足够，未再建单列索引。小样本热缓存不代表生产性能。

## 旧流程主干

[V1 迁移](../../backend/src/main/resources/db/migration/V1__create_procurement_schema.sql)与后续 V2～V7 共同定义当前结构。本图只列关联主干。Flyway 自身的历史表另计。

```mermaid
erDiagram
    tasks ||--o{ user_intents : versions
    tasks ||--o{ authorizations : confirms
    user_intents ||--o{ authorizations : binds
    authorizations ||--o{ delegations : limits
    delegations o|--o{ delegations : delegates
    tasks ||--o{ execution_events : owns
    authorizations o|--o{ execution_events : contextualizes
    delegations o|--o{ execution_events : scopes
    execution_events o|--o{ execution_events : precedes
    execution_events ||--o{ orders : supports
    execution_events ||--o{ policy_decisions : evaluated
    execution_events o|--o{ policy_decisions : deviation
    orders ||--o| mock_payments : settles
    policy_decisions ||--o| mock_payments : permits
    tasks ||--o| mock_payments : limits
    tasks {
        uuid id PK
        text user_id
        text original_request
        text status
        text domain_id
    }
    user_intents {
        uuid task_id PK,FK
        int version PK
        text domain_id FK
        text intent_type
        jsonb limits
    }
    authorizations {
        uuid id PK
        uuid task_id FK
        int version
        int intent_version FK
        text domain_id FK
        text[] allowed_actions
        jsonb limits
        timestamptz expires_at
        timestamptz revoked_at
    }
    delegations {
        uuid id PK
        uuid parent_id FK
        text agent_id
        text[] effective_actions
        text[] delegable_actions
    }
    execution_events {
        uuid id PK
        uuid task_id FK
        bigint event_no
        uuid parent_event_id FK
        uuid delegation_id FK
        uuid attempt_id
        jsonb output_summary
    }
    orders {
        uuid id PK
        uuid event_id FK
        bigint amount_minor
        text merchant_id
    }
    policy_decisions {
        uuid id PK
        uuid event_id FK
        uuid first_deviation_event_id FK
        text decision
        jsonb rule_results
    }
    mock_payments {
        uuid id PK
        uuid task_id UK,FK
        uuid order_id FK
        uuid decision_id FK
        text idempotency_key UK
    }
```

## 不变量与职责

- taskId 表示业务生命周期，attemptId 区分重试，eventId 是证据主键，parentEventId 表示上游事实，eventNo 为任务内唯一顺序。traceId、spanId、parentSpanId 仅为可空的诊断引用。事件先于授权时允许没有授权上下文。
- authorizationId 标识授权记录，任务内按 version 唯一，另引用 intentVersion。用户归属由组合外键保证。delegationId 绑定具体授权版本、Agent 身份和权限快照。平台身份表、审批表与 AI 分析表推迟到有独立生命周期时再加。
- eventNo 分配需串行化写入方，建议锁任务后取最大序号加一。外键拒绝跨任务引用和部分跨版本引用。父序号更小、无环、链完整、权限不扩大、授权仍有效和合法状态迁移均需服务端校验。应用应只追加历史，当前数据库所有者仍可更新。
- 订单关联同任务同授权版本的事件，每版本最多一张。台账必须关联本任务 PAY / ALLOW 决策，并与订单商户、金额、币种完全匹配。同任务最多一笔，幂等键全局唯一。**仍需网关绑定决策事件和具体命令**，仅凭外键不能证明规则正确、版本最新或请求相同。
- 金额 BIGINT 正整数，以分表示 CNY。时刻使用 timestamptz，API 输出带偏移的 ISO 时间。updated_at 由后续更新语句维护。JSONB 只放脱敏摘要和有版本的规则明细，检索热字段用关系列。暂不建 JSONB 通用索引。

## 查询与执行计划

|查询|路径与索引|
|---|---|
|任务时间线|execution_events 按 task_id 等值、event_no 升序，复用唯一 B-tree|
|指定事件的上游|用 task_id 和 id 或 event_no 定位，递归按同任务父键连接，要求序号递减和限制深度|
|Agent 历史|agent_id 等值后按 occurred_at 降序，复合索引支持最近记录|
|所有关键拒绝|decision = 'DENY' 按 created_at 倒序，局部索引只含拒绝|
|首次偏移|按 task_id 查决策，关联 first_deviation_event_id 的同任务事件，按 event_no 取首项|
|规则原因统计|过滤时间段后横向展开 jsonb_array_elements(rule_results)，按失败项 reasonCode 分组，区分主因次数和所有规则命中次数|
|任务付款|按 mock_payments.task_id 唯一键读取，关联 order_id 和 decision_id 查锁价和决策|

[可复现的递归查询](trace-plan.sql)仅允许在 agent_trust_test 运行。原生脚本默认端口下，从仓库根执行以下命令。

```sh
PGHOST="$PWD/.local" PGPORT=55432 psql -X -U agent_trust -d agent_trust_test -f docs/database/trace-plan.sql
```

2026-12-15 本地 PG 19.0，在事务内生成一个任务和 1,000 条合成事件，从序号 15 反查。实际计划通过 (task_id, event_no) Index Scan 定位，Recursive Union 和 Nested Loop 使用 (task_id, id, authorization_version) 左前缀查父节点 14 次，最后排序 15 行。ROLLBACK 后任务数 0。小样本执行计划仅说明本次访问路径，统计信息和数据分布变化后需要复查。正式验证发现父链截断、父序号倒置或超过上限必须拒绝，不能将查询停止当作到达合法根节点。

## V2 · 签名事件与有类型的边

[V2](../../backend/src/main/resources/db/migration/V2__signed_evidence_graph.sql) 采用增量扩展。旧数据保留，绝不补签。每个新事件即一个检查点，授权签名放在 AUTHORIZE。依据版本关联 authorizations.id。请求摘要落在决策行，非空时同任务同请求只允许一个执行决策。APPEND 由受信平台写入约定保证，数据库所有者可改动底表。

```mermaid
erDiagram
    execution_events ||--o{ execution_event_dependencies : child
    execution_events ||--o{ execution_event_dependencies : upstream
    execution_events ||--o{ policy_decisions : binds
    execution_events {
        uuid task_id FK
        uuid id PK
        uuid root_event_id FK
        text source_type
        int schema_version
        text event_hash
        text history_hash
        text key_id
        text signature
    }
    execution_event_dependencies {
        uuid task_id PK
        uuid event_id PK
        text kind PK
        uuid upstream_id PK
    }
    policy_decisions {
        uuid event_id FK
        text request_hash
    }
```

边主键按 task_id、event_id、kind、upstream_id 排列。反向索引按 task_id、upstream_id 支持下游影响分析。one_signed_root 局部唯一索引保证每任务至多一个协议根。task_owner_history_idx 支持按所有者查最近任务。血缘和报告随读取生成，避免历史副本与事实不一致。回放过去的规则需要保存旧版策略代码，当前只有 procurement-v1。

### 实际计划

在完成集成测试后，从根目录执行下列只读脚本。与前面的单父链实验分开。

```sh
PGHOST="$PWD/.local" PGPORT=55432 psql -X -U agent_trust -d agent_trust_test -f docs/database/dag-plan.sql
```

2026-12-16 本机 PG 19。事件表当时有 177 行，事件查询取 29 行，顺序扫描加 Nested Loop Left Join 和内存排序，执行 0.214 ms。边查询从同任务 49 条中过滤到请求前缀 46 条，顺序扫描加 Hash Join 和内存排序，执行 0.272 ms。小表优化器选择了顺序扫描，未强制使用索引。该结果只说明 SQL 端一次执行，未含网络、映射、验签或 API 开销。重建一次按任务前缀批量取节点和边，在 Java 中做 BFS，避免逐节点查询。

## 授权补充与历史列表 · 2026-12-16

复用 V1、V2。S9 的任务原文不变，user_intents 由 UNRESOLVED v1 追加为 PURCHASE_PRODUCT v2。authorizations 两行各自绑定同号意图，旧行只更新 revoked_at。初始预算为 NULL，v2 取已确认的到手价。无购买权时 OrderAgent 的 effective_actions 是空数组。任务锁串行化确认、撤销与网关操作，授权锁后按数据库实际时间再查最新版本。每个已签申请的决策仍由 one_decision_per_request 限制，第二次验证生成独立申请。

历史列表用 EXISTS 区分已经付款的 COMPLETED 和只做完比价的 COMPLETED。原 task_owner_history_idx 支持按主体倒序读取，mock_payments 的 task_id 唯一索引支持单任务存在性检查。本机 PostgreSQL 19 测试库执行下列只读计划，以最近任务的主体代替应用绑定参数，不打印主体值。

```sql
EXPLAIN (ANALYZE, BUFFERS)
SELECT t.id, t.original_request, t.status,
       EXISTS (SELECT 1 FROM mock_payments p WHERE p.task_id=t.id) AS paid
FROM tasks t
WHERE t.user_id=(SELECT user_id FROM tasks ORDER BY created_at DESC LIMIT 1)
ORDER BY t.created_at DESC LIMIT 100;
```

当时 68 项任务、27 笔付款，实际计划为 InitPlan 取主体（顺序扫描和 top-N heapsort），主查询顺序扫描 tasks、过滤 67 行、quicksort、Limit 返回 1 行，EXISTS 子计划顺序扫描 mock_payments 一次。共享缓冲命中 9，执行 0.113 ms，含选取样本用户。小表实测无需新增索引，不能推断大规模吞吐。

## V3 · 结构化输入与读取计划

[追加迁移](../../backend/src/main/resources/db/migration/V3__structured_inputs.sql) 扩展 signed_envelope 和 one_signed_root 以覆盖 schema 1、2。无新增列，input_summary 沿用 JSONB。未签行不能通过签名反查，旧签名内容不变。迁移会锁表、验证约束和重建部分唯一索引，已有开发实例升级前保留备份。delegations 行约束归属，可信权限以签名 DELEGATE 与 AUTHORIZE 核对。JdbcClient 用两个等长绑定数组和 unnest 一次写入同一事件的所有边，保留逐边触发器和外键。

在项目 agent_trust_test 运行 [dag-plan.sql](dag-plan.sql) 的 EXPLAIN ANALYZE。以最新付款请求为样本，主体通过测试子查询取得。三次查询都命中缓冲。下表为一次真实计划，含 48 节点、75 条边，与 HTTP 总耗时无直接对应关系。

|读取|执行路径|结果行|命中块|执行毫秒|
|---|---|---:|---:|---:|
|定位|execution_events_pkey Index Scan，Nested Loop 连接 task_owner_history_idx|1|10|0.033|
|事件|execution_events_task_id_event_no_key Bitmap Index Scan，Nested Loop Left Join 授权版本索引，quicksort 74 kB|48|18|0.063|
|边|execution_event_dependencies_pkey Index Only Scan，Heap Fetches 75，Merge Join 事件，排序 27 kB|75|42|0.077|

正常读取用最大边界，回退用目标序号。已有 task_id 与 event_no 唯一键支持两者。订单由任务和授权版本唯一索引支持，模拟付款使用任务唯一键，裁决按任务和创建时间读取。没有按节点逐次加载授权、委托、报价或回执。没有新建重复索引。

## V4 · 领域中立的意图与授权 · 2026-12-17

[V4](../../backend/src/main/resources/db/migration/V4__domain_neutral_scope.sql) 把意图和授权表里的采购列（商品类别、预算、币种、数量）折叠进 `limits` JSONB，并在 tasks 上记录 `domain_id`。

- **按任务选领域。** tasks.domain_id 是签名所用的领域标识。user_intents 与 authorizations 通过组合外键 `(task_id, domain_id)`、`(task_id, intent_version, domain_id)` 继承它，改任务的领域会被外键拒绝。即使绕过外键，验签也按任务上的标识进行，已签检查点会失效，而不会换一套规则解释。
- **值统一为字符串。** `limits` 只接受值全为字符串的对象（`jsonb_path_exists` 检查）。Java 侧是 `Map<String,String>`，存取前后可直接用 jsonb 相等比较。
- **采购约束改为按领域生效。** 原先的列级 CHECK 变成 `procurement_intent`、`procurement_authorization` 两条只对 `procurement-v1` 行生效的约束：动作集合、币种格式、数量与预算为规范十进制、PAY 必须有预算并同时授予 CREATE_ORDER，键集合不能多也不能少。
- **裁决表。** policy_decisions.action 的枚举改为通用格式检查。各领域的台账表仍用自己的外键锁定 `(action, decision)`，例如 mock_payments 只接受 PAY / ALLOW。
- **回填。** 现有行按原列值回填，授权的商品类别取自其绑定的意图版本。回填结果与 V1～V3 时期的写入一致，所以重建时由表重新计算的授权快照仍与已签 AUTHORIZE 事件逐字段相等。

实测：用合入 V4 之前的 dev 版 JAR 在空库写入已付款、已拒绝、等待确认后补充授权、待付款四类任务，再由新 JAR 迁移同一库。六个目标请求的 trace-report 除改名的 `requestPreview` 外完全一致，迁移前留下的两笔待付款在迁移后仍能执行。脚本未入库，步骤见 [测试策略](../testing/TEST_STRATEGY.md)。

## V5 · 第二个示例领域

[V5](../../backend/src/main/resources/db/migration/V5__scheduling_domain.sql) 为 `scheduling-v1` 增加两条按领域生效的 CHECK 和自己的台账 meeting_bookings。台账行绑定同任务同授权版本的请求事件和 BOOK_MEETING / ALLOW 决策，每任务一行，幂等键为 64 位十六进制请求摘要，结束时刻必须等于开始加时长。核心表没有为新领域改动。

## V7 · 调用开始记录

[V7](../../backend/src/main/resources/db/migration/V7__signed_call_starts.sql) 追加 call_starts。主键 (task_id, attempt_id) 保证一次尝试只记一条，唯一键 (task_id, start_event_id) 防止重用受理事件。组合外键 (task_id, root_event_id) 指向同任务 execution_events。受信写入器指定 ROOT，读端验签时再核对根身份与摘要。主事务中的授权、委托、起点和终结事件都可能回滚，不能作为独立写入的外键目标。详见 [ADR 0011](../adr/0011-signed-call-starts.md)。

[查询](../../backend/src/main/java/com/agenttrust/evidence/CallStartRepository.java) 以 task_id 过滤后按 started_at、attempt_id 排序。两个唯一索引均以 task_id 开头，保留小结果集内存排序。2026-12-18 在 PostgreSQL 19 的 agent_trust_test 选取 18 次尝试的任务，运行 EXPLAIN (ANALYZE, BUFFERS)。实际为 call_starts_task_id_start_event_id_key Bitmap Index Scan → Bitmap Heap Scan（2 个堆块）→ quicksort（32 kB），18 行，shared hit=10，执行 0.028 ms。单次热缓存查询，不含主链读取、验签和 HTTP。暂未增加单独的排序索引。

## V8 确认恢复

confirmation_runs 每个任务仅一行，主键支持按 task_id 查找和条件更新。组合外键约束 ROOT、结果目标与可空的后续申请均属于同一任务。CHECK 使结果签名和目标同时存在或同时缺失。受理签名与完成签名使用不同规范编码域。V7 旧记录保持原样，不回填无法证明的场景。详见 [ADR 0013](../adr/0013-confirmation-recovery.md)。

## V9 分析建议

review_advice 按独立 UUID 追加，组合外键指向同任务目标事件，记录前缀摘要、LOCAL_MOCK、状态、复核标签和数据库时间。任务与事件组合索引支持查找该目标的记录。约束拒绝未注册的来源和标签。分析没有反向外键进入裁决或执行链，不充当签名证据。

## V11 · 独立拒绝

[迁移](../../backend/src/main/resources/db/migration/V11__rejected_attempts.sql)为 rejected_attempts 增加组合主键 (task_id, attempt_id)。同一尝试无法插入两个结论。组合外键仅指向同任务 ROOT 所在事件，读时再核验根身份。调用者 ID 与摘要、授权三元组分别全有或全无。按任务查找使用主键左前缀，再按时间和尝试排序。正常流程没有拒绝写入。查询不做逐行关联，读者批量载入主图。DemoRetention 先删拒绝表再删事件。独立表无补录、更新或删除 API。

## V12

[短事务迁移](../../backend/src/main/resources/db/migration/V12__short_transactions.sql)为 confirmation_runs 增加成对的租约持有者和过期时间。tool_dispatches 以任务和尝试为主键，同任务受理事件唯一，组合外键还绑定授权版本。终态必须有结束时间，取消后的拒收摘要、时间和原因一起写。清理顺序先派工再证据。

编排器一次读取同任务全部尝试，与签名历史双向核对后在内存取等待项。一个任务通常只有两到三家商户。主键和受理唯一约束都以 task_id 开头，无额外状态索引。PostgreSQL 19 在 agent_trust_test 的 193 行样本中，选取一个有两条等待派工的任务，事务内执行下列查询后回滚。两者均命中 tool_dispatches_task_id_start_event_id_key，索引条件为 task_id，实际各返回两行。首条含 LockRows，shared hit=5，0.036 ms。第二条按状态过滤，shared hit=3，0.009 ms。未强制扫描策略。

```sql
BEGIN;
EXPLAIN (ANALYZE, BUFFERS)
SELECT attempt_id,start_event_id,authorization_version,agent_id,request_digest,status
FROM tool_dispatches WHERE task_id=:'task' FOR UPDATE;
EXPLAIN (ANALYZE, BUFFERS)
SELECT attempt_id FROM tool_dispatches WHERE task_id=:'task' AND status='PENDING';
ROLLBACK;
```

## V13 与 V14

[V13](../../backend/src/main/resources/db/migration/V13__approval_lease.sql) 追加 approval_lease，按是否已有首次完成记录区分租约阶段。阶段二通过原批准申请、已签裁决、版本二授权摘要与版本号验证，不覆盖首次确认记录。

[V14](../../backend/src/main/resources/db/migration/V14__agent_exchanges.sql) 按任务和尝试存储原始派工及可空响应，分别限制到 16 KiB。同一尝试只插入一次，响应仅能从空写入，组合外键绑定 tool_dispatches。校验时用主键左前缀按任务一次读取，按尝试编号在内存匹配。没有额外逐节点查询。清理时先删 agent_exchanges，再删 tool_dispatches。旧本地任务不回填。

## V15 · EVID-56

[V15](../../backend/src/main/resources/db/migration/V15__evidence_messages.sql) 沿用原事件表及其外键，扩展签名约束与唯一根索引到 schema 3，不重写旧签名。evidence_messages 保存请求原文、首次响应与对应事件。一次消息可以生成两个连续事件，event_id 指向这一组的最后事件，两个事件都签入 wireDigest。登记凭证中的 eventId 指向 DELEGATE 或 RETRY。复合外键防止消息引用其他任务的事件。主键首列 task_id 支持按任务整批复验，唯一键避免一个末事件绑定两份消息。

evidence_rejections 没有任务外键。无效签名必须在解析业务编号前拒绝，故清理依赖 received_at 索引和 24 小时期限。该表记录拒收诊断，不属于受平台检查点保护的业务历史。DemoRetention 按外键顺序先删除过期任务的消息再删除事件。未改变旧 agent_exchanges 的存储和复验。

2026-12-23 在 PostgreSQL 19 的 agent_trust_test 上对 IntakeStore.rows 做只读抽查。该模拟任务有 19 条消息、31 个事件，测试身份的订单和付款分别为 0 和 0。下面是此次 EXPLAIN (ANALYZE, BUFFERS) 的关键行，查询按 task_id 等值过滤，省去任务编号。

```text
Bitmap Heap Scan on evidence_messages (actual time=0.022..0.041 rows=19.00 loops=1)
  Heap Blocks: exact=6
  Buffers: shared hit=8
  -> Bitmap Index Scan on evidence_messages_task_id_event_id_key
     (actual time=0.006..0.006 rows=19.00 loops=1)
     Index Searches: 1
Planning Time: 0.260 ms
Execution Time: 0.064 ms
```

规划器使用已有唯一键的左前缀，未增加单列任务索引。该耗时仅对应一次热缓存查询，不含传输和验签。

## V16 · 独立编排与多版授权

[V16](../../backend/src/main/resources/db/migration/V16__external_mandates.sql) 从签名事件对应的 authorization_version 回填旧消息。保留 V15 的 run-end 尝试编号检查，将主键扩展为任务、授权版本、尝试、消息类型，另用部分唯一索引保留普通尝试不可跨授权复用的约束。组合外键同时绑定任务、末事件和版本。procurement_mandates 以任务和版本为主键，凭证号唯一，原文摘要由 AUTHORIZE 绑定。DemoRetention 删除事件前先清理两张子表。

2026-12-23 在已有 V15 数据的 agent_trust_test 升级后只读抽查。两版迁移记录均成功，消息版本空值为 0。抽查时已有 12 个授权至第二版的测试任务，第一版各有一条结束，第二版 6 条已经结束、另外 6 条尚无结束，没有重复。新建临时 schema 也从 V1 迁移至 V16。

任务历史的 external 提示只定位首事件，不授予权限，选定任务后仍以已核验图为准。对一个有两版凭证的模拟任务及其持有者执行 EXPLAIN (ANALYZE, BUFFERS)，以下摘录关键行，省去身份与编号。

```text
Limit (actual time=0.148..0.149 rows=1.00 loops=1)
  -> Index Scan using task_owner_history_idx on tasks
     SubPlan exists_1
       -> Index Only Scan using mock_payments_task_id_key on mock_payments
     SubPlan expr_1
       -> Index Scan using one_signed_root on execution_events
          Index Cond: (task_id = t.id)
          Buffers: shared hit=4
Execution Time: 0.174 ms

Sort (actual time=0.031..0.031 rows=2.00 loops=1)
  Sort Key: authorization_version
  -> Seq Scan on procurement_mandates (actual time=0.018..0.019 rows=2.00 loops=1)
     Rows Removed by Filter: 62
     Buffers: shared hit=6
Execution Time: 0.041 ms
```

任务列表命中已有持有者与签名根索引。凭证查询已由组合主键覆盖，在当时仅 64 行的小表上规划器选择顺序扫描。不增加重复索引。上述单次查询耗时不含证据重建或网络时间。

# 数据库设计

这篇说明证据怎样存放、平台怎样读取，以及每次迁移改了什么。升级已有数据库之前，先看[不可逆的迁移](#不可逆的迁移)。

## 主要的表

|表|内容|
|---|---|
|`tasks`|任务、所有者和当前链头 `signed_head`|
|`execution_events`|平台签名的事件，按 `task_id` 和 `event_no` 排成链|
|`evidence_messages`|智能体的签名原件和平台的签名答复|
|`client_messages`|业务端的签名原件|
|`task_declarations`|入口智能体的声明|
|`authorizations`、`task_mandates`|各版授权与签发的凭证|
|`agent_contracts`、`agent_manifests`|按原始字节去重的契约，以及每个身份最新的登记|
|`task_contracts`|授权时冻结的契约和清单|
|`evidence_salts`|敏感字段的盐|

原件、签名答复、事件和链头在同一个事务中写入。复验只使用数据库中的原件、冻结契约、公钥和配置的锚点。

`attempt_id` 的含义随表而变：

|表|普通消息|委派|观察|
|---|---|---|---|
|`execution_events`|调用尝试号|委派号|沿用调用尝试号|
|`evidence_messages`|消息键|委派号|独立消息号|

规则快照保存在 `VERDICT` 事件的 `input_summary` 中，结论的签名信封保存在 `signed_reply`。历史摘要能保护什么，见 [ADR 0071](../adr/0071-evidence-replay.md)。

## 迁移

程序启动时，Flyway 自动执行尚未应用的迁移。

### 不可逆的迁移

**V22 会删除旧协议的任务，V25 会删除未使用的委托结构，两者都不能撤回。** 合并前先用以下只读 SQL 在原版本上检查。它与 V22 的清理条件相同，适用于 V18 起的库：

```sql
SELECT count(*) AS tasks_to_delete
FROM tasks t
WHERE t.domain_id <> 'agent-trust-60'
  AND NOT EXISTS (
    SELECT 1 FROM execution_events e
    WHERE e.task_id = t.id AND e.event_type = 'ROOT'
      AND e.schema_version = 4
      AND e.input_summary->>'protocolVersion' = '60'
  );
```

V22 不操作执行方文件、归档或外部锚点。旧格式台账应离线保存，不能把未核验的旧行当作新版的执行事实。清理的理由见 [ADR 0049](../adr/0049-retirement.md)。

### 各版本的改动

|版本|改动|
|---|---|
|V19|新增 `agent_contracts` 与 `agent_manifests`。契约按原始字节摘要去重，每个身份只保留最新有效期的声明|
|V20|新增 `task_contracts`、`task_declarations` 和 `evidence_salts`。任务的 `signed_head` 对照最后一个事件的链头。授权前只允许写入 `ROOT`、`REQUEST` 和 `DECLARE`，事件 schema 为 4，允许空动作授权|
|V21|用 `task_mandates` 视图过渡|
|V22|清理旧任务和旧协议专用表，详见下文|
|V23|统一凭证表的主键、外键、唯一约束和非空约束名称，随约束创建的索引同步改名，不改变行|
|V24|新增 `client_messages`，保存业务端原件|
|V25|删除 `delegations` 表、`execution_events.delegation_id` 及其外键和检查约束，以及没有查询使用的 `execution_events_agent_time_idx`|
|V26|`task_contracts` 新增 `frozen_manifest`，授权时保存签名清单|
|V27|`evidence_messages` 增加三种消息类型：`delegation-request`、`input-receipt` 和 `context-observation`|

### V22 · 清理旧协议

- 任务的域和签名根标记，只要有一处属于 AgentTrust 自描述证据协议（v60），就不会被删除。标记冲突导致约束不满足时，整个事务失败。
- 旧任务在以下表中的行会被删除：`evidence_messages`、`procurement_mandates`、`evidence_salts`、`task_declarations`、`task_contracts`、`execution_events`、`delegations`、`authorizations`、`user_intents`、`tasks`。
- 契约、最新自描述和不能可靠归属任务的拒收记录会保留。
- 14 张旧协议专用表被完整删除。如果其中有应保留任务的记录，迁移中止。它们是 `review_advice`、`mock_payments`、`meeting_bookings`、`orders`、`policy_decisions`、`settlement_conflicts`、`settlement_executions`、`settlement_conclusions`、`agent_exchanges`、`tool_dispatches`、`confirmation_runs`、`rejected_attempts`、`call_starts`、`execution_event_dependencies`。
- 移除旧的边校验函数和场景限制，以及授权的 `max_executions`。次数限制已经在签名授权中。
- 移除事件的 `trace_id`、`span_id`、`parent_span_id`、`duration_ms` 和 `error_code`。
- 凭证表改名为 `task_mandates`，目标列改名为 `request_id`。

### V24 · 业务端原件

- 消息 UUID 是幂等键，事件 UUID 唯一。任务和事件的组合外键级联删除，清理时仍显式先删原件。
- 完整信封的二进制上限为 32768 字节。
- 锁的顺序是消息事务咨询锁、任务行锁、事件和附表、链头。新任务依靠主键约束。
- `history.sql` 在同一次快照中左连接原件，不会按事件逐条查询。

### V25 · 委托结构

AgentTrust 自描述证据协议（v60）从签名事件重建转交关系，不写 `delegations` 表。迁移先锁表核对，表中有行或字段有值就中止。

旧程序在禁用 Flyway 时仍可只读复验。但 demo 配置的定时清理会访问已删除的表，所以不能再用旧程序清理。

### V26 · 冻结清单

- `frozen_manifest` 是可空的 `bytea`，存在时长度为 1 至 32768 字节。旧行保留空值，不用当前清单回填。
- 新授权在同一事务中批量保存原件，签名事件的 `manifestDigest` 绑定整套清单。原件丢失时，禁止退回 `first_body`。
- `first_body` 只保存第一次登记，轮换不再覆盖它。读取时只在冻结清单为空时才取它，避免传输两份清单。
- 已有的任务版本和身份主键足以完成批量查询，没有新增索引。每次授权增加的存储与清单大小成正比。
- 升级前保留数据库、历史公钥和契约。旧版本不理解新的绑定，不应继续写入。

### V27 · 消息类型

只替换 `evidence_messages_kind_check`，保留原来的六种类型。没有新表或索引，也不回填或删除数据。迁移需要短时锁表，并校验已有的行。

旧程序不理解受限凭证，运行旧程序前必须确认任务没有新事件。

## 访问数据库

平台使用 JdbcClient 和 PostgreSQL 19。查询代码在 [persistence](../../backend/src/main/java/com/agenttrust/persistence)，较长或较复杂的语句放在 [sql](../../backend/src/main/resources/sql)，单表短语句可以内联。SQL 文件名由代码指定，按 UTF-8 读取，始终使用应用类加载器。缓存中只有 SQL 文本，不包含参数、查询结果、原件或连接。设计取舍见 [ADR 0059](../adr/0059-jdbc-boundaries.md)。

|模块|怎样访问|
|---|---|
|task|任务列表按所有者及域过滤，按创建时间倒序，最多 100 条。写入前按主键 `FOR UPDATE`，读历史不加行锁|
|evidence|按 `task_id` 和 `event_no` 读取，消息、凭证和声明以任务与事件双键左连接。原始信封保留 `bytea`。盐以 Base64 字符串绑定为 JSON，写入时还原|
|authorization|契约快照与授权版本分开查询，避免每个事件乘以所有身份。写入时把身份到契约摘要的映射作为一个参数，用 `jsonb_each_text` 展开|
|manifest|同一身份的登记用事务级咨询锁串行化。登记调用时，把调用方、接收方和可选见证方去重后一次取回原件，再逐一核验|
|retention|一次按时间和 ID 选取不超过 100 个过期任务，用 `FOR UPDATE SKIP LOCKED` 跳过在途写入。按外键顺序删除子表，再检查删除的任务数|

执行事件有唯一索引 `(task_id, event_no)`，消息、声明和凭证按 `(task_id, event_id)` 唯一关联。

### 读取次数

读取单个任务需要五次查询，分别取任务头、带原件的事件、契约、字段盐和授权。按事件查询时，定位任务再多一次。

锚点巡检每批最多 16 个任务，N 个目标共 5 × ⌈N/16⌉ 次读取，主动纳入新任务时另查一次任务编号。每个任务独立计算链头并检查锚点。分批只是为了限制同时持有的原件数量，不限制任务总数。任何一批不完整，都不能当作成功结果。

## 查询计划实测

以下都是本机小样本的单次执行时间，不包括规划、连接、验签、重建和传输，不能据此推算吞吐量。数据量或分布变化后，要重新检查扫描行数、缓冲区和排序开销。

在 V23 的 `agent_trust_test.local_stack` 只读事务中执行 `EXPLAIN (ANALYZE, BUFFERS)`，当时有 186 个任务、7662 条事件：

|语句|返回行|主要计划节点|执行时间|
|---|---:|---|---:|
|task/recent|1|task_owner_history_idx 的 Index Scan，Limit|0.027 ms|
|manifest/list|13|两张小表顺序扫描、Hash Join、Sort|0.259 ms|
|evidence/history，单任务|41|事件、消息按任务 Bitmap Index Scan，凭证和声明 Index Scan，左连接后排序|0.418 ms|
|evidence/history，16 个任务|636|事件用 execution_events_task_id_event_no_key，附表顺序扫描后 Hash Join，按任务和事件号排序|4.114 ms|
|authorization/contracts|13|task_contracts_pkey 的 Bitmap Index Scan 与契约表 Hash Join|0.066 ms|
|authorization/grants|1|authorizations_task_id_version_key 与 user_intents_pkey 的 Index Scan，Nested Loop|0.025 ms|

任务前缀索引已经覆盖选择条件。批量读取时，规划器选择扫描一次小附表并建哈希表，因此没有为这份样本增加重复索引。

后续迁移另外测过两处：

- V24 用两条事件测客户端原件的连接，计划是 Nested Loop Left Join。外侧扫描 `execution_events_task_id_event_no_key`，内侧两次查 `client_messages_task`，命中 5 个共享缓冲块，用时 0.030 ms。复现命令是 `python3 -B -m scripts.integration.client_messages`。
- V26 读取 13 条契约，仍经 `task_contracts_pkey` 位图扫描和哈希连接，单次 0.067 ms。

### 复现单任务查询

先在测试栈生成数据，再从仓库根目录运行。命令使用项目本地套接字和测试库，由 psql 变量代入任务 UUID，应用实际使用 JdbcClient 参数绑定。

```sh
{
  cat <<'SQL'
BEGIN READ ONLY;
SET LOCAL search_path TO local_stack;
SELECT quote_literal(id) AS tasks FROM tasks
WHERE domain_id = 'agent-trust-60' ORDER BY created_at DESC LIMIT 1
\gset
EXPLAIN (ANALYZE, BUFFERS)
SQL
  cat backend/src/main/resources/sql/evidence/history.sql
  echo ';'
  echo 'ROLLBACK;'
} | psql -X -v ON_ERROR_STOP=1 -h "$PWD/.local" -p "${AGENT_TRUST_DB_PORT:-55432}" -U agent_trust -d agent_trust_test
```

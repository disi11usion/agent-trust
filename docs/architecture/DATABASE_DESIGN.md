# 数据库设计

平台默认在启动时执行 Flyway 迁移。已有数据的库请先看[不可逆的迁移](#不可逆的迁移)，备份并在隔离环境验证恢复。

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

写入事务同时提交原件、签名答复、事件和链头。重建使用冻结契约和受信公钥，另查独立锚点。`attempt_id` 按表解释。

|表|普通消息|委派|观察|
|---|---|---|---|
|`execution_events`|调用尝试号|委派号|沿用调用尝试号|
|`evidence_messages`|消息键|委派号|独立消息号|

规则快照保存在 `VERDICT` 事件的 `input_summary` 中，结论的签名信封保存在 `signed_reply`。历史摘要能保护什么，见 [ADR 0071](../adr/0071-evidence-replay.md)。

## 迁移

### 不可逆的迁移

**V22 会删除旧协议的任务，V25 会删除未使用的委托结构，V28 会删除历史拒收原件，三者都不能撤回。** 升级前在原版本上运行下面的只读 SQL，分别统计 V22 和 V28 将删除的数据，适用于 V18 起的库。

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

SELECT count(*) AS rejection_rows_to_delete,
       coalesce(sum(octet_length(raw_body)), 0) AS rejection_bytes_to_delete
FROM evidence_rejections;
```

V22 不操作执行方文件、归档或外部锚点。旧格式台账应离线保存，不能把未核验的旧行当作新版的执行事实。清理的理由见 [ADR 0049](../adr/0049-retirement.md)。

### 各版本的改动

|版本|变化与升级条件|
|---|---|
|V19 至 V21|引入契约、清单和声明，新增 `evidence_salts`。事件 schema 4 允许授权前的原文与声明，`task_mandates` 先以视图过渡|
|[V22](../../backend/src/main/resources/db/migration/V22__retire_legacy_tasks.sql)|删除旧任务和 14 张专用表，移除旧边校验及场景限制。凭证表改名 `task_mandates`，目标列改为 `request_id`|
|V23|统一凭证约束和索引名称，不改行|
|V24|`client_messages` 用消息 UUID 去重，事件 UUID 唯一。组合外键级联删除，信封最多 32768 字节|
|[V25](../../backend/src/main/resources/db/migration/V25__drop_unused_delegations.sql)|删除 `delegations`、`execution_events.delegation_id`、相关约束和 `execution_events_agent_time_idx`。锁表后发现旧行或非空字段即中止|
|V26|`task_contracts.frozen_manifest` 保存 1 至 32768 字节的原件。新授权用 `manifestDigest` 绑定整套清单，旧行不回填|
|V27|只更新 `evidence_messages_kind_check`，增加 `delegation-request`、`input-receipt` 和 `context-observation`。短时锁表校验已有行|
|V28|删除拒绝请求共用的 `evidence_rejections` 表。拒绝响应保留状态码和原因，不再占用证据数据库|

### 保留和回退

- V22 中任务域或签名根任一标记为 v60 就保留。标记冲突违反约束，或旧专用表仍引用应保留的任务时，迁移整体失败。契约和最新登记保留。
- V25 后旧版清理程序会访问已删除的表。旧程序只用于禁用 Flyway 的只读复验，不能执行清理。
- V26 的 `first_body` 只存首次登记，只有旧授权才可使用。新授权丢失冻结原件必须拒绝。保留历史公钥和契约。
- V27 旧程序不识别新事件。回退前核实数据和执行方台账均兼容，见[升级步骤](../deployment/DEPLOYMENT.md#数据库升级)。
- V28 后旧程序会尝试写入已删除的拒收表，只能用于禁用 Flyway 的只读复验，不能接收写入。

## 访问数据库

[persistence](../../backend/src/main/java/com/agenttrust/persistence) 使用 JdbcClient 绑定命名参数。复杂语句从 [sql](../../backend/src/main/resources/sql) 按代码常量名加载，仅缓存 UTF-8 文本。见 [ADR 0059](../adr/0059-jdbc-boundaries.md)。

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

以下数据来自 V23 的 `agent_trust_test.local_stack`。测量时有 186 个任务、7662 条事件，使用只读事务执行 `EXPLAIN (ANALYZE, BUFFERS)`。

|语句|返回行|主要计划节点|执行时间|
|---|---:|---|---:|
|task/recent|1|task_owner_history_idx 的 Index Scan，Limit|0.027 ms|
|manifest/list|13|两张小表顺序扫描、Hash Join、Sort|0.259 ms|
|evidence/history，单任务|41|事件、消息按任务 Bitmap Index Scan，凭证和声明 Index Scan，左连接后排序|0.418 ms|
|evidence/history，16 个任务|636|事件用 execution_events_task_id_event_no_key，附表顺序扫描后 Hash Join，按任务和事件号排序|4.114 ms|
|authorization/contracts|13|task_contracts_pkey 的 Bitmap Index Scan 与契约表 Hash Join|0.066 ms|
|authorization/grants|1|authorizations_task_id_version_key 与 user_intents_pkey 的 Index Scan，Nested Loop|0.025 ms|

任务前缀索引已经覆盖选择条件。批量读取时，规划器选择扫描一次小附表并建哈希表，因此没有为这份样本增加重复索引。

### 后续版本的查询计划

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

# AgentTrust 自描述证据协议（v60）的数据与迁移

## V27 · 扩充签名消息类型

只替换 `evidence_messages_kind_check`，保留原六种并允许 `delegation-request`、`input-receipt`、`context-observation`。无新表、索引、回填或删除。迁移需要短时表锁并校验已有行。运行旧二进制前须确认任务没有新事件，旧程序不理解受限凭证。

`execution_events.attempt_id` 在委派事件存委派号，观察事件沿用调用尝试号。`evidence_messages.attempt_id` 是消息键，分别存委派号或独立消息号。任务、类型和键仍唯一。原件、签名答复、事件与链头同事务写入，沿用原留存与清理。规则快照在 VERDICT 的 input_summary 中，签名信封仍在 signed_reply。只有数据库原件、冻结契约、公钥和必要锚点参与复验，无额外查询。历史摘要的保护范围见 [ADR 0071](../adr/0071-evidence-replay.md)。

## V24 · 业务端原件

`client_messages` 的消息 UUID 是幂等键，事件 UUID 唯一，任务和事件组合外键级联删除。清理仍显式先删原件。完整信封二进制上限 32768 字节。锁顺序为消息事务咨询锁、任务行锁、事件和附表、链头。新任务依靠主键约束。读取 history.sql 在同一次快照中左连接原件，不按事件加查。现有批量查询次数断言保持不变。

专项在 agent_trust_test 临时 schema 用两条事件实际执行 `EXPLAIN ANALYZE`。只投影事件编号和客户端原件的连接采用 Nested Loop Left Join，外侧扫描 execution_events_task_id_event_no_key，内侧按任务和事件两次查 client_messages_task，命中 5 个共享缓冲块，用时 0.030 ms。仅描述此样本，不能外推完整报告性能。复现命令为 `python3 -B -m scripts.integration.client_messages`。

## V26 · 授权时保存签名清单

task_contracts.frozen_manifest 为可空 bytea，存在时限制为 1 至 32768 字节。旧行保留空值，不回填当前清单。新授权在同一事务中批量保存原件，签名事件的 manifestDigest 绑定整套清单。若原件丢失，禁止退回 first_body。历史登记不再被轮换覆盖。批量读取只在冻结清单为空时投影旧登记原件，避免传输两份清单。既有任务版本和身份主键足以完成批量查询，无新增索引。每次授权增加与实际清单大小成正比的存储。最终复测 13 条契约读取仍经 task_contracts_pkey 位图扫描和哈希连接，单次 0.067 ms，仅为本机小样本。升级前保留数据库、历史公钥和契约，旧版本不理解新绑定，不应继续写入。

## V25 · 删除未使用的委托结构

删除 `delegations` 表、`execution_events.delegation_id` 字段及其外键和检查约束，以及没有查询使用的索引 `execution_events_agent_time_idx`。AgentTrust 自描述证据协议（v60）从签名事件重建转交关系，不写这张表。迁移先锁表核对，表中有行或字段有值即中止。**V25 不可逆。** 旧程序禁用 Flyway 时仍可只读复验，但 demo 配置的定时清理会访问已删除的表，不能用旧程序继续清理。

## AgentTrust 自描述证据协议（v60）的迁移

**V22 不可逆。** 新程序启动时 Flyway 自动迁移，合并前请在原有版本单独检查。以下只读 SQL 与清理条件相同，适用于 V18 起的库。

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

- V19 加入 agent_contracts 与 agent_manifests。契约按原始字节摘要去重，身份只保留最新有效期声明。
- V20 加入 task_contracts、task_declarations、evidence_salts。任务的 signed_head 对照最后事件链头，事件 schema 4 只允许 ROOT、REQUEST、DECLARE 在授权前写入。允许空动作授权。V21 用 task_mandates 视图过渡。
- V22 删除旧任务在 evidence_messages、procurement_mandates、evidence_salts、task_declarations、task_contracts、execution_events、delegations、authorizations、user_intents、tasks 中的行。AgentTrust 自描述证据协议（v60）的域或签名根标记任一出现均排除。标记冲突导致约束不满足时事务失败。保留契约、最新自描述和不能可靠归属任务的拒收记录。
- 完整删除 14 张旧协议专用表。若发现它们含应保留任务的记录，迁移中止。表名为 review_advice、mock_payments、meeting_bookings、orders、policy_decisions、settlement_conflicts、settlement_executions、settlement_conclusions、agent_exchanges、tool_dispatches、confirmation_runs、rejected_attempts、call_starts、execution_event_dependencies。移除旧边校验函数、场景限制、旧授权 max_executions 与事件 trace_id、span_id、parent_span_id、duration_ms、error_code。次数限制已在签名 grant 内。凭证表改名 task_mandates，目标列改名 request_id。
- V23 统一 PostgreSQL 自动保留的旧凭证主键、外键、唯一约束和非空约束名称。随约束创建的索引同步改名，不改变行。
- V22 不操作执行方文件、归档或外部锚点。旧格式台账应离线保存，升级时不可把未核验的旧行作为新版执行事实。

复验按 task_id 和 event_no 排序。执行事件使用唯一索引 (task_id,event_no)，消息、声明、凭证按 (task_id,event_id) 唯一关联。新任务表同任务主键前缀支持留存清理。报告只读，不补签数据。详见 [ADR 0049](../adr/0049-retirement.md)。

## 数据库访问与查询计划

EVID-74 沿用 JdbcClient 和 PostgreSQL 19，没有新迁移。生产查询位于 [persistence](../../backend/src/main/java/com/agenttrust/persistence)。长语句、联合查询、批量写入、冲突更新和跳锁语句按职责存入 [sql](../../backend/src/main/resources/sql)。文件名由代码指定，UTF-8 读取，始终使用应用类加载器。缓存中只有 SQL 文本。命名参数、查询结果、签名原件和连接都不进入该缓存。单表短语句可内联。

|模块|操作及约束|
|---|---|
|task|任务列表按所有者及域过滤，按创建时间倒序限 100。写前按主键 FOR UPDATE，读历史不加行锁|
|evidence|按 task_id 和 event_no 读取，消息、凭证、声明以任务与事件双键左连接。原始信封保留 bytea。盐映射以 Base64 字符串绑定为 JSON，集合写入时还原为 bytea|
|authorization|契约快照与授权版本分开查询，避免每个事件乘以所有身份。写入时将身份到契约摘要的映射作为一个参数，通过 jsonb_each_text 展开|
|manifest|登记用同一身份的事务级咨询锁串行化。调用登记按去重后的调用方、接收方和可选见证方集合取原件，逐一验签并核对有效期和冻结契约|
|retention|一次按时间、ID 选取不超过 100 个过期任务，FOR UPDATE SKIP LOCKED 跳过在途写入。按外键顺序删除子表，再检查删除任务数|

单任务的五次读取分别是任务头、带原件的事件、契约、字段盐和授权。事件定位额外一次。锚点巡检对 N 个目标分批，最多 16 个任务一批，共 5 × ⌈N/16⌉ 次读取，主动纳入新任务时另查一次任务编号。每个任务独立计算链头并检查锚点。批量大小限制同时持有的原件数量，不限制任务总数。拒绝将不完整的批次当作成功结果。

### 本机实测

在 V23 的 agent_trust_test.local_stack 只读事务中执行 EXPLAIN (ANALYZE, BUFFERS)。当时有 186 个任务、7662 条事件。取最新的一条任务及最近 16 条任务，代入同一份 history.sql。

|语句|返回行|主要计划节点|执行时间|
|---|---:|---|---:|
|task/recent|1|task_owner_history_idx 的 Index Scan，Limit|0.027 ms|
|manifest/list|13|两张小表顺序扫描、Hash Join、Sort|0.259 ms|
|evidence/history，单任务|41|事件、消息按任务 Bitmap Index Scan，凭证和声明 Index Scan，左连接后排序|0.418 ms|
|evidence/history，16 个任务|636|事件用 execution_events_task_id_event_no_key，附表顺序扫描后 Hash Join，按任务和事件号排序|4.114 ms|
|authorization/contracts|13|task_contracts_pkey 的 Bitmap Index Scan 与契约表 Hash Join|0.066 ms|
|authorization/grants|1|authorizations_task_id_version_key 与 user_intents_pkey 的 Index Scan，Nested Loop|0.025 ms|

任务前缀索引已覆盖选择条件。批量读取时，规划器选择一次扫描小附表并建哈希表，未为这份样本增加重复索引。数据量或分布变化后应重新检查扫描行数、缓冲区和排序开销。以上是单次 SQL 执行样本，不包括规划、连接、验签、重建和传输时间，不据此推算吞吐量或提速百分比。

可在已有测试栈生成数据后，从仓库根目录复现单任务查询。以下使用项目本地套接字和测试库，用 psql 的变量代入选中的任务 UUID。应用实际调用使用 JdbcClient 参数绑定。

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

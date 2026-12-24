# 版本 60 数据与迁移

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
- V22 删除旧任务在 evidence_messages、procurement_mandates、evidence_salts、task_declarations、task_contracts、execution_events、delegations、authorizations、user_intents、tasks 中的行。协议 60 的域或签名根标记任一出现均排除。标记冲突导致约束不满足时事务失败。保留契约、最新自描述和不能可靠归属任务的拒收记录。
- 完整删除 14 张旧协议专用表。若发现它们含应保留任务的记录，迁移中止。表名为 review_advice、mock_payments、meeting_bookings、orders、policy_decisions、settlement_conflicts、settlement_executions、settlement_conclusions、agent_exchanges、tool_dispatches、confirmation_runs、rejected_attempts、call_starts、execution_event_dependencies。移除旧边校验函数、场景限制、旧授权 max_executions 与事件 trace_id、span_id、parent_span_id、duration_ms、error_code。次数限制已在签名 grant 内。凭证表改名 task_mandates，目标列改名 request_id。
- V23 统一 PostgreSQL 自动保留的旧凭证主键、外键、唯一约束和非空约束名称。随约束创建的索引同步改名，不改变行。
- V22 不操作执行方文件、归档或外部锚点。旧格式台账应离线保存，升级时不可把未核验的旧行作为新版执行事实。

复验按 task_id 和 event_no 排序。执行事件使用唯一索引 (task_id,event_no)，消息、声明、凭证按 (task_id,event_id) 唯一关联。新任务表同任务主键前缀支持留存清理。报告只读，不补签数据。详见 [ADR 0049](../adr/0049-retirement.md)。

## 一次本机执行计划

对隔离库 V22 的 local_stack，在只读事务执行 EvidenceJournal.EVENTS 的 EXPLAIN (ANALYZE, BUFFERS)。某任务返回 47 行。规划器以 task_id 经 Bitmap Index Scan 读取 47 个事件、2 个凭证和 29 份消息，再左连接 1 份声明，最后按事件号排序。两次 Hash Left Join 与一次 Nested Loop Left Join。规划耗时 0.763 ms，SQL 执行耗时 0.216 ms。此单次数据不含验签、网络与序列化，不代表吞吐量。V23 只改约束名。

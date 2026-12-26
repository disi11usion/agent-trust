# 45 · 从一张回执读懂数据库访问层

想核对一张付款回执时，先问两个问题。查询要读哪几类行？读到的内容满足哪些条件后才能作为证据？

## 1. 沿请求找到快照

从 [QueryApi](../../backend/src/main/java/com/agenttrust/web/QueryApi.java) 的 trace 开始。控制器读取事件编号、所有者摘要和可选的字段。再看 [TaskQueryService](../../backend/src/main/java/com/agenttrust/trace/TaskQueryService.java)。它先定位任务，随后在只读可重复读事务中调用 EvidenceJournal.load。事件 ID 本身不给任何人访问权。

同一任务可能正在补报回执。若各条查询使用不同快照，就可能读到补报前的链头和补报后的消息。可重复读让任务头和后续四类结果共用一致视图。报告生成只需要内存中的历史，数据库连接可以先归还连接池。

## 2. 看懂五次读取

|顺序|阅读位置|核对内容|
|---|---|---|
|1|TaskRepository.headers|任务域、所有者、任务原文与签名链头|
|2|[history.sql](../../backend/src/main/resources/sql/evidence/history.sql) 与 EventRepository 的 EVENT|事件、签名答复、原始消息、运行凭证和声明|
|3|[contracts.sql](../../backend/src/main/resources/sql/authorization/contracts.sql)|每版授权冻结的身份和契约批准件|
|4|EventRepository.salts|按事件和字段还原核验敏感值所需的随机盐|
|5|[grants.sql](../../backend/src/main/resources/sql/authorization/grants.sql)|授权版本、声明摘要、动作集合、过期和撤销状态|

事件级请求还需要一次事件到任务的查询。history.sql 用左连接，因为 ROOT 等事件没有独立消息。按任务与事件双键匹配可以避免把其他任务的凭证拼进来。将契约表单独读取，可以避免每条事件重复出现十几次。

## 3. 从行记录到可信历史

[EvidenceJournal](../../backend/src/main/java/com/agenttrust/ledger/EvidenceJournal.java) 的 replay 先核对序号、事件摘要、链头、平台签名和根事件，再打开消息、声明或票据。[EvidenceAudit](../../backend/src/main/java/com/agenttrust/ledger/EvidenceAudit.java) 逐版本对照签名授权、契约和结果，ExecutionBindings 精确核对回执引用的签名结论。最后检查外部锚点。任何一步失败都不能拿部分结果继续画图。

区分三个缓存，可以先看它们各自省掉了哪一步。

|缓存|命中时省掉的工作|仍需执行的工作|
|---|---|---|
|Sql|从资源文件重新读取固定 SQL 文本|绑定参数并查询当前快照|
|VerifiedEnvelopes|对同一验证方、消息类型和原始信封再次验签|核对消息与当前事件的归属|
|[VerifiedHeads](../../backend/src/main/java/com/agenttrust/evidence/VerifiedHeads.java)|对同一公钥编号、重算链头和签名再次验签|重算每条摘要和链头，与库中记录比对，最后检查锚点|

在 [VerifiedHeadsDatabaseTest](../../backend/src/test/java/com/agenttrust/ledger/VerifiedHeadsDatabaseTest.java) 中，先加载根事件，再追加一条请求并连续加载两次。三次分别读取 1、2、2 条事件，实际链头验签次数依次是 1、1、0。把第一条签名替换为第二条的签名，下一次加载仍会拒绝整份历史。

## 4. 为什么两个并发请求不会各自追加同一条回执

读 AgentProtocol.receive 和 TaskRepository.lock。两个请求分别验签，随后争用同一个任务行。先得到锁的事务复验、登记并提交。后一个事务获得锁后重新读取，能判断原文重放或冲突。调用方如果在等待外部网络时持有这把锁，任务的其他操作就会一直排队。因此执行方对账在读事务退出后发起。

## 5. 用测试检验数据库往返

[JournalDatabaseTest](../../backend/src/test/java/com/agenttrust/ledger/JournalDatabaseTest.java) 用真实 PostgreSQL 写入 17 个带签名根事件的任务。监视器统计 JdbcClient.sql 调用，底层语句仍实际执行。按 16 个任务一批，17 个任务共执行 10 条读取。改写一个任务的原文后，整批巡检必须失败。测试使用事务回滚，不保留测试任务。

日常修改仓库类时，运行 `./scripts/check.sh` 即可验证上述数据库约束、锁和查询次数。修改可重复读快照或原件映射时，运行 `./scripts/check.sh full`，再看独立 JVM 能否恢复相同历史。

向面试官解释性能时，把数据库往返、单条查询执行计划和 Java 验签成本分开。减少往返后，逐事件重算摘要和跨表对照仍然保留。对照[数据库计划](../database/DATABASE_DESIGN.md#本机实测)和[回归记录](../testing/TEST_STRATEGY.md)阅读。

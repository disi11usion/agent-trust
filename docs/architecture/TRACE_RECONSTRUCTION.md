# 关键点重建

入口为 TraceService.review，执行时由 CriticalGateway 调用同一 load 和 assess。前端仅给 EXEC_REQ 标识。请求中的 action、主体和参数都从平台绑定的证据解析。授权身份通过所有者令牌查找任务，原文和授权快照在验证后复核。

```text
target = findOwnedRequest(eventId, owner)
nodes, edges = readPrefix(target.taskId, target.eventNo)
index nodes by id and incoming links by child
queue = [eventId]
while queue not empty:
    v = pop()
    if addToVisited(v):
        enqueue all typed upstream references of v
validate root, edge direction, transition, delegation, version and bounds
verify every node digest, rolling history and Ed25519 proof
side = ids(nodes) minus visited
check each required merchant against all ingests and direct decision inputs
resolve lineage using recorded references and trusted transformations
return report with independent integrity, completeness and anomaly fields
```

1. **请求绑定**　任务、当前事件、授权、主体、动作及参数进入摘要。当前实现没有接受独立付款参数的 API。校验未完成前，任何图节点均为待验证数据。
2. **快照**　只读端点使用 PostgreSQL [REPEATABLE READ](https://www.postgresql.org/docs/19/transaction-iso.html)。两条批量 SQL 取事件和边。另有按主键查归属、决策、授权和后续检查点的固定查询。网关事务内先锁任务，其他合法写方共享该顺序。
3. **反向遍历**　BFS 使用 UUID 去重。最多 1024 节点、4096 边、64 层。SQL 多取一条做超限哨兵。全图按 eventNo 校验严格递减的反向边和层数，不依据线程完成时间或时钟排序。
4. **可信度**　校验主父指针、角色、委托、接受、返回、重试、重规划与关键状态，再用独立受信公钥验证签名和内容。未签旧事件不参与正常签名流程。
5. **业务完备性**　按签名授权的 required 集合查全图。不存在合格 INGEST 报 QUOTE，存在却未进比较输入报 DECISION_INPUT。失败或无关旁支本身不会导致拒绝。
6. **视图**　以节点 ID 和边类型投影。先验证、再从已签输入重算总价，独立标出 Comparison 选错和付款变参。缺失证据不推断责任。
7. **输出**　[报告契约](TRACE_REPORT.md)与实际网关写入分离。历史状态和当前能否执行分别判断。

索引与 BFS 为 O(V+E)，哈希需对各节点依赖做 O(Σ d log d) 排序，签名验证 V 次。商户集合首版最多三家。内存为 O(V+E) 加载荷。数据库排序、JDBC 解码和 Ed25519 常数成本需要实测。未实现多级转授、任意多轮审批与跨域远程采集。

## 单次替换的历史边界

验证时间线时，首个授权必须为 v1，后续授权必须紧随旧版 REVOKE 递增，普通事件须匹配当时授权的 ID 和版本。v2 的下单、付款仍按自己的祖先恢复权限与数据，完整前缀同时核验 v1。比价按授权 ID 过滤已采集报价。新授权的 approvedRequestHash 绑定 v1 下单申请，TraceService 按连续的 EXEC_REQ、VERDICT、REVOKE、AUTHORIZE 恢复确认关系，核对原申请摘要和新版执行字段。跨版本关系由已签历史与摘要表达，不跨版建业务依赖边。重建 v1 时不引入之后的 v2 事件，当前有效性单独查最新授权。

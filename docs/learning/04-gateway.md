# 04 · 报告如何约束网关与工作台

## 从选择错误到拒绝

[Assessment.evaluate](../../backend/src/main/java/com/agenttrust/gateway/Assessment.java) 消费 TraceReport，检查已验证事实、委托动作、商品、数量、预算、来源与收款方。相同的 486 元候选，B 为 498 时最低价是 A，B 为 459 时错选 A。第一次明确违规属于 Comparison 的 DECISION。最终拦截点是 CREATE_ORDER，不能生成非法订单后再演示付款。

模板覆盖预算购买、仅查询和待澄清。动作相交针对各自实际委托路径。若把 Search 和 Payment 角色能力求交，合法付款反而无法通过。单次[待审批重验](07-authorization.md) 已支持，多级委托尚未实现。

## 事务边界

从 [ProcurementService.execute](../../backend/src/main/java/com/agenttrust/procurement/ProcurementService.java) 进入 Spring 代理，锁任务后调用 CriticalGateway.enter。MANDATORY 确保网关加入已有事务。任务行已存在，首次付款时也能取得排他锁。授权读取最终检查数据库时钟，撤销共用任务锁。数据库 READ COMMITTED 下，等待者获得锁后才能看见已提交回执。

```sql
SELECT id,user_id,original_request,status FROM tasks
WHERE id=:task AND user_id=:user FOR UPDATE
```

网关只消费重新读取的事件，成功条件收敛到不可变 Command。order 或 pay 执行器用绑定参数落库。拒绝也正常返回，让 policy_decisions 提交。可信前缀才能继续签 VERDICT。数据库异常整笔回滚。重复执行以已签请求摘要查回执，V1 的 UNIQUE(task_id) 与订单、商户、币种和金额复合外键进一步兜底。

## 工作台如何复查

[useWorkbench](../../frontend/src/app/useWorkbench.ts) 按任务查历史，再按选中事件调用只读重建。旧裁决、历史快照重验、当前授权分栏展示。前端不签名、不决定结果。[graph.ts](../../frontend/src/lib/graph.ts) 依据后端 causalNodes 和 typed edges 投影视图，默认按 delegationId 折叠，点击时间线可查看每条事实。布局按依赖层级排布，跨层边绕行。画布简化平行连线，精确类型以检查器为准。

## 动手验收

按 [演示指南](../DEMO_GUIDE.md) 付款前撤销。历史授权快照仍有效可验，当前授权失效，实际执行写拒绝。运行 ./mvnw verify，真实 PostgreSQL 32 个独立后端 PID 对同一请求只有一个首次执行和 31 个重放。回滚测试先执行再强制回滚并从外部读取，确认没有残留成功记录。前端执行 bun run test 和 bun run test:e2e，覆盖刷新重建、切换旁支和实际模拟付款。

**为什么不能把 ALLOW 存在浏览器等一会再付款？** 查询与执行之间授权可能撤销，订单也可能变化。网关重新验证并持锁，浏览器只给事件 ID。

**能否保证外部支付只发生一次？** 事务只覆盖同一 PostgreSQL 数据库的本地副作用。网络执行还需对端幂等、结果查询与补偿。当前高并发时整条链重复验签会延长持锁时间，后续应先测锁等待，再评估可安全复用的验证结果。

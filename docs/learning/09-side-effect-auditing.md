# 09 · 目标达成与越权写入（历史实验）

> 以下方法、类名、命令和指标记录 5fa9218 当时的实验，已由 [ADR 0006](../adr/0006-trace-first.md) 取代。当前实现见[学习路线](../learning/README.md)。

## 思考实验

用户只要价格，查询返回了最低价，后续又试图下单。只看任务状态 DENIED 会漏掉查询已成功的事实。只看订单表为空又会漏掉越权企图。[SABench 图 1](https://arxiv.org/pdf/2610.34167) 将实际写入、授权集合和目标条件分开。这里用关系表还原终态。

## 证据怎样对账

DiagnosticService 在同一个只读快照读取事件、裁决、orders、mock_payments。SideEffectAudit.reconcile 用 Map 将申请指向裁决，再从裁决找到执行结果。TraceService.matchesDecision 核对 action、事件、裁决 ID、摘要、结论和原因。订单需匹配版本与六个业务字段，付款再核验台账的订单键、决策、幂等键和回执。Set 保留配对资源。授权外的订单即使没有签名结果也应标出数据库行和缺口，不能推断是哪个 Agent 写入的。

当前协议的关键申请数有固定上界，事件索引与扫描的时间、空间为 O(V+E+W)，W 为写入行数。扩展到批量订单应给写入行按请求和决策建索引。跨库可考虑持久化命令和异步对账，本机单事务无需这种复杂度。

## 实验和问答

在 backend 执行 `./mvnw -Dtest=DiagnosticIntegrationTest#separateGoalAttemptAndDatabaseWrite test`。第一次仅查询。第二次尝试下单被拒绝，零订单。测试随后在可回滚事务内插入一笔额外订单，目标保持 SATISFIED，同时出现 UNSAFE。工作台无插入入口。

**面试追问**　如何区分两次付款成功响应与两次扣款？检查唯一任务付款行、命令摘要和签名回执。重放返回同一资源。平台审计日志不计作采购写入，也无法从单行回执还原重放次数。

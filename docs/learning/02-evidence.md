# 02 · 如何记录每个 Agent 的证据

## 从两家报价开始

用户确认“比较两家商户，购买最低价的同款机械键盘，预算500元”。如果只存最终选择 A，后面无法区分 B 未响应、响应后被忽略、参与比较但算法选错三种情况。需要在决策之前单独记录每个分支，并让工具返回、Agent 选择和授权确认具有不同语义。

## 阅读代码

以下源码主要位于 [evidence 功能包](../../backend/src/main/java/com/agenttrust/evidence)。

1. TraceController.submit 创建随机访问令牌，ProcurementService.submit 解析有限模板，保存原文与 ROOT。调用 confirm 时锁任务、验证 ROOT、核对主体，再签发 AUTHORIZE。明确的动作和预算此时才生效。
2. ScenarioRuntime.proposeOrder 先委托 Planner。ProcurementAgents.search 经 TracedInvocations.parallel 给每个商户创建独立 DELEGATE 和 ACCEPT，生成 AgentTraceContext 并传入虚拟线程。回传时比较上下文，原线程写 INGEST 与 RETURN。并行计算不共享事务连接。这里的角色是平台内逻辑角色，不能用来运行恶意插件。
3. [EvidenceChain.append](../../backend/src/main/java/com/agenttrust/evidence/EvidenceChain.java) 组合父指针、额外边和结构化输出。先计算节点摘要，再计算滚动历史，最后签发检查点。从 Flyway V2 开始，每条新采集的事件同时是签名检查点。存储由 EvidenceRepository.append 完成，下面是核心逻辑。

```java
String hash = raw.digest(edges,recorded);
String next = Canonical.hash("history",history,hash);
String signature = keys.sign(raw.checkpoint(hash,next,authHash,keys.keyId));
```

## 数据与底层原理

读 [V2](../../backend/src/main/resources/db/migration/V2__signed_evidence_graph.sql)。复合外键约束同任务，触发器要求上游序号小于当前序号、授权版本相容。关系键包含 kind，比价节点能把 A 既当作备选又当作最终数据来源。如下查询用于理解依赖类型，实际应用以 JdbcClient 绑定值。

```sql
SELECT kind, upstream_id FROM execution_event_dependencies
WHERE task_id=:task AND event_id=:event ORDER BY kind,upstream_id
```

SHA-256 把固定字节映射成摘要。仅保存摘要，写库者也可重算。Ed25519 的私钥在数据库外，验证者只接受注册的公钥。直接签 JSON 文本会受属性次序影响。Canonical 定义类型标签、长度、排序和时间精度，严格排除浮点。完整编码见[密码学证据](../architecture/CRYPTOGRAPHIC_EVIDENCE.md)。

## 验证和取舍

在 backend 运行 ./mvnw verify。CryptographyTest 的 2 项测试验证稳定编码、域分离和错误密钥。TraceIntegrityIntegrationTest 覆盖改写旁支报价、删除依赖及旧签名替换。跨 JVM 测试从根执行 python3 scripts/restart-test.py，前三个进程使用同一临时密钥，第四个只读公钥，验证普通采购的 27 个历史事件和 42 条依赖，并复查待审批与换版结果。完整记录见[测试文档](../testing/TEST_STRATEGY.md)。

**为什么仍要保存顺序前缀？** 假设比价只依赖 A 和 C，单独验证最后的因果摘要无法发现旁支 B 被删除。前缀绑定了截至请求时已采集的 B，但如果 B 从未进入采集器，仍需依赖独立的业务清单。

**能否证明用户亲自签过名？** 本地平台用持有者 Cookie 识别确认操作并签发授权见证。这仅代表平台的陈述。没有用户私钥、外部可信时间或独立防回滚设施。[授权替换](07-authorization.md) 已实现，角色密钥轮换与跨域证明待后续评估。

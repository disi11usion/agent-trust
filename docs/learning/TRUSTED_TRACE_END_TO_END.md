# 从用户确认到公钥复验，一次会议预订的可信追溯

**笔试题**　已知一个预订申请的事件 ID，怎样证明系统使用了每位参会人的真实查询结果、选择了最早的共同空闲时段，并且确实按该申请写入了本地日历？

先分四步答。核验平台见证的字节，恢复合法调用与授权，按业务规则复算输入和选择，再把实际台账与裁决和签名结果配对。每一步都可能独立失败。以下只讨论 AgentTrust 已实现的本机模拟。

## 1 · 先确定用户同意了什么

在工作台选择“会议排期”，输入“为ann,bob,cai预约一个30分钟会议”。原文没有给出具体开会时间。该模板固定以 09:00～18:00 为工作窗口，采用半小时网格和最早可行时段。用户确认候选版本后，平台才发放权限。

[TaskWorkflow.submit 和 confirm](../../backend/src/main/java/com/agenttrust/workflow/TaskWorkflow.java) 先存任务、候选和签名 ROOT。确认时锁定本人任务，复验原文和用户摘要，重新解析 [MeetingIntent](../../backend/src/main/java/com/agenttrust/scheduling/MeetingIntent.java)，检查版本与期限。浏览器 Cookie 的服务端摘要只代表本机持有者。

## 2 · 把权限落实到事件

授权表通过任务、意图版本和领域指向用户确认内容。AUTHORIZE 记录参会人、时长、窗口、动作、次数及起止时间。DELEGATE 的 AUTHORIZATION 边指向该份授权，每次调用还携带 authorizationId、authorizationVersion、delegationId 和 attemptId。CalendarAgent 只能 LOOKUP，SchedulerAgent 只能 SCHEDULE，BookingAgent 提议 BOOK_MEETING。决定能否写台账的是网关。

采购的补充确认展示了版本区别。REQUIRE_APPROVAL 后用户确认原候选及摘要，旧授权撤销，新授权引用已确认请求摘要并重新采价。即使重新采到更低价格，也要防止换成用户未确认的商户。参见 [ProcurementService.approve](../../backend/src/main/java/com/agenttrust/procurement/ProcurementService.java)。

## 3 · 调用边界如何采集

```mermaid
flowchart LR
    U[本机工作台] --> W[TaskWorkflow 确认范围]
    W --> A[MeetingRound 组织排期]
    A -->|提交派工| T[事务外并行查询日历]
    T -->|下一事务核验结果| A
    A --> R[EvidenceRecorder]
    R --> DB[(PostgreSQL)]
    A --> G[CriticalGateway]
    G --> S[TraceService]
    DB --> S
    K[受信公钥] --> S
    S --> G
    G --> E[SchedulingExecutor]
    E --> DB
    U -->|只读重建| S
```

本地模式下，[SchedulingAgents.acceptLookups](../../backend/src/main/java/com/agenttrust/scheduling/SchedulingAgents.java) 先为每个人调用 acceptTool，记录工具名 calendar_freebusy 和 attendee。MeetingRound 提交派工后调用 [TracedInvocations.invokeBatch](../../backend/src/main/java/com/agenttrust/runtime/TracedInvocations.java)，按派发顺序收集回答。平台在下一笔事务中校验和签发。eventNo 是持久化顺序，不能用它猜测哪个并行任务先完成。

本例 ann 忙于 09:00～10:00 和 13:00～14:00，bob 忙于 09:30～11:00，cai 忙于 11:00～12:00。区间按左闭右开判断，12:00 开始不与截至 12:00 的忙碌时段重叠。合法空字符串表示全天空闲。空返回对象、错人、尾逗号和逆序时段产生错误事实。

## 4 · 为什么要有 DAG

同一次排序有一个调用父节点，却同时依赖三份日程，且用户授权提供了计算时长。若只存 parentEventId，可以看到谁调用谁，却无法区分“已查询”和“已采用”。图中箭头从上游指向下游，数据库存下游 event_id 和上游 upstream_id。下图只画与选择有关的部分。

```mermaid
flowchart LR
    I1[ann 原始 INGEST] -->|DATA| A[ann RETURN]
    I2[bob 原始 INGEST] -->|DATA| B[bob RETURN]
    I3[cai 原始 INGEST] -->|DATA| C[cai RETURN]
    A -->|DECISION| D[调度 DECISION]
    B -->|DECISION| D
    C -->|DECISION| D
    S[调度 ACCEPT] -->|INVOCATION| D
    D -->|DATA 和 INVOCATION| R[调度 RETURN]
    R -->|DATA| Q[预订 EXEC_REQ]
    R -->|INVOCATION| L[预订 DELEGATE]
    H[AUTHORIZE] -->|AUTHORIZATION| L
    L --> P[预订 ACCEPT] --> Q
```

## 5 · 一条边能证明什么

|关系|可检查的陈述|仍要验证的条件|
|---|---|---|
|INVOCATION|调用的直接前驱|父节点类型、动作、身份与尝试是否合法|
|AUTHORIZATION|委托来自哪份授权|角色权限、授权范围、时效和版本|
|DATA|返回或命令引用的取值来源|对应字段是复制、选择还是计算，值是否匹配|
|DECISION|决策声明实际考虑了哪些返回|与受理清单、已取得的全部必要输入是否一致|
|RETRY_OF|新尝试由哪次失败触发|委托不变，尝试标识变化，失败不能重复消费|
|REPLAN_OF|新计划替换哪次计划决策|采购还要从 DATA 找到同计划的 NO_STOCK 触发事实|

没有一条边能独自证明整个业务正确。特别是单独看一个签名有效的 DECISION，无法证明 BookingAgent 采用了这次选择。

## 6 · 为什么摘要与签名都要验

[Canonical](../../backend/src/main/java/com/agenttrust/evidence/Canonical.java) 为类型写标签，为可变长度内容写长度，映射按键排序，时间精确到微秒。这样字段顺序、字符串拼接和不同类型不会产生含混解释。[Evidence.digest 与 checkpoint](../../backend/src/main/java/com/agenttrust/evidence/Evidence.java) 的计算可简写如下，实际编码以源码为准。

```text
edgeDigest = H(dependency, relation, upstreamId, upstreamHash)
eventHash  = H(event, schema, identity, context, input, output, ..., sort(edgeDigests))
history    = H(history, previousHistory, eventHash)
signature  = Ed25519.Sign(privateKey, checkpoint(eventHash, history, authorizationHash, domain, ...))
```

H 是带用途区分的 SHA-256。依赖摘要保护父节点选择和关系类型，滚动历史还覆盖没有进入决策的旁支。持有库写权限的人或许能重新计算普通摘要，但为改动后的检查点签发新签名需要平台私钥。只改事件正文、保留旧摘要时，签名可能仍匹配旧摘要，重新计算内容会失败。因此 [EvidenceVerifier](../../backend/src/main/java/com/agenttrust/evidence/EvidenceVerifier.java) 分开报告 signatureValid、hashDagValid、historyValid 和 structuralIntegrity。

## 7 · 从一个 ID 恢复历史前缀

1. [TraceService.review](../../backend/src/main/java/com/agenttrust/trace/TraceService.java) 在只读可重复读事务中按持有者找到目标任务和序号。访问其他人的事件返回 404。
2. 批量加载事件与边。[EvidenceGraph](../../backend/src/main/java/com/agenttrust/evidence/EvidenceGraph.java) 索引节点和入边，检查唯一性、时间顺序、授权及尝试。上游序号严格小于下游，所以合法图不能成环。上限为 1024 节点、4096 边、深度 64。
3. 全图可信时按目标截取前缀。若后缀损坏，独立读取并核验有界前缀。前缀即使可信，也不能证明损坏后缀中的结果。
4. 从目标入队，按直接依赖反向 BFS，每个事件最多展开一次。可达集合为因果节点，前缀其余节点为旁支。单次遍历时间 O(V+E)，这不包括数据库、排序、哈希、验签及领域规则。
5. [TraceReconstructor.describe](../../backend/src/main/java/com/agenttrust/trace/TraceReconstructor.java) 在结构和证明可信后调用领域检查。[SchedulingEvidence](../../backend/src/main/java/com/agenttrust/scheduling/SchedulingEvidence.java) 从预订调用者找到调度返回，再要求唯一 DATA 指向这个返回的父决策。受理清单与 DECISION 输入逐项核对，重复 ID 不得靠集合去重蒙混过关。

**面试追问**　为什么还要看旁支？因为决定是否遗漏 cai 时，必须先知道授权需要 cai，并能从前缀证明确实拿到了她的日程。只读因果子图无法区分遗漏和从未取得。

## 8 · 逐字段解释 12:00～12:30

从报告中取当前事件和字段名，在 parameterLineage 里查相同键。对每个 sources 元素继续查它自己的事件和字段，直到原始记录。[ParameterLineage.paths](../../backend/src/main/java/com/agenttrust/trace/ParameterLineage.java) 用复合键去重，避免枚举全部路径。多个字段可来自同一事件，一份报告里的 parameterPaths 只是事件索引。

- start 沿 BOOK_MEETING 请求、调度返回、调度决策到三份 Calendar RETURN 的 busy，再到对应 INGEST。窗口和时长来自授权。用 [Slots.earliest](../../backend/src/main/java/com/agenttrust/scheduling/Slots.java) 复算网格上的最早共同空闲时间。
- end 在决策处依赖同一事件的 start 和授权的 durationMinutes。12:00 加 30 分钟得到 12:30。attendees 和 durationMinutes 同样可回到 AUTHORIZE。
- 采购换成 [ProcurementLineage](../../backend/src/main/java/com/agenttrust/procurement/ProcurementLineage.java)。从 PAY 回到订单结果、下单请求、比价返回、比价决策、选中报价返回和原始 INGEST。价格 45000 加运费 4000 减优惠 400 得 48600 分。运费缺失时只能报 UNVERIFIED，不能从结果倒算。数值不同报 MISMATCH。外部收款方保留 EXTERNAL_UNTRUSTED。

## 9 · 用对照实验解释签名合法的违规

|操作|平台签名|观察|
|---|---|---|
|三人正常排期|有效|12:00～12:30，ALLOW，核实台账后 COMMITTED|
|遗漏最后一人的日程|有效|只看 ann、bob 得到 11:00，与 cai 冲突。OMITTED_ATTENDEE 和 SLOT_CONFLICT 可以同时出现|
|调度返回的 DATA 换到别的签名分支|有效|首次不一致在 SCHEDULE RETURN，报告 SCHEDULE_SOURCE，DENY|
|每人全天忙碌|有效|NO_COMMON_SLOT，任务 FAILED，执行为 NOT_REQUESTED|
|库中已预订的起止时间同移一秒|原事件仍有效|历史 ALLOW 与原裁决不变，当前台账无法核实，UNKNOWN|
|数据库直接改签名|失败|损坏范围不能用于业务证明。若只损坏结果，仍可独立核验较早申请|

前四项中的分支替换由测试构造，时间改写也只在测试事务进行。工作台提供正常、遗漏、晚选、无解和格式错误场景。

## 10 · 首次偏移和支持证据

先证实异常，再找最早的相关事件。[Assessment.evaluate](../../backend/src/main/java/com/agenttrust/gateway/Assessment.java) 保留多个发现，在目标因果子图中按 eventNo 升序定位，同一事件沿用规则产生顺序。遗漏发生在决策，支持证据还包括未采用的 INGEST。原始报价缺失时不能声称比价者忽略了某个具体值。

Finding 中 agentId 指观察或采用数据的角色，affectedFields 表示规则涉及的字段，evidenceIds 可返回相关证据。它们不能证明主观责任。外部输入先到达和付款申请后来采用它是两个事实。只有确认采用，才能把异常指向相应的付款字段。若台账被改动，系统能给出预期值和实际值，却没有证据判断是谁修改的。

## 11 · 如何把证明变成执行条件

```mermaid
sequenceDiagram
    actor U as 持有者
    participant W as 编排器
    participant D as PostgreSQL
    participant G as CriticalGateway
    participant T as TraceService
    U->>W: 确认候选版本
    W->>D: 锁任务，写授权和调用证据
    alt 找到共同时间
        W->>G: 只交任务和申请 ID 等上下文
        G->>T: 重建申请并核验授权快照
        T->>D: 读取事件、边和授权
        T-->>G: 历史判断
        G->>D: 锁授权、检查时效与既有台账
        G->>D: 写裁决行及签名 VERDICT
        alt 允许
            G->>D: Executor 写模拟台账，签发 EXEC_RESULT
        else 拒绝或等待确认
            G->>D: 仅记录状态，不写执行结果
        end
    else 无共同时间
        W->>D: 签发 FAILURE，任务 FAILED
    end
    U->>T: 按目标 ID 只读复验
    T->>D: 一致快照中核验前缀、后缀和台账
```

[CriticalGateway](../../backend/src/main/java/com/agenttrust/gateway/CriticalGateway.java) 从已签请求取得不可变参数。任务锁串行化同任务操作，授权锁后用数据库实际时间检查时效。订单与付款之间再核对锁定订单。已完成的付款要从核实过的台账重放同一回执。数据库或签发失败整笔回滚，预期工具异常可以作为事实提交。

## 12 · 如何独立证明副作用

[ExecutionCheck.verify](../../backend/src/main/java/com/agenttrust/gateway/ExecutionCheck.java) 用事件 ID 配对请求和裁决行，再核对签名 VERDICT 的裁决 ID、动作、请求摘要、结果与主因。EXEC_RESULT 的调用父节点必须是允许裁决，DATA 指向原始请求。[SchedulingLedger](../../backend/src/main/java/com/agenttrust/scheduling/SchedulingLedger.java) 核对资源、授权版本、摘要、裁决、参会人、精确起止时间和时长。其他领域同任务的孤立写入也会暴露为缺口。

读报告时分别回答四个问题。historicalAssessment 表示当时请求按现有规则如何评价。recordedDecision 与 recordedDecisionStatus 表示当时实际落库的裁决及其配对状态。authorizationActiveNow 表示查询时的当前有效性。execution 表示实际效果能否核对。历史允许不保证今天还有权限，今天失效也不会抹掉先前的执行事实。

## 13 · 没有私钥还能验证吗

在项目根目录启动本地 PostgreSQL，执行 backend 的 Maven verify 后运行 `python3 scripts/restart-test.py`。[脚本](../../scripts/restart-test.py) 使用临时密钥，最后一个 JVM 的验证目录仅有公钥，关闭 Flyway，连接设为只读。比较前后报告与图，并断言执行接口返回 403。可选旧版演练使用测试库隔离 schema，参见[实测记录](../testing/TEST_STRATEGY.md#phase-4)。

建议按 [SchedulingIntegrationTest](../../backend/src/test/java/com/agenttrust/scheduling/SchedulingIntegrationTest.java) 的正常排期、SchedulingIntegrityIntegrationTest 的 signedSubstitutionIsLocated、CalendarFailureIntegrationTest 的 signedFailureSurvivesCommit、BookingLedgerIntegrationTest 的 shiftedBookingIsNotCommitted 四个入口打断点，再对照 [TraceIntegrationTest](../../backend/src/test/java/com/agenttrust/trace/TraceIntegrationTest.java) 的同参数对照和 PaymentConcurrencyIntegrationTest 的并发付款。

## 14 · 面试时怎样界定结论

本轮实测覆盖两种本地模拟、真实 PostgreSQL 19、单平台签名和跨进程只读复验。信任前提是公钥来源、确认服务、采集器、网关和本机运行时可靠。平台没有观察到的调用、未提交的崩溃现场、外部服务实际履约、恶意同进程代码、整库回滚和完整后缀截除不能靠现有证明解决。

后续可分别研究可恢复的调用开始记录、深链与并发下的验证成本，以及独立历史锚点与密钥轮换。它们属于未来设计。当前没有跨组织签名、真实日历或 LLM 责任评分。

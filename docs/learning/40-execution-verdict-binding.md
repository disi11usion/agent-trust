# 40 · 从执行回执找到实际引用的签名结论

假设你看到一份收款回执。商户查询了三次平台，第二次和第三次都可能收到可信答复。如何知道商户在这份回执里引用了哪份答复？

打开工作台的「关键执行点」，从收款回执进入反向追溯。先点「查看签名结论」，再展开「结论摘要与标识」。比较回执中的 conclusionDigest 与结论的完整信封摘要。真正决定这条连线的是后端对持久化原件的复验。页面只把结果翻译成可点击的证据。

## 先分清编号

|手里有什么|能定位什么|
|---|---|
|requestId|一份 EXEC_REQ 申请，可能对应多次登记|
|attemptId|一次执行登记和票据，可能有多次查询|
|nonce|某次签名查询，重放同一原件可取回原答复|
|conclusionId|平台为一次答复分配的编号|
|verdictEventId|该答复在平台历史中的 VERDICT 事件|
|executionId|执行方报告的执行编号|
|receiptEventId|保存这份执行回执的 EXEC_RESULT 事件|
|conclusionDigest|回执中明确引用的签名结论信封摘要|

图上 #45 这样的数字是任务内事件序号。跨进程重新打开要用事件 UUID 和同一所有者会话。

## 读一次执行的正向代码

```mermaid
sequenceDiagram
    participant O as 编排方
    participant P as 平台
    participant E as 模拟执行方
    O->>P: 登记执行调用，输入为已签申请
    P-->>O: 签名调用票据
    O->>E: 票据及参数
    E->>P: 签名查询，携带 nonce
    P->>P: 评估，保存 VERDICT 和完整答复
    P-->>E: 原始签名结论信封
    E->>E: 验签，自行决定是否执行
    opt 执行并记录
        E->>P: 签名回执，含信封摘要
        P->>P: 匹配并核验，追加 EXEC_RESULT
        P-->>E: 签名接收确认
    end
```

1. 在 Java 的 CallResults.recordResult 中，propose 动作成功时写 EXEC_REQ。此时只有申请。编排方在 Rust 的 orchestrator/src/settlement.rs 中调用 settle，向平台登记独立执行方，唯一输入是这份申请。
2. 读 AgentCalls.register，它在票据中写入任务、尝试、调用双方、动作、授权、请求摘要和上游。执行方读 merchant/src/settlement/proof.rs 中的 Request.query，对查询签名。
3. AgentProtocol 验签并核对票据。ExecutionSettlement.process 调用 Evaluation.assess，创建 Conclusion。此刻 h.head() 指向前一个事件。随后 append 写 VERDICT，签名答复落到 signed_reply 也原样返回。平台没有调用商户执行。
4. 执行方用 Request.verify 验证平台答复。决定执行后，Request.execution 将 digest(conclusion) 写进回执，执行方签名并按本地台账规则上报。读取 orchestrator/src/settlement/proofs.rs 可看到编排方也核对原始答复及回执。历史复验不需要它再次参与。

## 摘要到底算哪段字节

业务字段组成结论对象。序列化得到 JSON 载荷字节，平台在规定的消息域下签名。信封包含编码后的 payload、keyId 和 signature。网络返回的是这份信封的完整字节。发送方、接收方和重建端必须对同一串字节算摘要。

例如把信封解析后调整键顺序再写出，即便三个字段都没变，字节也可能变化。只对解码后的 payload 求摘要更是换了输入。打开 ExecutionBindings.register，找到 `sha256(v.response())`。这里取的是 EvidenceJournal 从数据库读出的 signed_reply。eventHash 保护单个事件，historyHash 保护历史前缀，两者都不能替代这个摘要。

## 为什么重启以后还找得到

按源码路径读 EvidenceJournal.load、EvidenceAudit.verify、ExecutionBindings.verify，再回到 ExecutionSettlement.receipt。读取先校验原始信封、平台检查点、契约、授权和结果。索引按事件序推进，核对每个 VERDICT 的查询、票据、申请、签名结论与签发前链头。遇到回执时只能命中已经见过的结论。

写入与复验共用 resolve 检查。找到唯一摘要后，还要核对任务、尝试、申请、执行主体、票据摘要、请求摘要、授权、动作、完整申请参数和 TRUSTED。若签发时间为 1000 毫秒、截止为 3000 毫秒，报告 1000 或 2999 合法，3000 不合法。签名回执可以迟到。写入检查未来时间，读历史不要求旧结论今天仍有效。复验不重新发票据，不重新判断当年应否批准。

## 三次查询的实际例子

独立打印脚本让第一次查询先于编排方确认到达。确认后再次查询，打印方引用第二份答复提交回执。随后另一份执行编号引发冲突，第三次查询返回否定。下图只保留与问题相关的关系。

```mermaid
flowchart TD
    R[打印申请] --> A[执行登记]
    A --> Q1[第 9 条 · 证据不完整]
    A --> Q2[第 11 条 · 可信]
    A --> Q3[第 14 条 · 回执冲突]
    Q2 -->|EXECUTION_BASIS| E[打印回执]
    R -->|DATA| E
```

从回执反查，第 11 条属于上游，第 9、14 条留在辅助区。第三份答复发生在回执之后。查看当前申请评估仍能看到冲突。另一个脚本 verdict_binding.py 还让同一尝试获得两份 TRUSTED 后再撤销授权，按第一份有效窗口内的时间补报。即便后来的答复也曾可信，回执仍精确指向第一份。

## A2 怎样接入 A1

BackwardTraceBuilder 对所有回执增加一条从签名结论到回执的边，原来的 BackwardTrace.upstream 会反向走过它。标准采购从收款回执 #46 同时找到收款结论 #45，以及经付款申请 #39 引用的订单回执 #36 和接单结论 #35。换到 #35 反查，#36 只能通过正向引用入口查看。

在前端读 ExecutionBasis.tsx、traceLayout.ts、traceEdges.ts。前者按已核验事件 ID 跳转，后两者保留独立结论和回执节点。若只收到一个未使用的旁支输入，展开旁支不能让原授权实线消失。

## 面试追问

- **都叫可信，为什么还要查摘要？** 同一尝试可以有两份可信答复，查询随机数、结论编号和签发前缀各自不同。签名回执明确引用了哪份原件，才连哪条边。
- **其他尝试都没回执，是否执行了很多次？** 申请层只有一份回执。其他尝试可能收到幂等重放，平台没有记录这一步，不能替它们断言。
- **后续否定能否消除缺口？** 先前的有效窗口内可能发生执行。若尚无回执，仍应显示等待。反过来，有一份可信答复也不能单独证明执行。
- **复验通过就能证明真实世界发生了什么吗？** 能证明保存的签名声明、明确引用和时间窗口相符。执行方在观察边界之外的行为无法从这些字段推出。

实验入口和实际结果见[测试策略](../testing/TEST_STRATEGY.md)。下一阶段若检查字段，只沿已确认的申请和来源继续读取原件，避免把“结论引用一致”解释成“所有字段来源都正确”。

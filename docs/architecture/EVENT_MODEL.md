# 通用事件协议与采集边界

> 历史记录。版本 60 已取代本文中的旧协议、业务裁决、历史兼容和启动要求。请按[当前说明](../SELF_DESCRIPTION.md)操作。旧命令与旧实测仅供对照。

事件以一次可观察事实为粒度。id 是事件实例，eventNo 是任务内持久化序号，attemptId 区分尝试，delegationId 标识同一份委托，rootEventId 锚定原始请求。一次调用可有多条事实。agentId 在 DELEGATE 表示接收角色，output.issuer 为 Runtime。用户主体在 ROOT 和 AUTHORIZE 里保存不透明的 Cookie 摘要。不开启隐藏推理采集。

|事件|当前写入边界与语义|
|---|---|
|ROOT、AUTHORIZE|服务端保存原文与确认后的授权快照，授权绑定版本、主体、商户、最低总价、币种、商品、数量、期限与次数|
|DELEGATE、ACCEPT|运行时派权及受理，业务角色最多得到当步动作。无购买授权时 OrderAgent 仅能提出申请，有效动作为空。不能继续委托|
|INGEST、DECISION、RETURN|适配层取得数据，Agent 选择候选，返回经记录的输出。输入通过受理参数和上游引用恢复，实际依赖见边|
|EXEC_REQ、VERDICT、EXEC_RESULT|关键请求、网关判定、已执行结果。VERDICT 的事件记录成功不等于业务允许|
|FAILURE、RETRY、REPLAN|工具失败、重试和换计划。冷启动演示使用确定性输入模拟失败|
|REVOKE、CANCEL|REVOKE 用于搜索中撤销、付款前撤销、待确认撤销及换版，换版标记 REPLACED。CANCEL 事件预留|

来源取 USER_CONFIRMED、TRUSTED_PLATFORM、TRUSTED_TOOL、EXTERNAL_UNTRUSTED、AGENT_GENERATED、DERIVED 或 UNKNOWN。TRUSTED_TOOL 包括本地目录、模拟日历以及已核实独立商户回执的新版远程报价。事件摘要使用白名单扁平字符串对象，金额为规范整数字符串，数据库订单与台账为 BIGINT。V1 中未签记录不能升级为可信证据。

## schema 2 的一次调用

```mermaid
sequenceDiagram
    participant R as 采购编排
    participant I as TracedInvocations
    participant W as EvidenceRecorder
    participant T as 虚拟线程目录
    participant D as PostgreSQL
    R->>W: acceptTool 商户、商品、计划、工具
    W->>D: 委托行、DELEGATE、ACCEPT 与边
    R->>D: 写派工和租约并提交
    R->>I: 事务外运行一次性批次
    I->>T: Query 和不可变上下文
    T-->>I: Quote 或异常
    I-->>R: 按派发顺序返回整轮结果
    R->>D: 重新加锁，核验历史、租约、授权和派工
    alt 原调用匹配且价格有效
        R->>W: INGEST 及 RETURN
    else 异常或无有效报价
        R->>W: FAILURE 脱敏错误码
    end
    W->>D: 逐事件签名，同一事件的边一次写入
    R->>D: 提交下一轮派工或本次确认结果
```

schema 1 多数 input 只有 caller。schema 2 的 from 定位直接前驱，DELEGATE 的父节点才是跨角色调用者，issuer 是运行时。ACCEPT 绑定业务参数。搜索使用 planId、merchantId、productId、tool。比价使用按派发顺序的 quoteIds，DECISION 边只连实际参与者，选中者另连 DATA。下单及付款带 sourceId 和六项字段，付款另带 orderId。外部覆盖另在申请中绑定 payeeSource。VERDICT 输入含请求摘要，结果引用决定 ID。授权范围在 AUTHORIZE、DELEGATE，避免重复抄写。ROOT 与确认事实的原始内容保存在 output。

只采集受控模板和结构化字段。工具异常正文、Cookie、私钥、模型私有推理和线程 ID 均不写入。包装器约束当前可信实现，不能检测同进程绕过。RETRY_A 与缺货由编排模拟，真实 Future 超时也会记录 TIMEOUT，TOOL_EXCEPTION 不包含原异常消息。返回错配或负价为 INVALID_TOOL_RESULT，无报价为 NO_QUOTE。可用报价不足时由网关拒绝，全部不可用则任务 FAILED，不构造申请。编排线程中断以携带原异常的 CancellationException 传播，返回 503。事务外中断留下上次提交的派工，只有当前未提交事务会回滚。回滚前重新设置中断位会让虚拟线程关闭 JDBC 套接字，数据库故障、签发失败和编排异常回滚整个未提交事务。独立保存的 ROOT 仍可读取。未完成调用不推断成功。

## 独立调用开始记录

V7 后，ACCEPT 和 RETRY 在受理方法返回前额外写入一次 [独立开始记录](../adr/0011-signed-call-starts.md)。证据图和报告保留原 schema 2，独立记录不占 eventNo，也不向已回滚的主链补写节点和边。并行查价和查日历先受理全部调用再派发，因此一次工具中断可观察到多个受理。RETRY_A 的第一次失败和缺货情景均为模拟受理，不意味着实际向外部服务发出请求。

## 排期的失败证据

LOOKUP 的 ACCEPT 记录 attendee 和 tool，INGEST 保存该人的忙碌区间。合法空字符串代表全天空闲，空返回对象或空区间片段按 INVALID_TOOL_RESULT 处理。查询身份错配时仅记录预期对象及符合标识格式的实际对象。排期受理绑定 lookupIds，成功时 DECISION 连接实际输入。无解时由 SchedulerAgent 记录 NO_COMMON_SLOT，FAILURE 的 DATA 仅允许指向 RETURN，任务 FAILED，保留现有签名。追溯失败事件只读取它的历史前缀。

## Phase 8 · 新增语义与旧记录

主事件仍为 schema 2。新查询 ACCEPT 和 RETRY 的 input.requestDigest 覆盖动作、工具名和规范参数，重试的 call 指向原受理。返回以相同尝试的 INGEST 为父，并有 DATA 边。比较器接收外部输入时 DECISION.input.deliveredInputId 指向同次受理下的 INGEST。它不增加原始边。拒绝使用独立签名域 rejected-attempt/v1，绝不插入 FAILURE。历史事件不补签。

## DIST-43 · 远程查询

远程模式的 SEARCH 受理在签名输入中增加 transport=remote，参数摘要使用跨语言的限定字段格式，详见 [ADR 0029](../adr/0029-remote-search.md)。DIST-43 的报价由角色签名，平台复核后按 AGENT_GENERATED 记录 INGEST，再写派生 RETURN。拒绝记录使用平台 FAILURE。原始字节单独保存在 agent_exchanges，不复制到事件正文。独立开始记录、签名事件链、角色信封承担不同的核对职责。

## DIST-44 · 商户回执

派工和结果 payload 使用版本 2。搜索角色将原始票据交给商户，返回结果包含 merchantReceipt。核验成功的远程 INGEST 使用 TRUSTED_TOOL，并在签名输入中绑定 merchantKeyId、merchantIssuedAt、merchantReceiptDigest、responseDigest。已验证的无货、无报价或超时也保存回执绑定，仍是 FAILURE。无效回执只能产生拒收证据。V14 已保留原始结果信封，内嵌回执无需另建表。

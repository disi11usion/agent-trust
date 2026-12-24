# 42 · 从一个执行字段展开完整依赖图

面试时，先打开一张付款回执。A1 可以从回执找回申请、登记、决策和授权。A2 指出回执明确引用的签名结论。A3 解释金额由谁声明计算。接下来追问“计算声明具体列了哪些输入”，就需要 A4 的字段图。

## 为什么一个事件能画出多个节点

在同一次询价中，智能体上报原价、运费、优惠和到手价。前三个字段各有工具见证，最后一个字段声明使用前三个字段。若访问过一次询价事件就停止，会少掉至少三个输入。即便加上字段名，同一结果中的 priceMinor 和嵌套回执里的 priceMinor 仍会混在一起。

所以图键同时区分事件、字段名和位置。OUTPUT 是结果字段，PARAMETER 是调用中的参数，WITNESS 是嵌套工具回执中的字段。任务和授权版本由同一份已复验报告和所属事件限定。工作台按字段键去重，保留所有真实引用边。

## 实测一：采购付款

以下 Mermaid 是一次本地真实模拟运行的字段关系示意，序号取自这次报告。原始验收依据是 PostgreSQL 重建的 TraceReport。并行询价完成顺序可变。

```mermaid
flowchart TD
    WP["#16 商户见证 · 原价"] -->|见证| P["#16 询价 A · 原价"]
    WS["#16 商户见证 · 运费"] -->|见证| S["#16 询价 A · 运费"]
    WD["#16 商户见证 · 优惠"] -->|见证| D["#16 询价 A · 优惠"]
    P -.->|self.priceMinor| A["#16 询价 A · amountMinor"]
    S -.->|self.shippingMinor| A
    D -.->|self.discountMinor| A
    A -->|选中| B["#27 比价 · amountMinor"]
    B -->|复制| C["#31 下单申请 · amountMinor"]
    C -->|复制| E["#36 接单回执 · amountMinor"]
    E -->|复制| F["#39 付款申请 · amountMinor"]
    F -->|复制| G["#46 收款回执 · amountMinor"]
```

从 #46 的金额点「追溯字段」，沿箭头反向读。上图有 12 个节点和 11 条边，只有 #27 明确选中的 #16 能提供这次选择的金额。其他报价可回事件图查看。到达 #16 后点击计算声明，再按直接依赖逐个打开同一事件中的字段和工具见证。三项签名输入均存在，只能说明对应输入有证据，无法据此证明智能体内部用了哪个公式或计算一定正确。

切换到 payee，会到达 #10 的签名调用参数。切到 orderId 则回到 #36 的 executionId。后者跨字段名传播，是契约的明确映射。不能按值相等推断。

## 实测二：会议排期

正常排期从 #31 的 start 反查，共 9 个节点、8 条边。以下示意图保留了本次三份实际使用的查询结果及三个调用参数。

```mermaid
flowchart TD
    A["#11 busy"] -.-> X["#22 SCHEDULE.start"]
    B["#13 busy"] -.-> X
    C["#15 busy"] -.-> X
    D["#20 windowStart"] -.-> X
    E["#20 windowEnd"] -.-> X
    F["#20 durationMinutes"] -.-> X
    X -->|复制| Y["#26 预约申请 · start"]
    Y -->|复制| Z["#31 预订回执 · start"]
```

契约只写了一次 LOOKUP.busy，但 used 给出三个不同的结果事件。所以这是合法计算汇合。若 copied 只允许一个来源却匹配多个结果，它们只作为候选出现。selected 有明确选择时只连接选中项。provided 不等于 used。

## 复现两个容易混淆的边界

**R4，来源不唯一时也要脱敏。** 独立打印测试中的两份 CHECK 结果各自包含敏感 note。下游同时引用两份并产生 ambiguous，再通过 self 改名为 mirror。无法判定唯一来源，但至少一个候选敏感，别名仍须隐藏。选择公开项时则按实际选择判断。再确认时也从相同的脱敏投影取可公开参数。

**R5，计算声明人明确，输入仍可能缺失。** 测试故意引用没有对应结果的 ABSENT.value、缺失的 input.absent、self.note 以及存在结果却缺字段的 CHECK.absent。输出仍有签名声明，保留 AGENT_COMPUTED 与 MISSING。继续复制这个计算结果，下一跳可以 VERIFIED，但从它进入字段图仍看得见原来的四个缺口。平台不会给缺失的动作生成事件 UUID。

同一打印任务还让 left、right 都引用 raw，再共同支撑 total。raw 只显示一次，两条出边都保留。若按树反复展开会重复绘制 raw，按事件去重又会直接漏掉它。

## 源码阅读路线

1. 从 contract/Review.check 开始，比较 Finding.sources 与 references。前者供已有值核对，后者还能说明哪一项声明没有匹配结果。
2. 看 ledger/CallResults 和 EvidenceAudit，找出用于复验的签名主体、已用结果和冻结契约。再读 FieldProvenance，区分候选敏感性和唯一来源判断。
3. 看 ReportFields 与 FieldGraph.Index。先登记同事件字段，再连接依赖。问题记录指向真实目标字段与原声明，预期关系不充当实际来源证明。
4. 看前端 fieldGraph.ts。沿入边查找可达节点，然后用下游计数拓扑分层。共享节点等所有引用分支都处理完毕后再排入上一层。每次只处理可达子图，时间与节点、边和问题总数成正比。
5. 看 FieldExplorer、FieldCanvas、FieldInfo 和案例页 trace.ts。URL 中 event 保留原始执行起点，fieldEvent 与 field 定位根字段，node 定位选中节点。试着复制链接、刷新，再返回执行依据。

[实测与启动顺序](../testing/TEST_STRATEGY.md) · [索引设计和复杂度](../adr/0056-recursive-field-dependencies.md) · [报告结构](../architecture/TRACE_REPORT.md)

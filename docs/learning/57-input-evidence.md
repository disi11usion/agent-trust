# 57 · 收到、看见与采用

以往只有调用方提供、结果方声明使用和选择。ACK 证明调用方确认了返回。要回答输入是否经过另一处边界，需要分开收集。

```mermaid
sequenceDiagram
    participant C as 调用方
    participant A as 接收方
    participant R as 模拟运行时
    participant P as 平台
    C->>P: 签名登记来源
    C->>A: 票据和输入
    A->>P: 签收字段摘要
    A->>R: 本次上下文输入
    R->>P: 签名观察与范围
    A->>P: 声明使用和选择
    C->>P: 确认结果
```

图示为测试侧转送各方签名的逻辑顺序。读 `mock-agents/protocol/examples/evidence_peer.rs` 的 observe 和 `ledger/InputEvidence` 的 validate、project、checkRequired。两次进程分别拿到本次输入、票据及自己的密钥。事件 RECEIVED 和 OBSERVED 以登记为父，原件存 evidence_messages。历史复验使用冻结的观察身份。普通报告不暴露值摘要。

**实测**　委派演练提供 A、B、C，声明使用 A、B，选 A。C 经观察仍留在旁支。完整覆盖排除了已声明使用的 A 时报告冲突。部分覆盖、未收到报告、范围外和观察者不可用分别展示。Strict 契约要求两份证明，缺失时申请不完整。

**面试追问**　多一份签名就更真实吗？只能佐证特定内容经过该边界。覆盖范围本身来自观察者声明，无法证明它影响推理，也无法排除串通。

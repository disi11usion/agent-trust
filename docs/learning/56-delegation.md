# 56 · 两条委派分支怎样共用一次额度

旧 DELEGATE 表示开始登记，子节点没有独立的调用权限。现在上级签署缩权请求，平台给接收者签发专属凭证。父凭证只留摘要。

```mermaid
flowchart LR
    G[用户授权] --> O[编排方]
    O -->|上限 6| T[Team]
    T -->|上限 4| L[Left]
    T -->|上限 4| R[Right]
    L --> P[同一授权的执行名额]
    R --> P
    P -->|一份可信承诺| S[模拟执行方]
```

在 `scripts/experiments/peers.py` 看 scope 与 delegate。用户单次上限为 10，授权一次。Delegation.check 核对身份、直接父级、作用对象、截止时间、深度和 Scope.expands。SUBGRANT 保存消息摘要和签名凭证，evidence_messages 保存原件。接收者用本级凭证签署登记。DecisionEngine 的 CAP 分支在任务锁内统计不同申请，DelegatedLimits.full 再核对共同祖先。

**实测**　运行 `python3 -B -m scripts.experiments.evidence`。两份申请并发，一份 VERIFIED，一份 EXECUTION_LIMIT。胜出方再次查询不重复占位，回执仍引用首次通过的结论。越权、循环、越期、授权版本不符和撤销后再委派均被拒。

**面试追问**　为何不把额度分给每个子级？凭证描述权限上限，承诺才占用共同名额。单次上限不能证明累计花费。提供 A、B 报价的智能体只需要查询契约。
